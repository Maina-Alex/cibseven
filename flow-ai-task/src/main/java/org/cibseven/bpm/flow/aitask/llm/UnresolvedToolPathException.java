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
package org.cibseven.bpm.flow.aitask.llm;

/**
 * Thrown when an AI Task's own {@code toolPaths} names a path that isn't registered in the
 * {@code flow-tools} {@code ToolRegistry} at execution time — fails loudly at the start of
 * {@link LlmBackedAiTaskExecutor#execute} rather than silently offering the model a smaller
 * tool palette than the task was actually configured with.
 */
public class UnresolvedToolPathException extends RuntimeException {

  public UnresolvedToolPathException(String toolPath) {
    super("AI Task is configured to use tool path '" + toolPath
        + "', but nothing is registered at that path in the ToolRegistry.");
  }

}
