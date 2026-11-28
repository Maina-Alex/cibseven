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
package org.cibseven.bpm.flow.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;

/**
 * {@link JpaPersistenceIntegrationTest} proves restart-survival against H2 only. The Liquibase
 * changelog ({@link WorkflowRepositorySchemaMigrator}, {@code flow-repository-changelog.xml}) and
 * the JPA entity's column types are written to be cross-vendor-generic
 * (VARCHAR/INT/BOOLEAN/CLOB/BIGINT with {@code autoIncrement}), but that was never actually run
 * against a real database other than H2 before this test existed. In particular,
 * {@code autoIncrement} on a BIGINT primary key can be realized differently per vendor (H2
 * identity vs. Postgres sequence-default or native {@code GENERATED ... AS IDENTITY}), which
 * could plausibly make Hibernate's {@code hibernate.hbm2ddl.auto=validate} check disagree with
 * what Postgres actually produces. This test runs the exact same changelog against a real,
 * disposable PostgreSQL container (via Testcontainers, matching {@code parent/pom.xml}'s
 * {@code version.testcontainers} pin, the same approach {@code flow-casework}'s own
 * {@code JpaCaseworkPostgresIntegrationTest} already established) and proves persistence works
 * end to end against it, not just against H2.
 */
class JpaWorkflowRepositoryPostgresIntegrationTest {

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

    EntityManagerFactory emf = Persistence.createEntityManagerFactory("flow-repository", Map.of(
        "jakarta.persistence.jdbc.url", postgres.getJdbcUrl(),
        "jakarta.persistence.jdbc.driver", postgres.getDriverClassName(),
        "jakarta.persistence.jdbc.user", postgres.getUsername(),
        "jakarta.persistence.jdbc.password", postgres.getPassword(),
        "hibernate.hbm2ddl.auto", "validate"));
    try {
      // Hibernate validates the Liquibase-created schema against the @Entity mapping the
      // instant createEntityManagerFactory runs above; reaching this line already proves the
      // two agree on real PostgreSQL, not just H2. The writes/reads below additionally prove
      // the store actually works end to end against it.
      JpaWorkflowVersionStore store = new JpaWorkflowVersionStore(emf);

      store.save(new WorkflowVersion("pgProcess", 1, "pgProcess.bpmn", "<definitions>pg-v1</definitions>", true));

      // autoIncrement/IDENTITY round-trip: a second distinct row through the same BIGINT-PK
      // entity gets a real, distinct, database-generated id on Postgres - this is the specific
      // mechanic flagged as unproven. Publishing it also demotes v1, exercising the two-statement
      // demote-then-upsert transaction against real Postgres, not just H2.
      store.save(new WorkflowVersion("pgProcess", 2, "pgProcess.bpmn", "<definitions>pg-v2</definitions>", true));

      assertThat(store.findPublished("pgProcess")).hasValueSatisfying(v -> {
        assertThat(v.versionNumber()).isEqualTo(2);
        assertThat(v.xml()).isEqualTo("<definitions>pg-v2</definitions>");
      });
      assertThat(store.findByKeyAndVersion("pgProcess", 1)).hasValueSatisfying(
          v -> assertThat(v.published()).isFalse());
      assertThat(store.findAllVersions("pgProcess")).hasSize(2);
    } finally {
      emf.close();
    }
  }

  private void applyChangelog() {
    try (Connection connection = DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
      WorkflowRepositorySchemaMigrator.migrate(connection);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to connect for flow-repository schema migration against Postgres", e);
    }
  }

}
