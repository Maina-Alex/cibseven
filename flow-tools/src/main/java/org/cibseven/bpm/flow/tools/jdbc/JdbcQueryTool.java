/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.cibseven.bpm.flow.tools.jdbc;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.cibseven.bpm.flow.tools.Tool;
import org.cibseven.bpm.flow.tools.ToolDescription;

/**
 * A config-registered, read-only query operation against a plain JDBC resource — the Tier A
 * connector route ({@code resources/{resourceId}/operations/{operationName}}) made real for one
 * connector/operation, not another spike. Driver-agnostic by design (plain {@code java.sql}, no
 * vendor dependency): proven in this plan against PostgreSQL, but the mechanism itself only needs
 * a JDBC URL.
 *
 * <p>{@code sql} uses named parameters ({@code :paramName}), rewritten to {@code ?} placeholders
 * and bound positionally via {@link PreparedStatement} — caller input can only ever change bound
 * values, never the query's shape, so this stays safe against SQL injection regardless of what an
 * AI Task or a misbehaving process variable passes in.
 */
public final class JdbcQueryTool implements Tool {

  // (?<!:) / (?!:) keep a Postgres cast ("value::integer") from being misread as a named
  // parameter: neither colon of "::" has a non-colon neighbor on the relevant side, so neither
  // matches, while an ordinary ":name" (ok, next char is a letter/underscore) still does.
  private static final Pattern NAMED_PARAMETER = Pattern.compile("(?<!:):(?!:)([a-zA-Z_][a-zA-Z0-9_]*)");

  private final ToolDescription description;
  private final String jdbcUrl;
  private final String username;
  private final String password;
  private final String preparedSql;
  private final List<String> parameterOrder;

  public JdbcQueryTool(String resourceId, String operationName, String description, String sql,
      String jdbcUrl, String username, String password) {
    this.jdbcUrl = jdbcUrl;
    this.username = username;
    this.password = password;

    List<String> order = new ArrayList<>();
    StringBuilder prepared = new StringBuilder();
    Matcher matcher = NAMED_PARAMETER.matcher(sql);
    int consumedUpTo = 0;
    while (matcher.find()) {
      prepared.append(sql, consumedUpTo, matcher.start()).append('?');
      order.add(matcher.group(1));
      consumedUpTo = matcher.end();
    }
    prepared.append(sql.substring(consumedUpTo));
    this.preparedSql = prepared.toString();
    this.parameterOrder = List.copyOf(order);

    String path = "resources/" + resourceId + "/operations/" + operationName;
    this.description = new ToolDescription(path, description, inputSchema(parameterOrder), OUTPUT_SCHEMA);
  }

  private static final String OUTPUT_SCHEMA = "{\"type\":\"object\",\"properties\":{\"rows\":{\"type\":\"array\"}}}";

  private static String inputSchema(List<String> parameters) {
    StringBuilder properties = new StringBuilder();
    for (String parameter : parameters) {
      if (properties.length() > 0) {
        properties.append(',');
      }
      properties.append('"').append(parameter).append("\":{}");
    }
    return "{\"type\":\"object\",\"properties\":{" + properties + "}}";
  }

  @Override
  public ToolDescription getDescription() {
    return description;
  }

  @Override
  public Object invoke(Map<String, Object> input) {
    try (Connection connection = DriverManager.getConnection(jdbcUrl, username, password)) {
      connection.setReadOnly(true);
      try (PreparedStatement statement = connection.prepareStatement(preparedSql)) {
        for (int i = 0; i < parameterOrder.size(); i++) {
          String parameterName = parameterOrder.get(i);
          if (!input.containsKey(parameterName)) {
            throw new IllegalArgumentException(
                "Tool '" + description.path() + "': missing required parameter '" + parameterName + "'");
          }
          statement.setObject(i + 1, input.get(parameterName));
        }
        try (ResultSet resultSet = statement.executeQuery()) {
          return Map.of("rows", readRows(resultSet));
        }
      }
    } catch (SQLException e) {
      throw new IllegalStateException("Tool '" + description.path() + "': query failed: " + e.getMessage(), e);
    }
  }

  private static List<Map<String, Object>> readRows(ResultSet resultSet) throws SQLException {
    ResultSetMetaData metaData = resultSet.getMetaData();
    int columnCount = metaData.getColumnCount();
    List<Map<String, Object>> rows = new ArrayList<>();
    while (resultSet.next()) {
      Map<String, Object> row = new LinkedHashMap<>();
      for (int column = 1; column <= columnCount; column++) {
        row.put(metaData.getColumnLabel(column), resultSet.getObject(column));
      }
      rows.add(row);
    }
    return rows;
  }

}
