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

import org.cibseven.bpm.flow.audit.AuditTimelineEntry;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Temporal;
import jakarta.persistence.TemporalType;

/**
 * JPA row backing one {@link CaseEventStore} entry. Always rendered back as
 * {@link AuditTimelineEntry.Type#CASE_EVENT} — this store only ever records that one type.
 */
@Entity
@Table(name = "FLOW_CASE_EVENT")
class CaseEventEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  @Column(name = "ID")
  private Long id;

  @Column(name = "CASE_ID", nullable = false, length = 64)
  private String caseId;

  @Temporal(TemporalType.TIMESTAMP)
  @Column(name = "OCCURRED_AT", nullable = false)
  private Date occurredAt;

  @Column(name = "ACTOR_ID", length = 255)
  private String actorId;

  @Column(name = "DESCRIPTION", nullable = false, length = 1000)
  private String description;

  protected CaseEventEntity() {
    // JPA
  }

  CaseEventEntity(String caseId, Date occurredAt, String actorId, String description) {
    this.caseId = caseId;
    this.occurredAt = occurredAt;
    this.actorId = actorId;
    this.description = description;
  }

  AuditTimelineEntry toDomain() {
    return new AuditTimelineEntry(occurredAt, actorId, AuditTimelineEntry.Type.CASE_EVENT, description);
  }

  String getCaseId() {
    return caseId;
  }

}
