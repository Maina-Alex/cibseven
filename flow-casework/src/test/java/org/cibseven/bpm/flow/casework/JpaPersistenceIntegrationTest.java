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

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;

/**
 * Proves the JPA-backed stores are durable across an actual process restart, not just an
 * in-process cache: the schema is created via the real {@link CaseworkSchemaMigrator} Liquibase
 * changelog (not Hibernate's {@code hbm2ddl.auto}, which is set to {@code validate} only), then
 * everything is written through one {@link EntityManagerFactory}, that factory is closed
 * completely (tearing down Hibernate's session factory and connection pool), and a second,
 * independently-constructed factory is pointed at the same on-disk H2 file to read it back — the
 * only thing carried between the two halves of this test is the file on disk.
 */
class JpaPersistenceIntegrationTest {

  @TempDir
  Path tempDir;

  @Test
  void caseStateSurvivesClosingAndReopeningTheEntityManagerFactory() {
    String jdbcUrl = "jdbc:h2:file:" + tempDir.resolve("casework-restart-test");

    String caseId;
    EntityManagerFactory emf1 = createEntityManagerFactory(jdbcUrl);
    try {
      JpaCaseStore caseStore = new JpaCaseStore(emf1);
      JpaTaskExtensionStore taskExtensionStore = new JpaTaskExtensionStore(emf1);
      JpaCaseEventStore caseEventStore = new JpaCaseEventStore(emf1);
      JpaCaseAutomationRuleStore ruleStore = new JpaCaseAutomationRuleStore(emf1);
      JpaCaseProcessInstanceStore processInstanceStore = new JpaCaseProcessInstanceStore(emf1);

      Case created = caseStore.create("Durability check");
      caseId = created.id();

      caseEventStore.record(caseId, "alice", "Case '" + created.title() + "' created");

      TaskExtension extension = taskExtensionStore.getOrCreate("task-1").withCase(caseId, "process-instance-1");
      taskExtensionStore.save(extension);

      ruleStore.registerRule(CaseEventType.TASK_COMPLETED, "caseEscalationRequested");
      processInstanceStore.associate(caseId, "process-instance-2");

      // Sanity check against the same factory before it's torn down.
      assertThat(caseStore.findById(caseId)).isPresent();
    } finally {
      // The "restart": tear down the session factory and connection pool completely. Nothing
      // from emf1 is reachable after this — a second read through it would throw.
      emf1.close();
    }

    EntityManagerFactory emf2 = createEntityManagerFactory(jdbcUrl);
    try {
      JpaCaseStore caseStore = new JpaCaseStore(emf2);
      JpaTaskExtensionStore taskExtensionStore = new JpaTaskExtensionStore(emf2);
      JpaCaseEventStore caseEventStore = new JpaCaseEventStore(emf2);
      JpaCaseAutomationRuleStore ruleStore = new JpaCaseAutomationRuleStore(emf2);
      JpaCaseProcessInstanceStore processInstanceStore = new JpaCaseProcessInstanceStore(emf2);

      Optional<Case> reread = caseStore.findById(caseId);
      assertThat(reread).isPresent();
      assertThat(reread.get().id()).isEqualTo(caseId);
      assertThat(reread.get().title()).isEqualTo("Durability check");
      assertThat(reread.get().status()).isEqualTo(Case.Status.OPEN);

      assertThat(taskExtensionStore.findByTaskId("task-1")).hasValueSatisfying(ext -> {
        assertThat(ext.caseId()).isEqualTo(caseId);
        assertThat(ext.processInstanceId()).isEqualTo("process-instance-1");
      });
      assertThat(taskExtensionStore.findByCaseId(caseId)).hasSize(1);

      assertThat(caseEventStore.findByCaseId(caseId)).anySatisfy(entry -> {
        assertThat(entry.actorId()).isEqualTo("alice");
        assertThat(entry.description()).contains("created");
      });

      assertThat(ruleStore.findMessageFor(CaseEventType.TASK_COMPLETED)).hasValue("caseEscalationRequested");

      assertThat(processInstanceStore.findProcessInstanceIdsByCaseId(caseId)).containsExactly("process-instance-2");

      // Now mutate through the fresh factory and confirm the mutation is itself durable.
      Case closed = caseStore.close(caseId);
      assertThat(closed.status()).isEqualTo(Case.Status.CLOSED);
    } finally {
      emf2.close();
    }

    EntityManagerFactory emf3 = createEntityManagerFactory(jdbcUrl);
    try {
      Optional<Case> afterSecondRestart = new JpaCaseStore(emf3).findById(caseId);
      assertThat(afterSecondRestart).isPresent();
      assertThat(afterSecondRestart.get().status()).isEqualTo(Case.Status.CLOSED);
    } finally {
      emf3.close();
    }
  }

  private EntityManagerFactory createEntityManagerFactory(String jdbcUrl) {
    requireGenuinelyFileBackedUrl(jdbcUrl);
    applyChangelog(jdbcUrl);
    return Persistence.createEntityManagerFactory("flow-casework", Map.of(
        "jakarta.persistence.jdbc.url", jdbcUrl,
        "jakarta.persistence.jdbc.driver", "org.h2.Driver",
        "jakarta.persistence.jdbc.user", "sa",
        "jakarta.persistence.jdbc.password", "",
        "hibernate.hbm2ddl.auto", "validate"));
  }

  /**
   * Mirrors what a real deployment must do before ever building an {@code EntityManagerFactory}
   * for this persistence unit: run {@link CaseworkSchemaMigrator} against the same database.
   * With {@code hibernate.hbm2ddl.auto=validate} (see {@code createEntityManagerFactory} above
   * and {@code persistence.xml}), skipping this would make {@code Persistence
   * .createEntityManagerFactory} fail loudly instead of Hibernate quietly creating the schema.
   */
  private static void applyChangelog(String jdbcUrl) {
    try (Connection connection = DriverManager.getConnection(jdbcUrl, "sa", "")) {
      CaseworkSchemaMigrator.migrate(connection);
    } catch (SQLException e) {
      throw new IllegalStateException("Failed to connect for flow-casework schema migration", e);
    }
  }

  /**
   * This whole test's premise is that closing an {@link EntityManagerFactory} and opening an
   * independent one against the same URL simulates a real restart. An in-memory H2 URL such as
   * {@code jdbc:h2:mem:...;DB_CLOSE_DELAY=-1} would keep the database alive in this JVM across
   * {@code close()}, so every assertion below would still pass — for a trivial reason that proves
   * nothing about durability. Guarding the one shared factory-construction helper, rather than
   * just commenting it, means a future edit can't silently swap the URL without this failing
   * loudly first.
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
