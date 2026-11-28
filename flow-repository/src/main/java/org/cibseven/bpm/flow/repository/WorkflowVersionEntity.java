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

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/**
 * JPA row backing one {@link WorkflowVersion}. The surrogate {@code ID} is this entity's own
 * concern only; {@link WorkflowVersion} itself has no id field — callers address a version by
 * {@code (workflowKey, versionNumber)}, enforced here as a unique constraint, not the primary key,
 * so {@code (workflowKey, versionNumber)} lookups stay ordinary indexed queries rather than a
 * composite-key join. Reconstruction goes through {@link JpaWorkflowVersionStore#toDomain}.
 */
@Entity
@Table(name = "FLOW_WORKFLOW_VERSION",
    uniqueConstraints = @UniqueConstraint(columnNames = { "WORKFLOW_KEY", "VERSION_NUMBER" }))
class WorkflowVersionEntity {

  /** Matches the changelog's VARCHAR(1000000) column for XML — see the field's own comment. */
  static final int XML_LENGTH = 1_000_000;

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  @Column(name = "ID")
  private Long id;

  @Column(name = "WORKFLOW_KEY", nullable = false, length = 255)
  private String workflowKey;

  @Column(name = "VERSION_NUMBER", nullable = false)
  private int versionNumber;

  @Column(name = "RESOURCE_NAME", nullable = false, length = 255)
  private String resourceName;

  // @Lob on a String maps to Postgres's OID large-object type, not a plain TEXT/VARCHAR column
  // (the Liquibase changelog's CLOB column type resolves to Postgres's TEXT) - LONGVARCHAR keeps
  // this an ordinary text column on every vendor, but each dialect's *default* LONGVARCHAR length
  // disagrees (H2 defaults to varchar(32600); Postgres's is unbounded text), so the length is
  // pinned explicitly here AND in the changelog's matching VARCHAR(XML_LENGTH) column so both
  // vendors agree on the same declared size. Caught by JpaWorkflowRepositoryPostgresIntegrationTest.
  @JdbcTypeCode(SqlTypes.LONGVARCHAR)
  @Column(name = "XML", nullable = false, length = WorkflowVersionEntity.XML_LENGTH)
  private String xml;

  @Column(name = "PUBLISHED", nullable = false)
  private boolean published;

  protected WorkflowVersionEntity() {
    // JPA
  }

  WorkflowVersionEntity(String workflowKey, int versionNumber, String resourceName, String xml, boolean published) {
    this.workflowKey = workflowKey;
    this.versionNumber = versionNumber;
    this.resourceName = resourceName;
    this.xml = xml;
    this.published = published;
  }

  String getWorkflowKey() {
    return workflowKey;
  }

  int getVersionNumber() {
    return versionNumber;
  }

  String getResourceName() {
    return resourceName;
  }

  void setResourceName(String resourceName) {
    this.resourceName = resourceName;
  }

  String getXml() {
    return xml;
  }

  void setXml(String xml) {
    this.xml = xml;
  }

  boolean isPublished() {
    return published;
  }

  void setPublished(boolean published) {
    this.published = published;
  }

}
