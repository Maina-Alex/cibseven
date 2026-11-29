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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.cibseven.bpm.engine.repository.Deployment;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.engine.task.Task;
import org.cibseven.bpm.engine.test.util.PluggableProcessEngineTest;
import org.cibseven.bpm.flow.audit.AuditTimelineEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Proves external signals onto BPMN's own native message correlation to an <em>existing</em>
 * execution — {@link CaseAutomationDispatcher}'s sibling, not a second mechanism — and that it
 * genuinely cannot start a new process instance by accident the way a plain business-key
 * correlation could.
 */
class CaseExternalSignalServiceTest extends PluggableProcessEngineTest {

  private static final String REVIEW_PROCESS_XML = """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   id="definitions"
                   targetNamespace="http://cibseven.org/flow/casework/test">
        <process id="caseworkProcess" isExecutable="true">
          <startEvent id="start" />
          <sequenceFlow id="flow1" sourceRef="start" targetRef="review" />
          <userTask id="review" name="Review" />
          <sequenceFlow id="flow2" sourceRef="review" targetRef="end" />
          <endEvent id="end" />
        </process>
      </definitions>
      """;

  private static final String SIGNAL_WAIT_PROCESS_XML = """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   id="definitions"
                   targetNamespace="http://cibseven.org/flow/casework/test">
        <message id="startMsg" name="caseSignalWaitStart" />
        <message id="signalMsg" name="externalConfirmationReceived" />
        <process id="caseSignalWaitProcess" isExecutable="true">
          <startEvent id="start">
            <messageEventDefinition messageRef="startMsg" />
          </startEvent>
          <sequenceFlow id="flow1" sourceRef="start" targetRef="waitForSignal" />
          <intermediateCatchEvent id="waitForSignal">
            <messageEventDefinition messageRef="signalMsg" />
          </intermediateCatchEvent>
          <sequenceFlow id="flow2" sourceRef="waitForSignal" targetRef="end" />
          <endEvent id="end" />
        </process>
      </definitions>
      """;

  private final CaseEventStore caseEventStore = new InMemoryCaseEventStore();
  private final TaskExtensionStore taskExtensionStore = new InMemoryTaskExtensionStore();
  private final CaseAutomationRuleStore ruleStore = new InMemoryCaseAutomationRuleStore();
  private final CaseProcessInstanceStore processInstanceStore = new InMemoryCaseProcessInstanceStore();

  private CaseService caseService;
  private CaseTaskLinkService linkServiceWithAutomation;
  private CaseExternalSignalService externalSignalService;
  private Deployment deployment;

  @BeforeEach
  void wire() {
    caseService = new CaseService(new InMemoryCaseStore(), caseEventStore, identityService);
    CaseAutomationDispatcher dispatcher =
        new CaseAutomationDispatcher(runtimeService, ruleStore, processInstanceStore, caseEventStore);
    linkServiceWithAutomation =
        new CaseTaskLinkService(taskService, identityService, taskExtensionStore, caseEventStore, dispatcher);
    externalSignalService =
        new CaseExternalSignalService(runtimeService, taskExtensionStore, processInstanceStore, caseEventStore);

    deployment = repositoryService.createDeployment()
        .addString("caseworkProcess.bpmn", REVIEW_PROCESS_XML)
        .addString("caseSignalWaitProcess.bpmn", SIGNAL_WAIT_PROCESS_XML)
        .deploy();
  }

  @AfterEach
  void cleanUp() {
    identityService.clearAuthentication();
    if (deployment != null) {
      repositoryService.deleteDeployment(deployment.getId(), true);
    }
  }

  private String startCaseWaitingOnSignal() {
    ruleStore.registerRule(CaseEventType.TASK_COMPLETED, "caseSignalWaitStart");

    Case investigation = caseService.create("Investigate thing");
    ProcessInstance reviewInstance = runtimeService.startProcessInstanceByKey("caseworkProcess");
    Task reviewTask = taskService.createTaskQuery().processInstanceId(reviewInstance.getId()).singleResult();
    linkServiceWithAutomation.linkTask(investigation.id(), reviewTask.getId());
    linkServiceWithAutomation.completeWithDisposition(reviewTask.getId(), "escalate");

    return investigation.id();
  }

