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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Temporal;
import jakarta.persistence.TemporalType;

/** JPA row backing one {@link Case}. Reconstruction goes through {@link JpaCaseStore#toDomain}. */
@Entity
@Table(name = "FLOW_CASE")
class CaseEntity {

  @Id
  @Column(name = "ID", length = 64)
  private String id;

  @Column(name = "TITLE", nullable = false, length = 255)
  private String title;

  @Temporal(TemporalType.TIMESTAMP)
  @Column(name = "OPENED_AT", nullable = false)
  private Date openedAt;

  @Enumerated(EnumType.STRING)
  @Column(name = "STATUS", nullable = false, length = 20)
  private Case.Status status;

  @Temporal(TemporalType.TIMESTAMP)
  @Column(name = "CLOSED_AT")
  private Date closedAt;

  protected CaseEntity() {
    // JPA
  }

  CaseEntity(String id, String title, Date openedAt, Case.Status status, Date closedAt) {
    this.id = id;
    this.title = title;
    this.openedAt = openedAt;
    this.status = status;
    this.closedAt = closedAt;
  }

  String getId() {
    return id;
  }

  String getTitle() {
    return title;
  }

  Date getOpenedAt() {
    return openedAt;
  }

  Case.Status getStatus() {
    return status;
  }

  void setStatus(Case.Status status) {
    this.status = status;
  }

  Date getClosedAt() {
    return closedAt;
  }

  void setClosedAt(Date closedAt) {
    this.closedAt = closedAt;
  }

}
