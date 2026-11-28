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

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.cibseven.bpm.flow.audit.AuditTimelineEntry;

/** A single-process {@link CaseEventStore}; a JPA-backed store is {@link JpaCaseEventStore}. */
public class InMemoryCaseEventStore implements CaseEventStore {

  private final ConcurrentHashMap<String, List<AuditTimelineEntry>> entriesByCaseId = new ConcurrentHashMap<>();

  @Override
  public void record(String caseId, String actorId, String description) {
    record(caseId, new Date(), actorId, description);
  }

  @Override
  public void record(String caseId, Date timestamp, String actorId, String description) {
    entriesByCaseId.computeIfAbsent(caseId, k -> new CopyOnWriteArrayList<>())
        .add(new AuditTimelineEntry(timestamp, actorId, AuditTimelineEntry.Type.CASE_EVENT, description));
  }

  @Override
  public List<AuditTimelineEntry> findByCaseId(String caseId) {
    return new ArrayList<>(entriesByCaseId.getOrDefault(caseId, List.of()));
  }

}
