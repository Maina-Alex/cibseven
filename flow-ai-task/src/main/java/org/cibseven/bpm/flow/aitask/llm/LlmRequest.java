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

import org.cibseven.bpm.flow.tools.ToolDescription;

/**
 * One provider-agnostic completion request: a model identifier, the SOP-prompt-derived system
 * instructions, and the user-facing message carrying the task's actual input, plus (once a
 * tool-calling conversation is under way) which real {@code flow-tools} tools the model may
 * call and the prior tool-call/tool-result round trips it's already seen. {@link LlmClient}
 * implementations translate this into whichever wire format their specific provider expects.
 *
 * <p>{@link #availableTools()} and {@link #priorTurns()} are empty for a plain single-shot
 * request (the 3-arg constructor) — {@link LlmBackedAiTaskExecutor} only populates them once
 * the AI Task is actually configured with a non-empty {@code toolPaths}.
 */
public record LlmRequest(
    String model,
    String systemPrompt,
    String userMessage,
    List<ToolDescription> availableTools,
    List<ConversationEntry> priorTurns) {

  public LlmRequest(String model, String systemPrompt, String userMessage) {
    this(model, systemPrompt, userMessage, List.of(), List.of());
  }

  public LlmRequest {
    availableTools = availableTools == null ? List.of() : List.copyOf(availableTools);
    priorTurns = priorTurns == null ? List.of() : List.copyOf(priorTurns);
  }

}
