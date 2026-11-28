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
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** A single-process {@link CaseProcessInstanceStore}; a JPA-backed store is a separate open item. */
public class InMemoryCaseProcessInstanceStore implements CaseProcessInstanceStore {

  private final ConcurrentHashMap<String, List<String>> processInstanceIdsByCaseId = new ConcurrentHashMap<>();

  @Override
  public void associate(String caseId, String processInstanceId) {
    processInstanceIdsByCaseId.computeIfAbsent(caseId, k -> new CopyOnWriteArrayList<>()).add(processInstanceId);
  }

  @Override
  public List<String> findProcessInstanceIdsByCaseId(String caseId) {
    return new ArrayList<>(processInstanceIdsByCaseId.getOrDefault(caseId, List.of()));
  }

}
