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

import java.util.List;
import java.util.Optional;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/**
 * A {@link WorkflowVersionStore} durable across restarts: every call opens its own transaction
 * against the supplied {@link EntityManagerFactory} (see {@link JpaTransactions}). The factory's
 * datasource is this class's only dependency — how it was built (a plain {@code Persistence
 * .createEntityManagerFactory}, or a Spring-managed one from a future {@code
 * starter-flow-repository} module) is deliberately not this class's concern, the same separation
 * {@code flow-casework}/{@code starter-flow-casework} already established.
 *
 * <p>{@code save} preserves {@link InMemoryWorkflowVersionStore}'s exact semantics: saving a
 * version with {@code published=true} demotes any other currently-published version of the same
 * key, so at most one version per key is published at a time — done here as two statements inside
 * one transaction (demote the others, then upsert this one), not a separate unguarded step.
 */
public class JpaWorkflowVersionStore implements WorkflowVersionStore {

  private final EntityManagerFactory emf;

  public JpaWorkflowVersionStore(EntityManagerFactory emf) {
    this.emf = emf;
  }

  @Override
  public WorkflowVersion save(WorkflowVersion version) {
    return JpaTransactions.execute(emf, em -> {
      if (version.published()) {
        demoteOtherPublishedVersions(em, version.workflowKey(), version.versionNumber());
      }
      WorkflowVersionEntity existing = findEntity(em, version.workflowKey(), version.versionNumber());
      if (existing != null) {
        existing.setResourceName(version.resourceName());
        existing.setXml(version.xml());
        existing.setPublished(version.published());
      } else {
        em.persist(new WorkflowVersionEntity(
            version.workflowKey(), version.versionNumber(), version.resourceName(), version.xml(), version.published()));
      }
      return version;
    });
  }

  @Override
  public Optional<WorkflowVersion> findPublished(String workflowKey) {
    return JpaTransactions.execute(emf, em -> em.createQuery(
            "select w from WorkflowVersionEntity w where w.workflowKey = :key and w.published = true",
            WorkflowVersionEntity.class)
        .setParameter("key", workflowKey)
        .getResultStream()
        .findFirst()
        .map(this::toDomain));
  }

  @Override
  public Optional<WorkflowVersion> findByKeyAndVersion(String workflowKey, int versionNumber) {
    return JpaTransactions.execute(emf, em ->
        Optional.ofNullable(findEntity(em, workflowKey, versionNumber)).map(this::toDomain));
  }

  @Override
  public List<WorkflowVersion> findAllVersions(String workflowKey) {
    return JpaTransactions.execute(emf, em -> em.createQuery(
            "select w from WorkflowVersionEntity w where w.workflowKey = :key order by w.versionNumber",
            WorkflowVersionEntity.class)
        .setParameter("key", workflowKey)
        .getResultList()
        .stream()
        .map(this::toDomain)
        .toList());
  }

  private void demoteOtherPublishedVersions(EntityManager em, String workflowKey, int excludingVersionNumber) {
    em.createQuery(
            "select w from WorkflowVersionEntity w where w.workflowKey = :key and w.published = true and w.versionNumber <> :versionNumber",
            WorkflowVersionEntity.class)
        .setParameter("key", workflowKey)
        .setParameter("versionNumber", excludingVersionNumber)
        .getResultList()
        .forEach(other -> other.setPublished(false));
  }

  private WorkflowVersionEntity findEntity(EntityManager em, String workflowKey, int versionNumber) {
    return em.createQuery(
            "select w from WorkflowVersionEntity w where w.workflowKey = :key and w.versionNumber = :versionNumber",
            WorkflowVersionEntity.class)
        .setParameter("key", workflowKey)
        .setParameter("versionNumber", versionNumber)
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  private WorkflowVersion toDomain(WorkflowVersionEntity entity) {
    return new WorkflowVersion(
        entity.getWorkflowKey(), entity.getVersionNumber(), entity.getResourceName(), entity.getXml(), entity.isPublished());
  }

}
