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

import java.util.Optional;

/**
 * Maps a {@link CaseEventType} to the BPMN message name a matching case event should correlate
 * against to start a process instance — the engine-native stand-in for "a case rule is a
 * published workflow with a case_event start condition" (Flow deliberately builds no second
 * rules engine). One rule per event type in this slice; multiple rules per type is a later
 * extension, not needed to prove the mechanism.
 */
public interface CaseAutomationRuleStore {

  void registerRule(CaseEventType eventType, String messageName);

  Optional<String> findMessageFor(CaseEventType eventType);

}
