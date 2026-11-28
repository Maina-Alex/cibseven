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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import org.cibseven.bpm.engine.repository.Deployment;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.engine.test.util.PluggableProcessEngineTest;
import org.cibseven.bpm.flow.tools.ToolRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Proves the config-registered Postgres tool is reachable the exact same way the already-proven
 * code-registered tool is (see {@code ToolDelegateTest}/{@code AddNumbersTool}) — through a real
 * BPMN Service Task, not just by resolving it directly from {@link ToolRegistry}. The process
 * engine itself still runs on its own (H2) test datasource; only the tool's target resource is
 * the real, separate PostgreSQL container, same as any real deployment would have an engine DB
 * and a connector's target DB be two different things.
 */
class JdbcQueryToolViaToolDelegateTest extends PluggableProcessEngineTest {

  private static PostgreSQLContainer<?> postgres;

  private static final String PROCESS_XML = """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                   id="definitions"
                   targetNamespace="http://cibseven.org/flow/tools/jdbc/test">
        <process id="jdbcToolProcess" isExecutable="true">
          <startEvent id="start" />
          <sequenceFlow id="flow1" sourceRef="start" targetRef="callTool" />
          <serviceTask id="callTool" camunda:class="org.cibseven.bpm.flow.tools.ToolDelegate">
            <extensionElements>
              <camunda:field name="toolPath">
                <camunda:string>resources/crm-postgres/operations/findUsersByStatus</camunda:string>
              </camunda:field>
              <camunda:field name="resultVariable">
                <camunda:string>queryResult</camunda:string>
              </camunda:field>
            </extensionElements>
          </serviceTask>
          <sequenceFlow id="flow2" sourceRef="callTool" targetRef="end" />
          <endEvent id="end" />
        </process>
      </definitions>
      """;

  private Deployment deployment;

  @BeforeAll
  static void startPostgresAndSeedData() throws SQLException {
    postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    postgres.start();
    try (Connection connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        Statement statement = connection.createStatement()) {
      statement.execute("CREATE TABLE users (id INTEGER PRIMARY KEY, name VARCHAR(100), status VARCHAR(20))");
      statement.execute("INSERT INTO users (id, name, status) VALUES (1, 'Alice', 'active'), (2, 'Bob', 'inactive')");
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
    if (deployment != null) {
      repositoryService.deleteDeployment(deployment.getId(), true);
    }
  }

  @Test
  void aServiceTaskResolvesAndInvokesTheConfigRegisteredPostgresToolByPath() {
    Map<String, Object> resourceConfig = Map.of(
        "jdbcUrl", postgres.getJdbcUrl(),
        "username", postgres.getUsername(),
        "password", postgres.getPassword(),
        "operations", Map.of(
            "findUsersByStatus", Map.of(
                "action", "query",
                "sql", "SELECT id, name FROM users WHERE status = :status ORDER BY id")));
    JdbcConnectorToolRegistrar.registerAll(ToolRegistry.getDefault(), "crm-postgres", resourceConfig);

    deployment = repositoryService.createDeployment().addString("jdbcToolProcess.bpmn", PROCESS_XML).deploy();

    ProcessInstance instance = runtimeService.startProcessInstanceByKey("jdbcToolProcess", Map.of("status", "active"));

    @SuppressWarnings("unchecked")
    Map<String, Object> result = (Map<String, Object>) historyService.createHistoricVariableInstanceQuery()
        .processInstanceId(instance.getId())
        .variableName("queryResult")
        .singleResult()
        .getValue();

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
    assertThat(rows).hasSize(1);
    assertThat(rows.get(0).get("name")).isEqualTo("Alice");
  }

}
