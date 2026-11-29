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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.cibseven.bpm.flow.tools.ToolDescription;

/**
 * Both OpenAI's and Anthropic's tool-calling APIs restrict a tool/function name to
 * {@code [a-zA-Z0-9_-]}, but {@code flow-tools} paths look like {@code "resources/crm-postgres/
 * operations/findUsersByStatus"} — not a valid name on either provider. This maps each offered
 * tool's real path to a sanitized name for the outbound request, and back again when the model's
 * response names a tool, scoped to one request's {@link LlmRequest#availableTools()} (built
 * fresh per call, never cached — a different request can offer a different tool set).
 *
 * <p>Fails loudly, rather than silently picking one, if two distinct paths in the same request
 * would sanitize to the same name.
 */
final class ToolNameMapping {

  private final Map<String, String> pathByName = new LinkedHashMap<>();

  private ToolNameMapping() {
  }

  static ToolNameMapping of(List<ToolDescription> tools) {
    ToolNameMapping mapping = new ToolNameMapping();
    for (ToolDescription tool : tools) {
      String name = sanitize(tool.path());
      String existing = mapping.pathByName.put(name, tool.path());
      if (existing != null && !existing.equals(tool.path())) {
        throw new LlmResponseParsingException(
            "Tool paths '" + existing + "' and '" + tool.path() + "' both sanitize to the same "
                + "provider tool name '" + name + "'; cannot offer both in the same request.");
      }
    }
    return mapping;
  }

  String nameFor(String toolPath) {
    return sanitize(toolPath);
  }

  String pathFor(String providerToolName) {
    String path = pathByName.get(providerToolName);
    if (path == null) {
      throw new LlmResponseParsingException(
          "Provider response named a tool ('" + providerToolName + "') that wasn't among the "
              + "tools offered in this request.");
    }
    return path;
  }

  private static String sanitize(String toolPath) {
    return toolPath.replaceAll("[^a-zA-Z0-9_-]", "_");
  }

}
