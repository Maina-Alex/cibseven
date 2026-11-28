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
import java.util.List;

import org.cibseven.bpm.flow.audit.AuditTimelineEntry;

/**
 * Case-level events (created, task linked, task completed, closed, reopened) as
 * {@link AuditTimelineEntry.Type#CASE_EVENT} rows, kept separately from flow-audit's own
 * per-process-instance store so a case's timeline can merge both without flow-audit needing to
 * know cases exist.
 */
public interface CaseEventStore {

  void record(String caseId, String actorId, String description);

  void record(String caseId, Date timestamp, String actorId, String description);

  List<AuditTimelineEntry> findByCaseId(String caseId);

}
