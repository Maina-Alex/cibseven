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

import java.util.Comparator;
import java.util.Date;
import java.util.List;

import org.cibseven.bpm.flow.audit.AuditTimelineEntry;

import jakarta.persistence.EntityManagerFactory;

/** A {@link CaseEventStore} durable across restarts; see {@link JpaCaseStore} for the pattern. */
public class JpaCaseEventStore implements CaseEventStore {

  private final EntityManagerFactory emf;

  public JpaCaseEventStore(EntityManagerFactory emf) {
    this.emf = emf;
  }

  @Override
  public void record(String caseId, String actorId, String description) {
    record(caseId, new Date(), actorId, description);
  }

  @Override
  public void record(String caseId, Date timestamp, String actorId, String description) {
    JpaTransactions.execute(emf, em -> {
      em.persist(new CaseEventEntity(caseId, timestamp, actorId, description));
      return null;
    });
  }

  @Override
  public List<AuditTimelineEntry> findByCaseId(String caseId) {
    return JpaTransactions.execute(emf, em -> em
        .createQuery("select e from CaseEventEntity e where e.caseId = :caseId", CaseEventEntity.class)
        .setParameter("caseId", caseId)
        .getResultList()
        .stream()
        .map(CaseEventEntity::toDomain)
        .sorted(Comparator.comparing(AuditTimelineEntry::timestamp))
        .toList());
  }

}
