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
 * Thrown by {@link LlmBackedAiTaskExecutor} when the model is still requesting more tool calls
 * after exhausting the bounded number of tool-calling turns, without ever producing a final
 * structured answer — fails loudly rather than returning a fabricated or partial
 * {@link org.cibseven.bpm.flow.aitask.AiTaskResult}. Same "bounded retry, then fail loudly"
 * shape as {@code flow-job-executor}'s {@code TemporalUnreachableAfterRetriesException}, applied
 * here to a model stuck calling tools instead of a server staying unreachable.
 */
public class ToolCallTurnLimitExceededException extends RuntimeException {

  public ToolCallTurnLimitExceededException(int maxToolCallTurns) {
    super("AI Task's LLM was still requesting tool calls after " + maxToolCallTurns
        + " turn(s), the configured maximum, without ever producing a final structured answer. "
        + "Either the tool-calling loop isn't converging, or the configured limit is too low "
        + "for this task's SOP prompt.");
  }

}
