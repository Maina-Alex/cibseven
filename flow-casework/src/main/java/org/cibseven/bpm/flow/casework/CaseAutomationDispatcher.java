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

import java.util.Map;
import java.util.Optional;

import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.runtime.ProcessInstance;

/**
 * The engine-native replacement for a second rules engine: when a case event matches a
 * registered {@link CaseAutomationRuleStore} rule, starts a BPMN process instance against the
 * rule's message, correlated to the case via CIB7's own native message start-event mechanism
 * (verified against this fork's {@code RuntimeService#startProcessInstanceByMessage(String,
 * String, Map)}), using the case id as the new instance's business key. No new correlation
 * mechanism is invented here; this only decides when to call one CIB7 already has.
 */
public class CaseAutomationDispatcher {

  private static final String AUTOMATION_ACTOR_ID = "system:case-automation";

  private final RuntimeService runtimeService;
  private final CaseAutomationRuleStore ruleStore;
  private final CaseProcessInstanceStore processInstanceStore;
  private final CaseEventStore caseEventStore;

  public CaseAutomationDispatcher(RuntimeService runtimeService, CaseAutomationRuleStore ruleStore,
      CaseProcessInstanceStore processInstanceStore, CaseEventStore caseEventStore) {
    this.runtimeService = runtimeService;
    this.ruleStore = ruleStore;
    this.processInstanceStore = processInstanceStore;
    this.caseEventStore = caseEventStore;
  }

  public Optional<ProcessInstance> dispatch(String caseId, CaseEventType eventType, Map<String, Object> variables) {
    Optional<String> messageName = ruleStore.findMessageFor(eventType);
    if (messageName.isEmpty()) {
      return Optional.empty();
    }

    ProcessInstance started = runtimeService.startProcessInstanceByMessage(messageName.get(), caseId, variables);
    processInstanceStore.associate(caseId, started.getId());
    caseEventStore.record(caseId, AUTOMATION_ACTOR_ID,
        "Case automation started process instance " + started.getId() + " via message '" + messageName.get() + "'");
    return Optional.of(started);
  }

}
