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

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.cibseven.bpm.engine.history.HistoricTaskInstance;
import org.cibseven.bpm.engine.repository.Deployment;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.engine.task.Task;
import org.cibseven.bpm.engine.test.util.PluggableProcessEngineTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Proves the §10 risk 13 decision for real: pooling Human Task history across versions of a
 * process-definition key stays scoped by key by default, but a republish that changes the AI
 * Task's own fingerprint (SOP prompt/confidence threshold/tool palette) stops that version's
 * history from pooling with earlier ones, rather than silently inheriting it.
 */
class GraduationHistoryQueryServiceTest extends PluggableProcessEngineTest {

  private static final String PROCESS_KEY = "aiTaskGraduationProcess";

  private static String processXml(String sopPrompt, double confidenceThreshold) {
    return """
        <?xml version="1.0" encoding="UTF-8"?>
        <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                     xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                     id="definitions"
                     targetNamespace="http://cibseven.org/flow/aitask/test">
          <process id="%s" isExecutable="true">
            <startEvent id="start" />
            <sequenceFlow id="flow1" sourceRef="start" targetRef="aiTask" />
            <serviceTask id="aiTask" camunda:class="org.cibseven.bpm.flow.aitask.AiTaskBehavior">
              <extensionElements>
                <camunda:properties>
                  <camunda:property name="sopPrompt" value="%s" />
                  <camunda:property name="toolPaths" value="" />
                  <camunda:property name="confidenceThreshold" value="%s" />
                  <camunda:property name="handoverQueue" value="reviewQueue" />
                </camunda:properties>
              </extensionElements>
            </serviceTask>
            <sequenceFlow id="flow2" sourceRef="aiTask" targetRef="humanTask" />
            <userTask id="humanTask" name="Confirm AI recommendation" camunda:candidateGroups="reviewQueue" />
            <sequenceFlow id="flow3" sourceRef="humanTask" targetRef="end" />
            <endEvent id="end" />
          </process>
        </definitions>
        """.formatted(PROCESS_KEY, sopPrompt, confidenceThreshold);
  }

  // Every version deployed by a test must stay around (never cascade-deleted) until the test
  // itself ends: graduation history pooling is exactly about comparing ACROSS versions, and
  // deleting a deployment cascades to deleting its historic data too.
  private final List<Deployment> deployments = new ArrayList<>();
  private GraduationHistoryQueryService graduationHistoryQueryService;

  @BeforeEach
  void setUp() {
    AiTaskBehavior.setExecutor(new FakeAiTaskExecutor());
    graduationHistoryQueryService = new GraduationHistoryQueryService(historyService, repositoryService);
  }

  @AfterEach
  void cleanUp() {
    for (Deployment deployment : deployments) {
      repositoryService.deleteDeployment(deployment.getId(), true);
    }
    deployments.clear();
  }

  // Forces every run below the handover's confidence threshold so each instance always creates
  // (and this test always completes) a real "humanTask" HistoricTaskInstance row.
  private static final Map<String, Object> FORCED_LOW_CONFIDENCE = Map.of("forcedConfidence", 0.1);

  private String deployVersion(String sopPrompt, double confidenceThreshold) {
    Deployment deployment = repositoryService.createDeployment()
        .addString("aiTaskGraduationProcess.bpmn", processXml(sopPrompt, confidenceThreshold))
        .enableDuplicateFiltering(false)
        .deploy();
    deployments.add(deployment);
    return repositoryService.createProcessDefinitionQuery()
        .processDefinitionKey(PROCESS_KEY)
        .latestVersion()
        .singleResult()
        .getId();
  }

  private void runOneInstanceAndCompleteItsHumanTask() {
    ProcessInstance instance = runtimeService.startProcessInstanceByKey(PROCESS_KEY, FORCED_LOW_CONFIDENCE);
    Task humanTask = taskService.createTaskQuery().processInstanceId(instance.getId()).singleResult();
    taskService.complete(humanTask.getId());
  }

