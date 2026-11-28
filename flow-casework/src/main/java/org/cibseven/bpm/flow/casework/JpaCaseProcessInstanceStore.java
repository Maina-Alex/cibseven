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

import java.util.List;

import jakarta.persistence.EntityManagerFactory;

/** A {@link CaseProcessInstanceStore} durable across restarts; see {@link JpaCaseStore} for the pattern. */
public class JpaCaseProcessInstanceStore implements CaseProcessInstanceStore {

  private final EntityManagerFactory emf;

  public JpaCaseProcessInstanceStore(EntityManagerFactory emf) {
    this.emf = emf;
  }

  @Override
  public void associate(String caseId, String processInstanceId) {
    JpaTransactions.execute(emf, em -> {
      em.persist(new CaseProcessInstanceEntity(caseId, processInstanceId));
      return null;
    });
  }

  @Override
  public List<String> findProcessInstanceIdsByCaseId(String caseId) {
    return JpaTransactions.execute(emf, em -> em
        .createQuery("select e.processInstanceId from CaseProcessInstanceEntity e where e.caseId = :caseId", String.class)
        .setParameter("caseId", caseId)
        .getResultList());
  }

}
