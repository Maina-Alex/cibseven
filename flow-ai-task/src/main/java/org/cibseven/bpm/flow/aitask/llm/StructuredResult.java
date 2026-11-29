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

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Shared validation turning a provider's already-parsed structured-output JSON node — an
 * OpenAI JSON-mode message body, or an Anthropic forced tool-use {@code input} object — into
 * an {@link LlmCompletion}, used identically by every {@link LlmClient} implementation so the
 * required-field contract is enforced in exactly one place.
 */
final class StructuredResult {

  private StructuredResult() {
  }

  static LlmCompletion fromJson(JsonNode structured, String rawForError) {
    if (!structured.hasNonNull("output") || !structured.hasNonNull("confidence")
        || !structured.hasNonNull("recommendedDisposition")) {
      throw new LlmResponseParsingException(
          "Structured LLM output is missing one of output/confidence/recommendedDisposition: " + rawForError);
    }
    return new LlmCompletion(
        structured.get("output").asText(),
        structured.get("confidence").asDouble(),
        structured.get("recommendedDisposition").asText());
  }

}
