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
 * Thrown by {@link CaseExternalSignalService#sendSignal(String, String, java.util.Map)} when no
 * process instance associated with the case is currently waiting on the given message — either
 * the case has no process instance at all, or none of them are at a matching catch event right
 * now. Swallowing this would be indistinguishable from the signal having been delivered, which is
 * exactly the kind of silent gap this module has refused elsewhere (see
 * {@link UnlinkedTaskException}, and flow-job-executor's JobDispatchCollisionException).
 */
public class NoWaitingProcessInstanceException extends RuntimeException {

  private NoWaitingProcessInstanceException(String message) {
    super(message);
  }

  public static NoWaitingProcessInstanceException noProcessInstanceAtAll(String caseId, String messageName) {
    return new NoWaitingProcessInstanceException("Case '" + caseId
        + "' has no process instance; cannot deliver external signal '" + messageName + "'.");
  }

  public static NoWaitingProcessInstanceException noInstanceWaitingOnMessage(String caseId, String messageName) {
    return new NoWaitingProcessInstanceException("None of case '" + caseId
        + "'s process instances are currently waiting on message '" + messageName
        + "'; refusing to silently drop the signal.");
  }

}
