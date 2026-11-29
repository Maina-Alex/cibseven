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
package org.cibseven.bpm.flow.aitask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.cibseven.bpm.engine.HistoryService;
import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.history.HistoricTaskInstance;

/**
 * Resolves the graduation-analytics history for one task pair: every completed Human Task
 * instance under a process-definition key whose deployed version's AI Task configuration
 * matches the current version's {@link TaskPairFingerprint}.
 *
 * <p>{@code HistoricTaskInstanceQuery.processDefinitionKey(...)} is the version-independent
 * business key CIB7 exposes — by itself it pools history across every version ever deployed
 * under that key. That is the right default (a republish that only touches layout, or fixes
 * an unrelated step elsewhere in the process, should not throw away hard-won agreement-rate
 * history), but it is wrong the moment a republish changes the task pair's own SOP
 * prompt/confidence threshold/tool palette: that version describes different AI behavior, and
 * pooling it with earlier versions' history would let a changed AI silently inherit history it
 * never earned. This service resolves that by fingerprinting each matched instance's own
 * deployed version and excluding any whose fingerprint differs from the version being
 * evaluated — key-scoped by default, reset only when the task pair's own configuration
 * actually changed, not on every version bump.
 */
public class GraduationHistoryQueryService {

  private final HistoryService historyService;
  private final RepositoryService repositoryService;

  public GraduationHistoryQueryService(HistoryService historyService, RepositoryService repositoryService) {
    this.historyService = historyService;
    this.repositoryService = repositoryService;
  }

  /**
   * Convenience overload: evaluates against the current latest-deployed version under
   * {@code processDefinitionKey}.
   */
  public List<HistoricTaskInstance> currentFingerprintScopedHistory(String processDefinitionKey, String taskDefinitionKey, String aiActivityId) {
    String latestProcessDefinitionId = repositoryService.createProcessDefinitionQuery()
        .processDefinitionKey(processDefinitionKey)
        .latestVersion()
        .singleResult()
        .getId();
    return currentFingerprintScopedHistory(processDefinitionKey, taskDefinitionKey, aiActivityId, latestProcessDefinitionId);
  }

  /**
   * Evaluates against an explicit reference version, so a caller can ask "what history would
   * this specific version see" without that version having to be the latest deployed one.
   */
  public List<HistoricTaskInstance> currentFingerprintScopedHistory(
      String processDefinitionKey, String taskDefinitionKey, String aiActivityId, String referenceProcessDefinitionId) {
    TaskPairFingerprint referenceFingerprint = TaskPairFingerprintReader.readFrom(repositoryService, referenceProcessDefinitionId, aiActivityId);

    List<HistoricTaskInstance> keyScopedHistory = historyService.createHistoricTaskInstanceQuery()
        .processDefinitionKey(processDefinitionKey)
        .taskDefinitionKey(taskDefinitionKey)
        .list();

    Map<String, TaskPairFingerprint> fingerprintByProcessDefinitionId = new HashMap<>();
    List<HistoricTaskInstance> matching = new ArrayList<>();
    for (HistoricTaskInstance instance : keyScopedHistory) {
      TaskPairFingerprint instanceFingerprint = fingerprintByProcessDefinitionId.computeIfAbsent(
          instance.getProcessDefinitionId(),
          processDefinitionId -> TaskPairFingerprintReader.readFrom(repositoryService, processDefinitionId, aiActivityId));
      if (instanceFingerprint.equals(referenceFingerprint)) {
        matching.add(instance);
      }
    }
    return matching;
  }

}
