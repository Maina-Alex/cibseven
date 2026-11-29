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
 * A provider-agnostic structured completion: the model's textual output, a confidence rating
 * it was explicitly instructed to produce, and the disposition it recommends. Raw LLM
 * completions carry no numeric confidence on their own, so every {@link LlmClient} is
 * responsible for using its provider's own structured/JSON-output mechanism (OpenAI's JSON
 * mode, Anthropic's forced tool-use) to make the model emit exactly this shape, rather than
 * free text this type then has to guess at parsing.
 */
public record LlmCompletion(String output, double confidence, String recommendedDisposition) {
}
