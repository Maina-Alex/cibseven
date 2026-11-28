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

import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/**
 * A {@link CaseStore} durable across restarts: every call opens its own transaction against the
 * supplied {@link EntityManagerFactory} (see {@link JpaTransactions}). The factory's datasource
 * is this class's only dependency — how it was built (a plain {@code Persistence
 * .createEntityManagerFactory}, or a Spring {@code LocalContainerEntityManagerFactoryBean} from a
 * future {@code starter-flow-casework} module) is deliberately not this class's concern, the same
 * separation {@code flow-job-executor}/{@code starter-flow-job-executor} already established.
 */
public class JpaCaseStore implements CaseStore {

  private final EntityManagerFactory emf;

  public JpaCaseStore(EntityManagerFactory emf) {
    this.emf = emf;
  }

  @Override
  public Case create(String title) {
    Case created = new Case(UUID.randomUUID().toString(), title, new Date());
    JpaTransactions.execute(emf, em -> {
      em.persist(new CaseEntity(created.id(), created.title(), created.openedAt(), created.status(), null));
      return null;
    });
    return created;
  }

  @Override
  public Optional<Case> findById(String caseId) {
    return JpaTransactions.execute(emf, em -> Optional.ofNullable(em.find(CaseEntity.class, caseId)).map(this::toDomain));
  }

  @Override
  public Case close(String caseId) {
    return JpaTransactions.execute(emf, em -> {
      CaseEntity entity = require(em, caseId);
      entity.setStatus(Case.Status.CLOSED);
      entity.setClosedAt(new Date());
      return toDomain(entity);
    });
  }

  @Override
  public Case reopen(String caseId) {
    return JpaTransactions.execute(emf, em -> {
      CaseEntity entity = require(em, caseId);
      entity.setStatus(Case.Status.REOPENED);
      entity.setClosedAt(null);
      return toDomain(entity);
    });
  }

  private CaseEntity require(EntityManager em, String caseId) {
    CaseEntity entity = em.find(CaseEntity.class, caseId);
    if (entity == null) {
      throw new IllegalArgumentException("No case with id '" + caseId + "'");
    }
    return entity;
  }

  private Case toDomain(CaseEntity entity) {
    return new Case(entity.getId(), entity.getTitle(), entity.getOpenedAt(), entity.getStatus(), entity.getClosedAt());
  }

}
