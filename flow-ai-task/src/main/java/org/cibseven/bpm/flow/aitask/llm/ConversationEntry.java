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
 * One completed round trip in a multi-turn tool-calling conversation: the tool calls the model
 * asked for in some prior turn, and the real results {@link LlmBackedAiTaskExecutor} fed back.
 * {@link LlmRequest#priorTurns()} carries these so each {@link LlmClient} implementation can
 * replay the conversation history in its own provider-specific wire format.
 */
public record ConversationEntry(List<ToolCall> toolCalls, List<ToolCallResult> toolResults) {

  public ConversationEntry {
    toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    toolResults = toolResults == null ? List.of() : List.copyOf(toolResults);
  }

}
