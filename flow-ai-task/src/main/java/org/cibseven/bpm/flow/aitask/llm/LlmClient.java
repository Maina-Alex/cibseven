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
 * Talks to exactly one LLM provider's API for one turn and returns either a final structured
 * completion or the tool calls the model wants made first — see {@link LlmTurn}. Sits below
 * {@link org.cibseven.bpm.flow.aitask.llm.LlmBackedAiTaskExecutor}, which owns the SOP-prompt
 * orchestration, the tool-calling loop, and the confidence-threshold gate; an {@code LlmClient}
 * implementation owns nothing but one provider's request/response wire format for a single
 * turn. {@link LlmClientFactory} resolves which implementation to use per task, from that
 * task's own {@code AiTaskConfig}.
 *
 * <p>{@link #close()} defaults to a no-op: the OpenAI-compatible/Anthropic clients hold no
 * resource of their own (they share one {@code java.net.http.HttpClient} across every task from
 * the same {@link LlmClientFactory}), but {@link BedrockLlmClient} overrides it to release its
 * own {@code BedrockRuntimeClient}'s connection pool, since that object — unlike a plain HTTP
 * client — is bound to one task's credentials/region and genuinely built fresh per task.
 * {@link LlmBackedAiTaskExecutor} always calls it once a task's execution is done, whether or
 * not a given implementation actually needs it.
 */
public interface LlmClient {

  LlmTurn complete(LlmRequest request);

  default void close() {
  }

}
