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

/**
 * The semantic shape of a case-level event, used by {@link CaseAutomationDispatcher} to decide
 * whether a registered rule should start a process instance in response. {@link CaseEventStore}
 * itself stays a plain free-text history and needs no type; only call sites that also want to
 * trigger automation classify their event as one of these.
 */
public enum CaseEventType {
  CASE_CREATED,
  CASE_CLOSED,
  CASE_REOPENED,
  TASK_LINKED,
  TASK_COMPLETED
}
