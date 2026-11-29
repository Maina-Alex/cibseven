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

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.cibseven.bpm.engine.MismatchingMessageCorrelationException;
import org.cibseven.bpm.engine.RuntimeService;

/**
 * {@link CaseAutomationDispatcher}'s sibling: that class decides when a case event should start a
 * <em>new</em> BPMN process instance; this class delivers an external signal (e.g. a webhook
 * callback) to a case's <em>already-running</em> instance. Both reuse CIB7's own native message
 * mechanism rather than inventing a second correlation scheme — this one just targets an existing
 * execution instead of a start event.
 *
 * <p>Deliberately does <strong>not</strong> use {@code RuntimeService#correlateMessage(String,
 * String, Map)} with the case id as business key: that overload's contract (verified against this
 * fork's {@code RuntimeService}) correlates to a waiting execution with that business key
 * <em>or</em> a process definition that can be started by the same message — a signal meant only
 * for an existing instance could silently start an unrelated new one if some deployed process
 * happens to share the message name as a start event. Instead, this resolves the case's actual
 * process instance ids (the same union {@link CaseTimelineQueryService} already computes: via
 * {@link TaskExtensionStore#findByCaseId} and {@link CaseProcessInstanceStore#findProcessInstanceIdsByCaseId})
 * and correlates with {@code createMessageCorrelation(...).processInstanceId(id)}, which can only
 * ever match an execution already inside that specific, already-existing instance — never a start
 * event. One of those candidate instances is tried at a time; the first that is actually waiting
 * on the message wins.
 */
public class CaseExternalSignalService {

  private static final String SIGNAL_ACTOR_ID = "system:external-signal";

  private final RuntimeService runtimeService;
  private final TaskExtensionStore taskExtensionStore;
  private final CaseProcessInstanceStore processInstanceStore;
  private final CaseEventStore caseEventStore;

  public CaseExternalSignalService(RuntimeService runtimeService, TaskExtensionStore taskExtensionStore,
      CaseProcessInstanceStore processInstanceStore, CaseEventStore caseEventStore) {
    this.runtimeService = runtimeService;
    this.taskExtensionStore = taskExtensionStore;
    this.processInstanceStore = processInstanceStore;
    this.caseEventStore = caseEventStore;
  }

  public void sendSignal(String caseId, String messageName, Map<String, Object> variables) {
    Set<String> candidateInstanceIds = processInstanceIdsForCase(caseId);
    if (candidateInstanceIds.isEmpty()) {
      throw new NoWaitingProcessInstanceException(caseId, messageName);
    }

    MismatchingMessageCorrelationException lastFailure = null;
    for (String processInstanceId : candidateInstanceIds) {
      try {
        runtimeService.createMessageCorrelation(messageName)
            .processInstanceId(processInstanceId)
            .setVariables(variables)
            .correlate();
        caseEventStore.record(caseId, SIGNAL_ACTOR_ID,
            "External signal '" + messageName + "' delivered to process instance " + processInstanceId);
        return;
      } catch (MismatchingMessageCorrelationException e) {
        lastFailure = e;
      }
    }

    throw new NoWaitingProcessInstanceException(caseId, messageName, lastFailure);
  }

  private Set<String> processInstanceIdsForCase(String caseId) {
    Set<String> processInstanceIds = new HashSet<>();
    for (TaskExtension extension : taskExtensionStore.findByCaseId(caseId)) {
      if (extension.processInstanceId() != null) {
        processInstanceIds.add(extension.processInstanceId());
      }
    }
    processInstanceIds.addAll(processInstanceStore.findProcessInstanceIdsByCaseId(caseId));
    return processInstanceIds;
  }

}
