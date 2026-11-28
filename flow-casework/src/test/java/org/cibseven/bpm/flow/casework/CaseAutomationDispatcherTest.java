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

import java.util.List;

import org.cibseven.bpm.engine.repository.Deployment;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.engine.task.Task;
import org.cibseven.bpm.engine.test.util.PluggableProcessEngineTest;
import org.cibseven.bpm.flow.audit.AuditTimelineEntry;
import org.cibseven.bpm.flow.audit.AuditTimelineQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Proves case automation onto BPMN's own native message start-event correlation — "a case rule
 * is a published workflow with a case_event start condition" — rather than inventing a second
 * rules engine or a second correlation mechanism.
 */
class CaseAutomationDispatcherTest extends PluggableProcessEngineTest {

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

  private static final String ESCALATION_PROCESS_XML = """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   id="definitions"
                   targetNamespace="http://cibseven.org/flow/casework/test">
        <message id="escalationMessage" name="caseEscalationRequested" />
        <process id="caseEscalationProcess" isExecutable="true">
          <startEvent id="start">
            <messageEventDefinition messageRef="escalationMessage" />
          </startEvent>
          <sequenceFlow id="flow1" sourceRef="start" targetRef="escalationReview" />
          <userTask id="escalationReview" name="Review escalation" />
          <sequenceFlow id="flow2" sourceRef="escalationReview" targetRef="end" />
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
  private CaseTimelineQueryService timelineService;
  private Deployment deployment;

  @BeforeEach
  void wire() {
    caseService = new CaseService(new InMemoryCaseStore(), caseEventStore, identityService);
    CaseAutomationDispatcher dispatcher =
        new CaseAutomationDispatcher(runtimeService, ruleStore, processInstanceStore, caseEventStore);
    linkServiceWithAutomation =
        new CaseTaskLinkService(taskService, identityService, taskExtensionStore, caseEventStore, dispatcher);
    timelineService = new CaseTimelineQueryService(
        new AuditTimelineQueryService(historyService, taskService), caseEventStore, taskExtensionStore,
        processInstanceStore);

    deployment = repositoryService.createDeployment()
        .addString("caseworkProcess.bpmn", REVIEW_PROCESS_XML)
        .addString("caseEscalationProcess.bpmn", ESCALATION_PROCESS_XML)
        .deploy();
  }

  @AfterEach
  void cleanUp() {
    identityService.clearAuthentication();
    if (deployment != null) {
      repositoryService.deleteDeployment(deployment.getId(), true);
    }
  }

  @Test
  void completingATaskWithAMatchingRuleStartsTheConfiguredProcessCorrelatedToTheCase() {
    ruleStore.registerRule(CaseEventType.TASK_COMPLETED, "caseEscalationRequested");

    Case investigation = caseService.create("Investigate thing");
    ProcessInstance reviewInstance = runtimeService.startProcessInstanceByKey("caseworkProcess");
    Task reviewTask = taskService.createTaskQuery().processInstanceId(reviewInstance.getId()).singleResult();
    linkServiceWithAutomation.linkTask(investigation.id(), reviewTask.getId());

    linkServiceWithAutomation.completeWithDisposition(reviewTask.getId(), "escalate");

    ProcessInstance escalationInstance = runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("caseEscalationProcess")
        .processInstanceBusinessKey(investigation.id())
        .singleResult();
    assertThat(escalationInstance).isNotNull();
    assertThat(runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("caseEscalationProcess").count()).isEqualTo(1);

    assertThat(processInstanceStore.findProcessInstanceIdsByCaseId(investigation.id()))
        .containsExactly(escalationInstance.getId());

    List<AuditTimelineEntry> timeline = timelineService.getTimeline(investigation.id());
    assertThat(timeline).anySatisfy(e -> {
      assertThat(e.type()).isEqualTo(AuditTimelineEntry.Type.CASE_EVENT);
      assertThat(e.description()).contains("Case automation started process instance");
      assertThat(e.description()).contains("caseEscalationRequested");
    });
    // The lightweight association genuinely reaches into the automation-started instance's own
    // native history, not just the CASE_EVENT announcing it started: the variable passed at
    // startProcessInstanceByMessage(...) shows up as a real flow-audit VARIABLE_UPDATE entry.
    assertThat(timeline).anySatisfy(e -> {
      assertThat(e.type()).isEqualTo(AuditTimelineEntry.Type.VARIABLE_UPDATE);
      assertThat(e.description()).contains("triggeredByTaskId");
    });
  }

  @Test
  void completingATaskWithNoMatchingRuleStartsNothing() {
    // Deliberately register a rule for a different event type, so an always-fires dispatcher
    // would be indistinguishable from a correctly-gated one unless this negative control exists.
    ruleStore.registerRule(CaseEventType.CASE_CLOSED, "caseEscalationRequested");

    Case investigation = caseService.create("Investigate thing");
    ProcessInstance reviewInstance = runtimeService.startProcessInstanceByKey("caseworkProcess");
    Task reviewTask = taskService.createTaskQuery().processInstanceId(reviewInstance.getId()).singleResult();
    linkServiceWithAutomation.linkTask(investigation.id(), reviewTask.getId());

    linkServiceWithAutomation.completeWithDisposition(reviewTask.getId(), "approve");

    assertThat(runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("caseEscalationProcess").count()).isZero();
    assertThat(processInstanceStore.findProcessInstanceIdsByCaseId(investigation.id())).isEmpty();
  }

  @Test
  void twoDifferentCasesGetTwoDistinctCorrectlyCorrelatedEscalationInstances() {
    ruleStore.registerRule(CaseEventType.TASK_COMPLETED, "caseEscalationRequested");

    Case caseA = caseService.create("Case A");
    ProcessInstance instanceA = runtimeService.startProcessInstanceByKey("caseworkProcess");
    Task taskA = taskService.createTaskQuery().processInstanceId(instanceA.getId()).singleResult();
    linkServiceWithAutomation.linkTask(caseA.id(), taskA.getId());

    Case caseB = caseService.create("Case B");
    ProcessInstance instanceB = runtimeService.startProcessInstanceByKey("caseworkProcess");
    Task taskB = taskService.createTaskQuery().processInstanceId(instanceB.getId()).singleResult();
    linkServiceWithAutomation.linkTask(caseB.id(), taskB.getId());

    linkServiceWithAutomation.completeWithDisposition(taskA.getId(), "escalate");
    linkServiceWithAutomation.completeWithDisposition(taskB.getId(), "escalate");

    assertThat(runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("caseEscalationProcess").count()).isEqualTo(2);

    ProcessInstance escalationA = runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("caseEscalationProcess").processInstanceBusinessKey(caseA.id()).singleResult();
    ProcessInstance escalationB = runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("caseEscalationProcess").processInstanceBusinessKey(caseB.id()).singleResult();
    assertThat(escalationA.getId()).isNotEqualTo(escalationB.getId());

    assertThat(processInstanceStore.findProcessInstanceIdsByCaseId(caseA.id()))
        .containsExactly(escalationA.getId());
    assertThat(processInstanceStore.findProcessInstanceIdsByCaseId(caseB.id()))
        .containsExactly(escalationB.getId());
  }

}
