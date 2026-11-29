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

import org.cibseven.bpm.engine.RepositoryService;
import org.cibseven.bpm.model.bpmn.BpmnModelInstance;
import org.cibseven.bpm.model.bpmn.instance.BaseElement;

/**
 * Reads a {@link TaskPairFingerprint} off one specific deployed version's static BPMN model,
 * rather than off a live execution the way {@link AiTaskConfigReader} normally does. This is
 * what lets graduation analytics compare a past, already-completed version's AI Task
 * configuration against the current one, with no running instance required.
 */
public final class TaskPairFingerprintReader {

  private TaskPairFingerprintReader() {
  }

  public static TaskPairFingerprint readFrom(RepositoryService repositoryService, String processDefinitionId, String aiActivityId) {
    BpmnModelInstance modelInstance = repositoryService.getBpmnModelInstance(processDefinitionId);
    BaseElement element = modelInstance.getModelElementById(aiActivityId);
    AiTaskConfig config = AiTaskConfigReader.readFrom(element);
    return TaskPairFingerprint.of(config);
  }

}
