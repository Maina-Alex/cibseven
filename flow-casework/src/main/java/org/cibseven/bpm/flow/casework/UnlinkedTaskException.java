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
 * Thrown by {@link CaseTaskLinkService#completeWithDisposition(String, String)} when the task
 * was never linked to a case. Silently creating a link at completion time was the previous
 * behavior; that let a task's disposition get recorded with no case able to see it and no
 * case-timeline entry anywhere, which is indistinguishable from the task simply never having
 * been reviewed. A loud failure here is preferred over that silent gap.
 */
public class UnlinkedTaskException extends RuntimeException {

  public UnlinkedTaskException(String taskId) {
    super("Task '" + taskId + "' has never been linked to a case via "
        + "CaseTaskLinkService.linkTask(...); refusing to complete it with a disposition, since "
        + "that would leave the disposition recorded with no case timeline entry to show it.");
  }

}
