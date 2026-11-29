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

import java.util.Map;

/**
 * One provider-agnostic tool call the model asked for: {@code id} is the provider's own
 * call identifier (needed to correlate the eventual {@link ToolCallResult} back to it in that
 * provider's wire format), {@code toolPath} is the real {@code flow-tools} {@code ToolRegistry}
 * path (already mapped back from whatever sanitized name the provider's API required), and
 * {@code arguments} is the model-supplied input, already parsed into a plain map.
 */
public record ToolCall(String id, String toolPath, Map<String, Object> arguments) {

  public ToolCall {
    arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
  }

}
