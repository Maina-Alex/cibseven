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

import java.util.List;

/**
 * Associates a BPMN process instance with the case that started it through
 * {@link CaseAutomationDispatcher}, independent of {@link TaskExtensionStore}'s task-level link:
 * an automation-started instance has no task yet for {@link CaseTaskLinkService#linkTask} to
 * attach to. {@link CaseTimelineQueryService} reads both stores so an automation-started
 * instance's own native history is visible on the case's merged timeline before any task on it
 * is ever linked.
 */
public interface CaseProcessInstanceStore {

  void associate(String caseId, String processInstanceId);

  List<String> findProcessInstanceIdsByCaseId(String caseId);

}
