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

import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.runtime.Execution;

/**
 * {@link CaseAutomationDispatcher}'s sibling: that class decides when a case event should start a
 * <em>new</em> BPMN process instance; this class delivers an external signal (e.g. a webhook
 * callback) to a case's <em>already-running</em> instance. Both reuse CIB7's own native message
 * mechanism rather than inventing a second correlation scheme — this one just targets an existing
 * execution instead of a start event.
 *
 * <p>Deliberately does <strong>not</strong> use {@code RuntimeService#correlateMessage(String,
 * String, Map)} with the case id as business key, and — just as importantly — does
 * <strong>not</strong> use {@code createMessageCorrelation(...).processInstanceId(id).correlate()}
 * either, even though that looks instance-scoped. Both were checked against this fork's actual
 * correlation mechanism ({@code DefaultCorrelationHandler#correlateMessage}): when zero matching
 * <em>executions</em> are found for a correlation, it falls through to resolving a start-event
 * process definition by message name, <strong>ignoring {@code processInstanceId} entirely</strong>
 * — that fallback is only disabled by {@code executionsOnly()}, a method that exists on the impl
 * class but is not reachable through the public {@code MessageCorrelationBuilder} interface this
 * service has access to. Confirmed live: a signal whose message name happens to also be a
 * deployed process's start-event message silently started an unrelated new instance even with
 * {@code processInstanceId(id)} set.
 *
 * <p>Instead, this resolves the case's actual process instance ids (the same union
 * {@link CaseTimelineQueryService} already computes: via {@link TaskExtensionStore#findByCaseId}
 * and {@link CaseProcessInstanceStore#findProcessInstanceIdsByCaseId}), queries for the exact
 * waiting {@link Execution} scoped to both that instance id and the message's event subscription
 * ({@code ExecutionQuery#processInstanceId(String)} + {@code #messageEventSubscriptionName(String)}),
 * and — only once a real subscribed execution id is in hand — delivers the message directly to
 * that execution via {@code RuntimeService#messageEventReceived(String, String, Map)}. That method
 * never resolves process definitions or start events at all; per its own contract it either
 * notifies the named execution or throws, so this path structurally cannot start a new instance.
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
      throw NoWaitingProcessInstanceException.noProcessInstanceAtAll(caseId, messageName);
    }

    for (String processInstanceId : candidateInstanceIds) {
      Execution waitingExecution = runtimeService.createExecutionQuery()
          .processInstanceId(processInstanceId)
          .messageEventSubscriptionName(messageName)
          .singleResult();
      if (waitingExecution != null) {
        runtimeService.messageEventReceived(messageName, waitingExecution.getId(), variables);
        caseEventStore.record(caseId, SIGNAL_ACTOR_ID,
            "External signal '" + messageName + "' delivered to process instance " + processInstanceId);
        return;
      }
    }

    throw NoWaitingProcessInstanceException.noInstanceWaitingOnMessage(caseId, messageName);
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
