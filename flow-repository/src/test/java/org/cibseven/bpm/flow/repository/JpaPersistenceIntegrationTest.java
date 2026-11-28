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

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;

/**
 * Proves {@link JpaWorkflowVersionStore} is durable across an actual process restart, not just an
 * in-process cache: the schema is created via the real {@link WorkflowRepositorySchemaMigrator}
 * Liquibase changelog (not Hibernate's {@code hbm2ddl.auto}, which is set to {@code validate}
 * only), then everything is written through one {@link EntityManagerFactory}, that factory is
 * closed completely, and a second, independently-constructed factory is pointed at the same
 * on-disk H2 file to read it back — the only thing carried between the two halves of this test is
 * the file on disk. Mirrors {@code flow-casework}'s own {@code JpaPersistenceIntegrationTest}.
 */
class JpaPersistenceIntegrationTest {

  @TempDir
  Path tempDir;

  @Test
  void workflowVersionsSurviveClosingAndReopeningTheEntityManagerFactory() {
    String jdbcUrl = "jdbc:h2:file:" + tempDir.resolve("repository-restart-test");

    EntityManagerFactory emf1 = createEntityManagerFactory(jdbcUrl);
    try {
      JpaWorkflowVersionStore store = new JpaWorkflowVersionStore(emf1);

      store.save(new WorkflowVersion("greetProcess", 1, "greetProcess.bpmn", "<definitions>v1</definitions>", true));
      store.save(new WorkflowVersion("greetProcess", 2, "greetProcess.bpmn", "<definitions>v2</definitions>", true));

      // Sanity check against the same factory before it's torn down: v2 published, v1 demoted.
      assertThat(store.findPublished("greetProcess")).hasValueSatisfying(
          v -> assertThat(v.versionNumber()).isEqualTo(2));
    } finally {
      // The "restart": tear down the session factory and connection pool completely. Nothing
      // from emf1 is reachable after this — a second read through it would throw.
      emf1.close();
    }

    EntityManagerFactory emf2 = createEntityManagerFactory(jdbcUrl);
    try {
      JpaWorkflowVersionStore store = new JpaWorkflowVersionStore(emf2);

      Optional<WorkflowVersion> published = store.findPublished("greetProcess");
      assertThat(published).hasValueSatisfying(v -> {
        assertThat(v.versionNumber()).isEqualTo(2);
        assertThat(v.xml()).isEqualTo("<definitions>v2</definitions>");
        assertThat(v.published()).isTrue();
      });

      assertThat(store.findByKeyAndVersion("greetProcess", 1)).hasValueSatisfying(
          v -> assertThat(v.published()).isFalse());

      List<WorkflowVersion> all = store.findAllVersions("greetProcess");
      assertThat(all).hasSize(2);
      assertThat(all).extracting(WorkflowVersion::versionNumber).containsExactly(1, 2);

      // Now mutate through the fresh factory and confirm the mutation is itself durable: publish
      // a third version, which should demote v2.
      store.save(new WorkflowVersion("greetProcess", 3, "greetProcess.bpmn", "<definitions>v3</definitions>", true));
    } finally {
      emf2.close();
    }

    EntityManagerFactory emf3 = createEntityManagerFactory(jdbcUrl);
    try {
      JpaWorkflowVersionStore store = new JpaWorkflowVersionStore(emf3);

      assertThat(store.findPublished("greetProcess")).hasValueSatisfying(
          v -> assertThat(v.versionNumber()).isEqualTo(3));
      assertThat(store.findByKeyAndVersion("greetProcess", 2)).hasValueSatisfying(
          v -> assertThat(v.published()).isFalse());
      assertThat(store.findAllVersions("greetProcess")).hasSize(3);
    } finally {
      emf3.close();
    }
  }

  private EntityManagerFactory createEntityManagerFactory(String jdbcUrl) {
    requireGenuinelyFileBackedUrl(jdbcUrl);
    applyChangelog(jdbcUrl);
    return Persistence.createEntityManagerFactory("flow-repository", Map.of(
        "jakarta.persistence.jdbc.url", jdbcUrl,
        "jakarta.persistence.jdbc.driver", "org.h2.Driver",
        "jakarta.persistence.jdbc.user", "sa",
        "jakarta.persistence.jdbc.password", "",
        "hibernate.hbm2ddl.auto", "validate"));
  }

  /**
   * Mirrors what a real deployment must do before ever building an {@code EntityManagerFactory}
   * for this persistence unit: run {@link WorkflowRepositorySchemaMigrator} against the same
   * database. With {@code hibernate.hbm2ddl.auto=validate} (see {@code createEntityManagerFactory}
   * above and {@code persistence.xml}), skipping this would make {@code Persistence
   * .createEntityManagerFactory} fail loudly instead of Hibernate quietly creating the schema.
   */
  private static void applyChangelog(String jdbcUrl) {
    try (Connection connection = DriverManager.getConnection(jdbcUrl, "sa", "")) {
      WorkflowRepositorySchemaMigrator.migrate(connection);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to connect for flow-repository schema migration", e);
    }
  }

  /**
   * This whole test's premise is that closing an {@link EntityManagerFactory} and opening an
   * independent one against the same URL simulates a real restart. An in-memory H2 URL such as
   * {@code jdbc:h2:mem:...;DB_CLOSE_DELAY=-1} would keep the database alive in this JVM across
   * {@code close()}, so every assertion below would still pass — for a trivial reason that proves
   * nothing about durability. Guarding the one shared factory-construction helper, rather than
   * just commenting it, means a future edit can't silently swap the URL without this failing
   * loudly first — the same discipline {@code flow-casework}'s own restart test uses.
   */
  private static void requireGenuinelyFileBackedUrl(String jdbcUrl) {
    if (!jdbcUrl.startsWith("jdbc:h2:file:") || jdbcUrl.contains(":mem:")) {
      throw new AssertionError(
          "This test only proves anything if every EntityManagerFactory in it is backed by a "
              + "genuine on-disk H2 file, not an in-memory database that would survive close() "
              + "and defeat the restart simulation. Got jdbcUrl='" + jdbcUrl + "'.");
    }
  }

}