  @Test
  void aRepublishWithTheSameFingerprintStillPoolsEarlierVersionsHistory() {
    String v1Id = deployVersion("Decide whether to approve.", 0.8);
    runOneInstanceAndCompleteItsHumanTask();
    runOneInstanceAndCompleteItsHumanTask();

    // Same sopPrompt/confidenceThreshold/toolPaths as v1 -- fingerprint unchanged, even though
    // redeploying creates a genuinely new version (confirmed via its own distinct process
    // definition id below).
    String v2Id = deployVersion("Decide whether to approve.", 0.8);
    assertThat(v2Id).isNotEqualTo(v1Id);
    runOneInstanceAndCompleteItsHumanTask();

    List<HistoricTaskInstance> history = graduationHistoryQueryService
        .currentFingerprintScopedHistory(PROCESS_KEY, "humanTask", "aiTask");

    assertThat(history).hasSize(3);
    assertThat(history.stream().map(HistoricTaskInstance::getProcessDefinitionId).distinct())
        .containsExactlyInAnyOrder(v1Id, v2Id);
  }

  @Test
  void aRepublishThatChangesTheFingerprintExcludesEarlierVersionsHistory() {
    deployVersion("Decide whether to approve.", 0.8);
    runOneInstanceAndCompleteItsHumanTask();
    runOneInstanceAndCompleteItsHumanTask();

    deployVersion("Decide whether to approve.", 0.8);
    runOneInstanceAndCompleteItsHumanTask();

    // Different confidenceThreshold -- fingerprint changed. This version's own history must
    // stand alone; the 3 prior rows must not silently count toward it.
    String v3Id = deployVersion("Decide whether to approve.", 0.95);
    runOneInstanceAndCompleteItsHumanTask();

    List<HistoricTaskInstance> history = graduationHistoryQueryService
        .currentFingerprintScopedHistory(PROCESS_KEY, "humanTask", "aiTask");

    assertThat(history).hasSize(1);
    assertThat(history.get(0).getProcessDefinitionId()).isEqualTo(v3Id);
  }

  @Test
  void theExplicitReferenceVersionOverloadEvaluatesAnArbitraryVersionNotJustTheLatest() {
    String v1Id = deployVersion("Decide whether to approve.", 0.8);
    runOneInstanceAndCompleteItsHumanTask();

    String v2Id = deployVersion("Decide whether to approve.", 0.95);
    runOneInstanceAndCompleteItsHumanTask();

    // Evaluated against v1's own fingerprint directly, not whatever happens to be latest.
    List<HistoricTaskInstance> historyForV1 = graduationHistoryQueryService
        .currentFingerprintScopedHistory(PROCESS_KEY, "humanTask", "aiTask", v1Id);

    assertThat(historyForV1).hasSize(1);
    assertThat(historyForV1.get(0).getProcessDefinitionId()).isEqualTo(v1Id);
    assertThat(historyForV1.get(0).getProcessDefinitionId()).isNotEqualTo(v2Id);
  }

  @Test
  void twoUnrelatedProcessDefinitionsSharingATaskDefinitionKeyDoNotPoolTogether() {
    deployVersion("Decide whether to approve.", 0.8);
    runOneInstanceAndCompleteItsHumanTask();

    Deployment unrelatedDeployment = repositoryService.createDeployment()
        .addString("unrelatedProcess.bpmn", """
            <?xml version="1.0" encoding="UTF-8"?>
            <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                         xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                         id="definitionsUnrelated"
                         targetNamespace="http://cibseven.org/flow/aitask/test">
              <process id="unrelatedProcess" isExecutable="true">
                <startEvent id="start" />
                <sequenceFlow id="flow1" sourceRef="start" targetRef="humanTask" />
                <userTask id="humanTask" name="Unrelated" />
                <sequenceFlow id="flow2" sourceRef="humanTask" targetRef="end" />
                <endEvent id="end" />
              </process>
            </definitions>
            """)
        .enableDuplicateFiltering(false)
        .deploy();
    try {
      ProcessInstance unrelatedInstance = runtimeService.startProcessInstanceByKey("unrelatedProcess");
      Task unrelatedTask = taskService.createTaskQuery().processInstanceId(unrelatedInstance.getId()).singleResult();
      taskService.complete(unrelatedTask.getId());

      List<HistoricTaskInstance> history = graduationHistoryQueryService
          .currentFingerprintScopedHistory(PROCESS_KEY, "humanTask", "aiTask");

      assertThat(history).hasSize(1);
      assertThat(history.get(0).getProcessDefinitionKey()).isEqualTo(PROCESS_KEY);
    } finally {
      repositoryService.deleteDeployment(unrelatedDeployment.getId(), true);
    }
  }

}
