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
package org.cibseven.bpm.spring.boot.starter.flowcasework;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import jakarta.persistence.EntityManagerFactory;

import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.TaskService;
import org.cibseven.bpm.engine.repository.Deployment;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.engine.task.Task;
import org.cibseven.bpm.flow.audit.AuditTimelineEntry;
import org.cibseven.bpm.flow.casework.Case;
import org.cibseven.bpm.flow.casework.CaseAutomationRuleStore;
import org.cibseven.bpm.flow.casework.CaseEventType;
import org.cibseven.bpm.flow.casework.CaseProcessInstanceStore;
import org.cibseven.bpm.flow.casework.CaseService;
import org.cibseven.bpm.flow.casework.CaseTaskLinkService;
import org.cibseven.bpm.flow.casework.CaseTimelineQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * Proves {@code flow-casework} genuinely works end to end through the Spring-wired beans this
 * starter produces - real {@code JpaCaseStore}/{@code JpaTaskExtensionStore}/etc. backed by the
 * application's own {@code DataSource} and a Liquibase-migrated schema, not the plain-Java
 * {@code InMemory*} stores flow-casework's own tests already cover. Mirrors
 * {@code CaseAutomationDispatcherTest}'s scenario one layer up: case + task link + disposition
 * completion + case-automation-started process instance, all through beans this auto-
 * configuration assembled.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(
    classes = { org.cibseven.bpm.spring.boot.starter.flowcasework.test.TestFlowCaseworkApplication.class },
    webEnvironment = WebEnvironment.NONE,
    properties = {
        "camunda.bpm.process-engine-name=caseworkEnabledEngine",
        "camunda.bpm.database.schema-update=true",
        "cibseven.bpm.flow.casework.enabled=true"
    })
class FlowCaseworkEnabledIT {

  private static final String REVIEW_PROCESS_XML = """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                   id="definitions"
                   targetNamespace="http://cibseven.org/flow/starter/casework/test">
        <process id="starterCaseworkProcess" isExecutable="true" camunda:historyTimeToLive="180">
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
                   xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                   id="definitions"
                   targetNamespace="http://cibseven.org/flow/starter/casework/test">
        <message id="escalationMessage" name="starterCaseEscalationRequested" />
        <process id="starterCaseEscalationProcess" isExecutable="true" camunda:historyTimeToLive="180">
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

  @Autowired
  private RuntimeService runtimeService;
  @Autowired
  private TaskService taskService;
  @Autowired
  private RepositoryService repositoryService;
  @Autowired
  @Qualifier("caseworkEntityManagerFactory")
  private EntityManagerFactory entityManagerFactory;
  @Autowired
  private CaseService caseService;
  @Autowired
  private CaseTaskLinkService caseTaskLinkService;
  @Autowired
  private CaseTimelineQueryService caseTimelineQueryService;
  @Autowired
  private CaseAutomationRuleStore caseAutomationRuleStore;
  @Autowired
  private CaseProcessInstanceStore caseProcessInstanceStore;

  private Deployment deployment;

  @BeforeEach
  void deployProcesses() {
    deployment = repositoryService.createDeployment()
        .addString("starterCaseworkProcess.bpmn", REVIEW_PROCESS_XML)
        .addString("starterCaseEscalationProcess.bpmn", ESCALATION_PROCESS_XML)
        .deploy();
  }

  @AfterEach
  void cleanUp() {
    if (deployment != null) {
      repositoryService.deleteDeployment(deployment.getId(), true);
    }
  }

  @Test
  void entityManagerFactoryIsGenuinelyBackedByFlowCaseworkPersistenceUnit() {
    // Confirms this is actually this module's own factory (hbm2ddl.auto=validate), not Spring
    // Boot's separate @Primary-marked default one (which defaults to create-drop on an embedded
    // database) - the exact mix-up this test caught the first time this module was run for real.
    assertThat(entityManagerFactory.getProperties().get("hibernate.hbm2ddl.auto")).isEqualTo("validate");
    // The schema having to exist already for "validate" to pass at all is itself proof
    // CaseworkSchemaMigrationRunner's migration genuinely ran before this factory was built.
    assertThat(entityManagerFactory.isOpen()).isTrue();
  }

  @Test
  void caseAndTaskAndCaseAutomationWorkEndToEndThroughTheSpringWiredBeans() {
    caseAutomationRuleStore.registerRule(CaseEventType.TASK_COMPLETED, "starterCaseEscalationRequested");

    Case investigation = caseService.create("Investigate thing via Spring beans");
    ProcessInstance reviewInstance = runtimeService.startProcessInstanceByKey("starterCaseworkProcess");
    Task reviewTask = taskService.createTaskQuery().processInstanceId(reviewInstance.getId()).singleResult();

    caseTaskLinkService.linkTask(investigation.id(), reviewTask.getId());
    caseTaskLinkService.completeWithDisposition(reviewTask.getId(), "escalate");

    ProcessInstance escalationInstance = runtimeService.createProcessInstanceQuery()
        .processDefinitionKey("starterCaseEscalationProcess")
        .processInstanceBusinessKey(investigation.id())
        .singleResult();
    assertThat(escalationInstance).isNotNull();

    assertThat(caseProcessInstanceStore.findProcessInstanceIdsByCaseId(investigation.id()))
        .containsExactly(escalationInstance.getId());

    List<AuditTimelineEntry> timeline = caseTimelineQueryService.getTimeline(investigation.id());
    assertThat(timeline).anySatisfy(e -> {
      assertThat(e.type()).isEqualTo(AuditTimelineEntry.Type.CASE_EVENT);
      assertThat(e.description()).contains("Case automation started process instance");
    });
  }

}
