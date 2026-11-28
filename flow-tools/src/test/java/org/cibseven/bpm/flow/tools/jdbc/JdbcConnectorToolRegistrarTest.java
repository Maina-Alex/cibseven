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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import org.cibseven.bpm.flow.tools.Tool;
import org.cibseven.bpm.flow.tools.ToolRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Proves the config-registered route is real against a real connector, not another spike: a
 * plain JDBC resource config (the Postgres Tier A shape) is turned into a real, invokable
 * {@link org.cibseven.bpm.flow.tools.Tool}, resolved from {@link ToolRegistry} by its
 * config-registered path, and run against a real, disposable PostgreSQL container (via
 * Testcontainers, matching {@code parent/pom.xml}'s {@code version.testcontainers} pin, the same
 * tool this plan's other modules already use for Postgres verification).
 */
class JdbcConnectorToolRegistrarTest {

  private static PostgreSQLContainer<?> postgres;

  @BeforeAll
  static void startPostgresAndSeedData() throws SQLException {
    postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    postgres.start();
    try (Connection connection = connect(); Statement statement = connection.createStatement()) {
      statement.execute("CREATE TABLE users (id INTEGER PRIMARY KEY, name VARCHAR(100), status VARCHAR(20))");
      statement.execute("INSERT INTO users (id, name, status) VALUES "
          + "(1, 'Alice', 'active'), (2, 'Bob', 'inactive'), (3, 'Carol', 'active')");
    }
  }

  @AfterAll
  static void stopPostgres() {
    if (postgres != null) {
      postgres.stop();
    }
  }

  @AfterEach
  void cleanUp() {
    ToolRegistry.getDefault().clear();
  }

  @Test
  void registersAndInvokesARealPostgresQueryOperationByItsConfigRegisteredPath() {
    Map<String, Object> resourceConfig = Map.of(
        "jdbcUrl", postgres.getJdbcUrl(),
        "username", postgres.getUsername(),
        "password", postgres.getPassword(),
        "operations", Map.of(
            "findUsersByStatus", Map.of(
                "action", "query",
                "sql", "SELECT id, name, status FROM users WHERE status = :status ORDER BY id")));

    int registered = JdbcConnectorToolRegistrar.registerAll(ToolRegistry.getDefault(), "crm-postgres", resourceConfig);
    assertThat(registered).isEqualTo(1);

    Tool tool = ToolRegistry.getDefault().resolve("resources/crm-postgres/operations/findUsersByStatus").orElseThrow();
    assertThat(tool.getDescription().inputSchema()).contains("\"status\"");
    assertThat(tool.getDescription().outputSchema()).contains("\"rows\"");

    @SuppressWarnings("unchecked")
    Map<String, Object> result = (Map<String, Object>) tool.invoke(Map.of("status", "active"));

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
    assertThat(rows).hasSize(2);
    assertThat(rows).extracting(row -> row.get("name")).containsExactly("Alice", "Carol");
    assertThat(rows).allSatisfy(row -> assertThat(row.get("status")).isEqualTo("active"));
  }

  @Test
  void aDifferentFilterValueGenuinelyChangesTheRealResultSoThisIsNotACoincidentalPass() {
    Map<String, Object> resourceConfig = Map.of(
        "jdbcUrl", postgres.getJdbcUrl(),
        "username", postgres.getUsername(),
        "password", postgres.getPassword(),
        "operations", Map.of(
            "findUsersByStatus", Map.of(
                "action", "query",
                "sql", "SELECT id, name, status FROM users WHERE status = :status ORDER BY id")));
    JdbcConnectorToolRegistrar.registerAll(ToolRegistry.getDefault(), "crm-postgres", resourceConfig);
    Tool tool = ToolRegistry.getDefault().resolve("resources/crm-postgres/operations/findUsersByStatus").orElseThrow();

    @SuppressWarnings("unchecked")
    Map<String, Object> result = (Map<String, Object>) tool.invoke(Map.of("status", "inactive"));
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");

    assertThat(rows).hasSize(1);
    assertThat(rows.get(0).get("name")).isEqualTo("Bob");
  }

  @Test
  void namedParameterBindingSurvivesSqlInjectionAttemptsInTheInputValue() {
    Map<String, Object> resourceConfig = Map.of(
        "jdbcUrl", postgres.getJdbcUrl(),
        "username", postgres.getUsername(),
        "password", postgres.getPassword(),
        "operations", Map.of(
            "findUsersByStatus", Map.of(
                "action", "query",
                "sql", "SELECT id, name, status FROM users WHERE status = :status ORDER BY id")));
    JdbcConnectorToolRegistrar.registerAll(ToolRegistry.getDefault(), "crm-postgres", resourceConfig);
    Tool tool = ToolRegistry.getDefault().resolve("resources/crm-postgres/operations/findUsersByStatus").orElseThrow();

    // A naive string-interpolated query would either error out or, worse, return every row.
    // Because the value is bound, not interpolated, it's just a literal that matches nothing.
    @SuppressWarnings("unchecked")
    Map<String, Object> result = (Map<String, Object>) tool.invoke(Map.of("status", "active' OR '1'='1"));
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");

    assertThat(rows).isEmpty();
  }

  @Test
  void unknownActionIsRejectedAtRegistrationTimeNotSilentlyIgnored() {
    Map<String, Object> resourceConfig = Map.of(
        "jdbcUrl", postgres.getJdbcUrl(),
        "operations", Map.of(
            "deleteEverything", Map.of("action", "delete", "sql", "DELETE FROM users")));

    assertThatThrownBy(() -> JdbcConnectorToolRegistrar.registerAll(ToolRegistry.getDefault(), "crm-postgres", resourceConfig))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("unsupported action 'delete'");
  }

  private static Connection connect() throws SQLException {
    return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
  }

}
