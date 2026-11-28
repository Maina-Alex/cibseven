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
import java.util.Optional;

import jakarta.persistence.EntityManagerFactory;

/** A {@link TaskExtensionStore} durable across restarts; see {@link JpaCaseStore} for the pattern. */
public class JpaTaskExtensionStore implements TaskExtensionStore {

  private final EntityManagerFactory emf;

  public JpaTaskExtensionStore(EntityManagerFactory emf) {
    this.emf = emf;
  }

  @Override
  public TaskExtension getOrCreate(String taskId) {
    return JpaTransactions.execute(emf, em -> {
      TaskExtensionEntity entity = em.find(TaskExtensionEntity.class, taskId);
      if (entity == null) {
        TaskExtension created = new TaskExtension(taskId);
        em.persist(new TaskExtensionEntity(created));
        return created;
      }
      return entity.toDomain();
    });
  }

  @Override
  public Optional<TaskExtension> findByTaskId(String taskId) {
    return JpaTransactions.execute(emf,
        em -> Optional.ofNullable(em.find(TaskExtensionEntity.class, taskId)).map(TaskExtensionEntity::toDomain));
  }

  @Override
  public TaskExtension save(TaskExtension extension) {
    return JpaTransactions.execute(emf, em -> {
      TaskExtensionEntity entity = em.find(TaskExtensionEntity.class, extension.taskId());
      if (entity == null) {
        em.persist(new TaskExtensionEntity(extension));
      } else {
        entity.apply(extension);
      }
      return extension;
    });
  }

  @Override
  public List<TaskExtension> findByCaseId(String caseId) {
    return JpaTransactions.execute(emf, em -> em
        .createQuery("select e from TaskExtensionEntity e where e.caseId = :caseId", TaskExtensionEntity.class)
        .setParameter("caseId", caseId)
        .getResultList()
        .stream()
        .map(TaskExtensionEntity::toDomain)
        .toList());
  }

}
