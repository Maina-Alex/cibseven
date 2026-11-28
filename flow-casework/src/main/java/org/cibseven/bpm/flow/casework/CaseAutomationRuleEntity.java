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
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** JPA row backing one {@link CaseAutomationRuleStore} entry: one message name per event type. */
@Entity
@Table(name = "FLOW_CASE_AUTOMATION_RULE")
class CaseAutomationRuleEntity {

  @Id
  @Enumerated(EnumType.STRING)
  @Column(name = "EVENT_TYPE", length = 40)
  private CaseEventType eventType;

  @Column(name = "MESSAGE_NAME", nullable = false, length = 255)
  private String messageName;

  protected CaseAutomationRuleEntity() {
    // JPA
  }

  CaseAutomationRuleEntity(CaseEventType eventType, String messageName) {
    this.eventType = eventType;
    this.messageName = messageName;
  }

  CaseEventType getEventType() {
    return eventType;
  }

  String getMessageName() {
    return messageName;
  }

  void setMessageName(String messageName) {
    this.messageName = messageName;
  }

}
