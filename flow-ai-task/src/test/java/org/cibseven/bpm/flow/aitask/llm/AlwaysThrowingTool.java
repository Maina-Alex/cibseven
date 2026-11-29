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

import org.cibseven.bpm.flow.tools.Tool;
import org.cibseven.bpm.flow.tools.ToolDescription;

/** A real {@link Tool} that always throws, for proving tool-invocation-error handling. */
class AlwaysThrowingTool implements Tool {

  static final ToolDescription DESCRIPTION = new ToolDescription(
      "test/alwaysFails",
      "A tool that always throws, for testing tool-invocation error handling.",
      "{\"type\":\"object\"}",
      "{\"type\":\"object\"}");

  @Override
  public ToolDescription getDescription() {
    return DESCRIPTION;
  }

  @Override
  public Object invoke(Map<String, Object> input) {
    throw new IllegalStateException("this tool always fails");
  }

}
