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
package org.cibseven.bpm.spring.boot.starter.flowrepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManagerFactory;

import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.engine.RuntimeService;
import org.cibseven.bpm.engine.repository.Deployment;
import org.cibseven.bpm.engine.repository.ProcessDefinition;
import org.cibseven.bpm.engine.runtime.ProcessInstance;
import org.cibseven.bpm.flow.repository.WorkflowDeploymentService;
import org.cibseven.bpm.flow.repository.WorkflowVersion;
import org.cibseven.bpm.flow.repository.WorkflowVersionStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * Proves {@code flow-repository} genuinely works end to end through the Spring-wired beans this
 * starter produces - a real {@code JpaWorkflowVersionStore} backed by the application's own
 * {@code DataSource} and a Liquibase-migrated schema, not the plain-Java
 * {@code InMemoryWorkflowVersionStore} flow-repository's own tests already cover. Mirrors
 * {@code WorkflowDeploymentServiceTest}'s scenarios one layer up, through beans this
 * auto-configuration assembled, same as {@code FlowCaseworkEnabledIT} did for flow-casework.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(
    classes = { org.cibseven.bpm.spring.boot.starter.flowrepository.test.TestFlowRepositoryApplication.class },
    webEnvironment = WebEnvironment.NONE,
    properties = {
        "camunda.bpm.process-engine-name=repositoryEnabledEngine",
        "camunda.bpm.database.schema-update=true",
        "cibseven.bpm.flow.repository.enabled=true"
    })
class FlowRepositoryEnabledIT {

  private static final String PROCESS_XML = """
      <?xml version="1.0" encoding="UTF-8"?>
      <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                   xmlns:camunda="http://camunda.org/schema/1.0/bpmn"
                   id="definitions"
                   targetNamespace="http://cibseven.org/flow/starter/repository/test">
        <process id="starterRepositoryProcess" isExecutable="true" camunda:historyTimeToLive="180">
          <startEvent id="start" />
          <sequenceFlow id="flow1" sourceRef="start" targetRef="end" />
          <endEvent id="end" />
        </process>
      </definitions>
      """;

  @Autowired
  private RuntimeService runtimeService;
  @Autowired
  private RepositoryService repositoryService;
  @Autowired
  @Qualifier("workflowRepositoryEntityManagerFactory")
  private EntityManagerFactory entityManagerFactory;
  @Autowired
  private WorkflowVersionStore workflowVersionStore;
  @Autowired
  private WorkflowDeploymentService workflowDeploymentService;

  private Deployment deployment;
  private Deployment secondDeployment;

  @AfterEach
  void cleanUp() {
    if (deployment != null) {
      repositoryService.deleteDeployment(deployment.getId(), true);
    }
    if (secondDeployment != null) {
      repositoryService.deleteDeployment(secondDeployment.getId(), true);
    }
  }

  @Test
  void entityManagerFactoryIsGenuinelyBackedByFlowRepositoryPersistenceUnit() {
    // Confirms this is actually this module's own factory (hbm2ddl.auto=validate), not Spring
    // Boot's separate @Primary-marked default one (which defaults to create-drop on an embedded
    // database) - the exact mix-up the casework round caught the hard way, checked again here.
    assertThat(entityManagerFactory.getProperties().get("hibernate.hbm2ddl.auto")).isEqualTo("validate");
    // The schema having to exist already for "validate" to pass at all is itself proof
    // WorkflowRepositorySchemaMigrationRunner's migration genuinely ran before this factory was built.
    assertThat(entityManagerFactory.isOpen()).isTrue();
  }

  @Test
  void deploysTheCurrentlyPublishedVersionThroughTheSpringWiredBeans() {
    workflowVersionStore.save(
        new WorkflowVersion("starterRepositoryProcess", 1, "starterRepositoryProcess.bpmn", PROCESS_XML, true));

    deployment = workflowDeploymentService.deployPublished("starterRepositoryProcess");

    ProcessInstance instance = runtimeService.startProcessInstanceByKey("starterRepositoryProcess");
    ProcessDefinition definition = repositoryService.createProcessDefinitionQuery()
        .processDefinitionId(instance.getProcessDefinitionId()).singleResult();
    assertThat(definition.getVersion()).isEqualTo(1);
    assertThat(deployment.getName()).isEqualTo("starterRepositoryProcess");
  }

  @Test
  void republishingMovesDeploymentToTheNewVersionAndPersistsAcrossLookups() {
    workflowVersionStore.save(
        new WorkflowVersion("starterRepositoryProcess", 1, "starterRepositoryProcess.bpmn", PROCESS_XML, true));
    deployment = workflowDeploymentService.deployPublished("starterRepositoryProcess");

    workflowVersionStore.save(
        new WorkflowVersion("starterRepositoryProcess", 2, "starterRepositoryProcess.bpmn", PROCESS_XML, true));
    secondDeployment = workflowDeploymentService.deployPublished("starterRepositoryProcess");

    ProcessInstance instance = runtimeService.startProcessInstanceByKey("starterRepositoryProcess");
    ProcessDefinition definition = repositoryService.createProcessDefinitionQuery()
        .processDefinitionId(instance.getProcessDefinitionId()).singleResult();
    assertThat(definition.getVersion()).isEqualTo(2);

    assertThat(workflowVersionStore.findPublished("starterRepositoryProcess"))
        .hasValueSatisfying(v -> assertThat(v.versionNumber()).isEqualTo(2));
    assertThat(workflowVersionStore.findByKeyAndVersion("starterRepositoryProcess", 1))
        .hasValueSatisfying(v -> assertThat(v.published()).isFalse());
  }

  @Test
  void refusesToDeployAWorkflowKeyWithNoPublishedVersion() {
    assertThatThrownBy(() -> workflowDeploymentService.deployPublished("starterNeverPublished"))
        .isInstanceOf(WorkflowDeploymentService.NoPublishedVersionException.class)
        .hasMessageContaining("starterNeverPublished");
  }

}
