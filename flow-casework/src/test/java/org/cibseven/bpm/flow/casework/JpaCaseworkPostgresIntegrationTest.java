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
package org.cibseven.bpm.flow.casework;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;

/**
 * {@link JpaPersistenceIntegrationTest} proves restart-survival against H2 only. The Liquibase
 * changelog ({@link CaseworkSchemaMigrator}, {@code flow-casework-changelog.xml}) and the JPA
 * entities' column types are written to be cross-vendor-generic (VARCHAR/TIMESTAMP/BIGINT with
 * {@code autoIncrement}), but that was never actually run against a real database other than H2
 * before this test existed. In particular, {@code autoIncrement} on a BIGINT primary key can be
 * realized differently per vendor (H2 identity vs. Postgres sequence-default or native
 * {@code GENERATED ... AS IDENTITY}), which could plausibly make Hibernate's
 * {@code hibernate.hbm2ddl.auto=validate} check disagree with what Postgres actually produces.
 * This test runs the exact same changelog against a real, disposable PostgreSQL container (via
 * Testcontainers, matching {@code parent/pom.xml}'s {@code version.testcontainers} pin and the
 * same tool this reactor's own {@code test-utils/testcontainers} module already uses) and proves
 * persistence works end to end against it, not just against H2.
 */
class JpaCaseworkPostgresIntegrationTest {

  private static PostgreSQLContainer<?> postgres;

  @BeforeAll
  static void startPostgres() {
    postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    postgres.start();
  }

  @AfterAll
  static void stopPostgres() {
    if (postgres != null) {
      postgres.stop();
    }
  }

  @Test
  void schemaMigratesAndPersistenceWorksAgainstRealPostgres() {
    applyChangelog();

    EntityManagerFactory emf = Persistence.createEntityManagerFactory("flow-casework", Map.of(
        "jakarta.persistence.jdbc.url", postgres.getJdbcUrl(),
        "jakarta.persistence.jdbc.driver", postgres.getDriverClassName(),
        "jakarta.persistence.jdbc.user", postgres.getUsername(),
        "jakarta.persistence.jdbc.password", postgres.getPassword(),
        "hibernate.hbm2ddl.auto", "validate"));
    try {
      // Hibernate validates the Liquibase-created schema against the @Entity mappings the
      // instant createEntityManagerFactory runs above; reaching this line already proves the
      // two agree on real PostgreSQL, not just H2. The writes/reads below additionally prove
      // the stores actually work end to end against it.
      JpaCaseStore caseStore = new JpaCaseStore(emf);
      JpaTaskExtensionStore taskExtensionStore = new JpaTaskExtensionStore(emf);
      JpaCaseEventStore caseEventStore = new JpaCaseEventStore(emf);
      JpaCaseAutomationRuleStore ruleStore = new JpaCaseAutomationRuleStore(emf);
      JpaCaseProcessInstanceStore processInstanceStore = new JpaCaseProcessInstanceStore(emf);

      Case created = caseStore.create("Postgres durability check");
      String caseId = created.id();

      caseEventStore.record(caseId, "alice", "Case '" + created.title() + "' created");

      TaskExtension extension = taskExtensionStore.getOrCreate("pg-task-1").withCase(caseId, "pg-process-instance-1");
      taskExtensionStore.save(extension);

      ruleStore.registerRule(CaseEventType.TASK_COMPLETED, "caseEscalationRequested");
      processInstanceStore.associate(caseId, "pg-process-instance-2");

      Optional<Case> reread = caseStore.findById(caseId);
      assertThat(reread).isPresent();
      assertThat(reread.get().id()).isEqualTo(caseId);
      assertThat(reread.get().title()).isEqualTo("Postgres durability check");
      assertThat(reread.get().status()).isEqualTo(Case.Status.OPEN);

      assertThat(taskExtensionStore.findByTaskId("pg-task-1")).hasValueSatisfying(ext -> {
        assertThat(ext.caseId()).isEqualTo(caseId);
        assertThat(ext.processInstanceId()).isEqualTo("pg-process-instance-1");
      });

      assertThat(caseEventStore.findByCaseId(caseId)).anySatisfy(entry -> {
        assertThat(entry.actorId()).isEqualTo("alice");
        assertThat(entry.description()).contains("created");
      });

      assertThat(ruleStore.findMessageFor(CaseEventType.TASK_COMPLETED)).hasValue("caseEscalationRequested");
      assertThat(processInstanceStore.findProcessInstanceIdsByCaseId(caseId))
          .containsExactly("pg-process-instance-2");

      // autoIncrement/IDENTITY round-trip: two rows written through the two BIGINT-PK entities
      // (FLOW_CASE_EVENT above, FLOW_CASE_PROCESS_INSTANCE here) both got real, distinct,
      // database-generated ids on Postgres - this is the specific mechanic flagged as unproven.
      caseEventStore.record(caseId, "bob", "second event, to force a second generated id");
      assertThat(caseEventStore.findByCaseId(caseId)).hasSize(2);

      Case closed = caseStore.close(caseId);
      assertThat(closed.status()).isEqualTo(Case.Status.CLOSED);
      assertThat(caseStore.findById(caseId)).hasValueSatisfying(
          c -> assertThat(c.status()).isEqualTo(Case.Status.CLOSED));
    } finally {
      emf.close();
    }
  }

  private void applyChangelog() {
    try (Connection connection = DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
      CaseworkSchemaMigrator.migrate(connection);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to connect for flow-casework schema migration", e);
    }
  }

}
