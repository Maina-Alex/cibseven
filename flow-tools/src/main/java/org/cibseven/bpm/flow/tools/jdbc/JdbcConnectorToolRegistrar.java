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

import java.util.Map;

import org.cibseven.bpm.flow.tools.ToolRegistry;

/**
 * The config-registered route into {@link ToolRegistry}, for one real connector: a plain JDBC
 * resource's {@code config.operations.<name>} map — the same shape Flow's existing connector
 * model uses ({@code action} naming the operation's capability, the remaining keys its arguments,
 * per {@code OperationConfig} in the reference application) — turned into real, invokable
 * {@link JdbcQueryTool}s, resolvable by {@code resources/{resourceId}/operations/{name}}.
 *
 * <p>Only the {@code query} action is ported in this slice. This proves the config-registered
 * mechanism is real for one connector/operation; the rest of Tier A/B stays explicitly out of
 * scope (plan doc §10 risk 5/9).
 *
 * <p>Expected shape of {@code resourceConfig}:
 * <pre>{@code
 * {
 *   "jdbcUrl": "jdbc:postgresql://host:5432/db",
 *   "username": "...",
 *   "password": "...",
 *   "operations": {
 *     "findActiveUsers": {
 *       "action": "query",
 *       "sql": "SELECT id, name FROM users WHERE status = :status"
 *     }
 *   }
 * }
 * }</pre>
 */
public final class JdbcConnectorToolRegistrar {

  private JdbcConnectorToolRegistrar() {
  }

  /** @return the number of operations registered. */
  public static int registerAll(ToolRegistry registry, String resourceId, Map<String, Object> resourceConfig) {
    String jdbcUrl = requireString(resourceConfig, "jdbcUrl", "resource '" + resourceId + "'");
    String username = optionalString(resourceConfig, "username");
    String password = optionalString(resourceConfig, "password");

    Object operationsValue = resourceConfig.get("operations");
    if (!(operationsValue instanceof Map<?, ?> operations)) {
      throw new IllegalArgumentException("resource '" + resourceId + "': config.operations must be an object");
    }

    int registered = 0;
    for (Map.Entry<?, ?> entry : operations.entrySet()) {
      String operationName = String.valueOf(entry.getKey());
      String context = "resource '" + resourceId + "', operation '" + operationName + "'";
      if (!(entry.getValue() instanceof Map<?, ?> rawOperation)) {
        throw new IllegalArgumentException(context + ": must be an object");
      }
      String action = requireString(rawOperation, "action", context);
      if (!"query".equals(action)) {
        throw new IllegalArgumentException(
            context + ": unsupported action '" + action + "' (only 'query' is ported in this slice)");
      }
      String sql = requireString(rawOperation, "sql", context);
      String description = "Runs the '" + operationName + "' read-only query against resource '" + resourceId + "'.";

      registry.register(new JdbcQueryTool(resourceId, operationName, description, sql, jdbcUrl, username, password));
      registered++;
    }
    return registered;
  }

  private static String requireString(Map<?, ?> config, String key, String context) {
    Object value = config.get(key);
    if (value == null || value.toString().isBlank()) {
      throw new IllegalArgumentException(context + ": '" + key + "' is required");
    }
    return value.toString();
  }

  private static String optionalString(Map<?, ?> config, String key) {
    Object value = config.get(key);
    return value == null ? null : value.toString();
  }

}
