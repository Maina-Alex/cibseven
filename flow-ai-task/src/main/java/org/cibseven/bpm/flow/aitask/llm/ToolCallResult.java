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
 * What a real {@code flow-tools} {@code Tool#invoke(...)} call produced for one {@link ToolCall},
 * ready to feed back to the model as the next turn's input. {@code resultJson} is always a JSON
 * string, whether the tool returned normally (its result serialized) or threw ({@code isError}
 * true, {@code resultJson} a small JSON object describing the failure) — see
 * {@link LlmBackedAiTaskExecutor}'s javadoc for why a thrown tool exception is fed back to the
 * model rather than failing the whole task outright.
 */
public record ToolCallResult(String toolCallId, String toolPath, String resultJson, boolean isError) {
}
