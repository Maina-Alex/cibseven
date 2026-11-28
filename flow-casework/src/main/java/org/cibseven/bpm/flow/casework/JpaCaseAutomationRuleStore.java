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

import java.util.Optional;

import jakarta.persistence.EntityManagerFactory;

/** A {@link CaseAutomationRuleStore} durable across restarts; see {@link JpaCaseStore} for the pattern. */
public class JpaCaseAutomationRuleStore implements CaseAutomationRuleStore {

  private final EntityManagerFactory emf;

  public JpaCaseAutomationRuleStore(EntityManagerFactory emf) {
    this.emf = emf;
  }

  @Override
  public void registerRule(CaseEventType eventType, String messageName) {
    JpaTransactions.execute(emf, em -> {
      CaseAutomationRuleEntity entity = em.find(CaseAutomationRuleEntity.class, eventType);
      if (entity == null) {
        em.persist(new CaseAutomationRuleEntity(eventType, messageName));
      } else {
        entity.setMessageName(messageName);
      }
      return null;
    });
  }

  @Override
  public Optional<String> findMessageFor(CaseEventType eventType) {
    return JpaTransactions.execute(emf,
        em -> Optional.ofNullable(em.find(CaseAutomationRuleEntity.class, eventType)).map(CaseAutomationRuleEntity::getMessageName));
  }

}
