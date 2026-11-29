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

import java.util.List;

/**
 * What {@link LlmClient#complete(LlmRequest)} returns for one turn: either the model wants to
 * call one or more tools before it can answer ({@link #toolCalls()} non-empty, {@link #finalResult()}
 * null), or it has produced the final structured answer ({@link #finalResult()} non-null,
 * {@link #toolCalls()} empty). Never both, never neither — the canonical constructor enforces
 * exactly one.
 */
public record LlmTurn(List<ToolCall> toolCalls, LlmCompletion finalResult) {

  public LlmTurn {
    toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    boolean hasToolCalls = !toolCalls.isEmpty();
    boolean hasFinalResult = finalResult != null;
    if (hasToolCalls == hasFinalResult) {
      throw new IllegalArgumentException(
          "LlmTurn must carry exactly one of a non-empty toolCalls list or a finalResult, not "
              + (hasToolCalls ? "both" : "neither"));
    }
  }

  public static LlmTurn requestingTools(List<ToolCall> toolCalls) {
    return new LlmTurn(toolCalls, null);
  }

  public static LlmTurn finalAnswer(LlmCompletion result) {
    return new LlmTurn(List.of(), result);
  }

  public boolean isFinal() {
    return finalResult != null;
  }

}