  @Test
  void anExternalSignalDeliversToTheCasesWaitingInstanceAndLetsItContinue() {
    String caseId = startCaseWaitingOnSignal();
    ProcessInstance waitingInstance = runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("caseSignalWaitProcess")
        .processInstanceBusinessKey(caseId)
        .singleResult();
    assertThat(waitingInstance).isNotNull();
    // Genuinely waiting at the intermediate catch event, not already finished.
    assertThat(runtimeService.createProcessInstanceQuery()
        .processInstanceId(waitingInstance.getId()).count()).isEqualTo(1);

    externalSignalService.sendSignal(caseId, "externalConfirmationReceived",
        Map.of("confirmedBy", "ops-team"));

    // The signal let the instance continue past the catch event to its end event.
    assertThat(runtimeService.createProcessInstanceQuery()
        .processInstanceId(waitingInstance.getId()).count()).isZero();

    List<AuditTimelineEntry> caseEvents = caseEventStore.findByCaseId(caseId);
    assertThat(caseEvents).anySatisfy(e -> {
      assertThat(e.description()).contains("External signal");
      assertThat(e.description()).contains("externalConfirmationReceived");
      assertThat(e.description()).contains(waitingInstance.getId());
    });
  }

  @Test
  void aSignalForACaseWithNoProcessInstanceAtAllFailsLoudlyRatherThanSilentlyDoingNothing() {
    Case bareCase = caseService.create("Nothing attached yet");

    assertThatThrownBy(() -> externalSignalService.sendSignal(bareCase.id(), "externalConfirmationReceived",
        Map.of()))
        .isInstanceOf(NoWaitingProcessInstanceException.class)
        .hasMessageContaining(bareCase.id())
        .hasMessageContaining("externalConfirmationReceived");
  }

  @Test
  void aSignalForACaseWhoseInstanceIsNotCurrentlyWaitingOnThatMessageFailsLoudly() {
    String caseId = startCaseWaitingOnSignal();

    // The instance is waiting on "externalConfirmationReceived", not this unrelated message name.
    assertThatThrownBy(() -> externalSignalService.sendSignal(caseId, "someOtherMessageNobodyIsWaitingOn",
        Map.of()))
        .isInstanceOf(NoWaitingProcessInstanceException.class)
        .hasMessageContaining(caseId)
        .hasMessageContaining("someOtherMessageNobodyIsWaitingOn");

    // And the real instance was left completely untouched by the failed attempt.
    assertThat(runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("caseSignalWaitProcess")
        .processInstanceBusinessKey(caseId)
        .count()).isEqualTo(1);
  }

  @Test
  void anExternalSignalNeverStartsANewProcessInstanceEvenIfTheMessageNameCoincidesWithAStartEvent() {
    // A case with NO running instance at all. If sendSignal used plain business-key correlation
    // (RuntimeService#correlateMessage(name, businessKey, vars)) instead of scoping to specific
    // existing instance ids, this could silently start a brand-new "caseSignalWaitProcess"
    // instance here, since "caseSignalWaitStart" is a real start-message on a deployed process.
    // It must not: there is nothing to correlate to, so it must fail loudly instead.
    Case orphanCase = caseService.create("No process instance ever started for this one");

    assertThatThrownBy(() -> externalSignalService.sendSignal(orphanCase.id(), "caseSignalWaitStart", Map.of()))
        .isInstanceOf(NoWaitingProcessInstanceException.class);

    assertThat(runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("caseSignalWaitProcess").count()).isZero();
  }

  @Test
  void aSignalNeverStartsANewInstanceEvenWhenACaseHasARealWaitingInstanceAndTheMessageNameIsAStartEventElsewhere() {
    // Regression test for a real bug an independent review caught live: this case's instance is
    // genuinely running and waiting on "externalConfirmationReceived" — but the signal below uses
    // "caseSignalWaitStart", which is NOT what this instance is waiting on; it is only a *start*
    // message for (coincidentally) the very same process definition. A naive
    // createMessageCorrelation(name).processInstanceId(id).correlate() silently started a second,
    // unrelated "caseSignalWaitProcess" instance here (proven: instance count went 1 -> 2) because
    // processInstanceId() does not disable the start-event fallback on this fork's RuntimeService.
    // The fix must refuse instead, and must never touch process-definition/start-event resolution.
    String caseId = startCaseWaitingOnSignal();

    long instanceCountBefore = runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("caseSignalWaitProcess").count();
    assertThat(instanceCountBefore).isEqualTo(1);

    assertThatThrownBy(() -> externalSignalService.sendSignal(caseId, "caseSignalWaitStart", Map.of()))
        .isInstanceOf(NoWaitingProcessInstanceException.class)
        .hasMessageContaining(caseId)
        .hasMessageContaining("caseSignalWaitStart");

    // No spurious second instance was started, and the real one is still exactly where it was.
    assertThat(runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("caseSignalWaitProcess").count()).isEqualTo(instanceCountBefore);
    assertThat(runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("caseSignalWaitProcess")
        .processInstanceBusinessKey(caseId)
        .count()).isEqualTo(1);
  }

}
