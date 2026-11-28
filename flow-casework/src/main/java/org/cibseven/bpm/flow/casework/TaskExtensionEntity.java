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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** JPA row backing one {@link TaskExtension}, keyed by the CIB7 task's own id. */
@Entity
@Table(name = "FLOW_TASK_EXTENSION")
class TaskExtensionEntity {

  @Id
  @Column(name = "TASK_ID", length = 64)
  private String taskId;

  @Column(name = "CASE_ID", length = 64)
  private String caseId;

  @Column(name = "PROCESS_INSTANCE_ID", length = 64)
  private String processInstanceId;

  @Column(name = "RECOMMENDED_DISPOSITION", length = 255)
  private String recommendedDisposition;

  @Column(name = "FINAL_DISPOSITION", length = 255)
  private String finalDisposition;

  protected TaskExtensionEntity() {
    // JPA
  }

  TaskExtensionEntity(TaskExtension extension) {
    apply(extension);
  }

  void apply(TaskExtension extension) {
    this.taskId = extension.taskId();
    this.caseId = extension.caseId();
    this.processInstanceId = extension.processInstanceId();
    this.recommendedDisposition = extension.recommendedDisposition();
    this.finalDisposition = extension.finalDisposition();
  }

  TaskExtension toDomain() {
    return new TaskExtension(taskId, caseId, processInstanceId, recommendedDisposition, finalDisposition);
  }

  String getTaskId() {
    return taskId;
  }

  String getCaseId() {
    return caseId;
  }

}
