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

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.cibseven.bpm.flow.tools.ToolDescription;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Chat Completions client for OpenAI itself and any OpenAI-compatible endpoint (Azure OpenAI,
 * a self-hosted gateway) — they all share this request/response shape, differing only in
 * {@code baseUrl}. When {@link LlmRequest#availableTools()} is empty, forces the response to be
 * valid JSON via {@code response_format: json_object} and parses a final answer directly — the
 * same single-shot behavior as before tool-calling existed. When tools are offered, this client
 * declares them via OpenAI's native {@code tools}/{@code tool_calls} mechanism instead, and
 * deliberately omits {@code response_format: json_object} in that case: the two aren't
 * guaranteed compatible across every OpenAI-compatible backend, so when a tool call is possible
 * this client relies on the system prompt's own instructions for the eventual final answer's
 * shape (still parsed and validated the same way by {@link StructuredResult}). Unlike
 * {@link AnthropicLlmClient}/{@code BedrockLlmClient}'s {@code emit_result} tool schema,
 * {@code json_object} mode has no field-level schema to attach an {@code enum} constraint to —
 * {@code recommendedDisposition}'s "approve"/"reject" vocabulary is enforced here only via the
 * system prompt's own instructions (see {@code LlmBackedAiTaskExecutor.FORMAT_INSTRUCTIONS}) and
 * {@link org.cibseven.bpm.flow.aitask.AiTaskBehavior}'s own validation backstop, not an
 * API-enforced schema the way the other two providers get.
 */
public class OpenAiCompatibleLlmClient implements LlmClient {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final String baseUrl;
  private final String apiKey;
  private final HttpClient httpClient;

  public OpenAiCompatibleLlmClient(String baseUrl, String apiKey, HttpClient httpClient) {
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    this.apiKey = apiKey;
    this.httpClient = httpClient;
  }

  @Override
  public LlmTurn complete(LlmRequest request) {
    ToolNameMapping toolNames = ToolNameMapping.of(request.availableTools());

    ObjectNode body = MAPPER.createObjectNode();
    body.put("model", request.model());
    ArrayNode messages = body.putArray("messages");
    messages.addObject().put("role", "system").put("content", request.systemPrompt());
    messages.addObject().put("role", "user").put("content", request.userMessage());
    appendPriorTurns(messages, request.priorTurns(), toolNames);

    if (request.availableTools().isEmpty()) {
      body.putObject("response_format").put("type", "json_object");
    } else {
      ArrayNode tools = body.putArray("tools");
      for (ToolDescription tool : request.availableTools()) {
        ObjectNode toolNode = tools.addObject();
        toolNode.put("type", "function");
        ObjectNode function = toolNode.putObject("function");
        function.put("name", toolNames.nameFor(tool.path()));
        function.put("description", tool.description());
        function.set("parameters", parseJson(tool.inputSchema(), "tool input schema for " + tool.path()));
      }
    }

    String responseBody = send(body);

    JsonNode root = parseJson(responseBody, "OpenAI-compatible response body");
    JsonNode choices = root.path("choices");
    if (!choices.isArray() || choices.isEmpty()) {
      throw new LlmResponseParsingException("OpenAI-compatible response has no choices: " + responseBody);
    }
    JsonNode message = choices.get(0).path("message");

    JsonNode toolCallsNode = message.path("tool_calls");
    if (toolCallsNode.isArray() && !toolCallsNode.isEmpty()) {
      return LlmTurn.requestingTools(readToolCalls(toolCallsNode, toolNames));
    }

    String content = message.path("content").asText(null);
    if (content == null) {
      throw new LlmResponseParsingException("OpenAI-compatible response's choices[0].message.content is missing: " + responseBody);
    }

    JsonNode structured = parseJson(content, "OpenAI-compatible message content");
    return LlmTurn.finalAnswer(StructuredResult.fromJson(structured, content));
  }

  private void appendPriorTurns(ArrayNode messages, List<ConversationEntry> priorTurns, ToolNameMapping toolNames) {
    for (ConversationEntry entry : priorTurns) {
      ObjectNode assistantMessage = messages.addObject();
      assistantMessage.put("role", "assistant");
      assistantMessage.putNull("content");
      ArrayNode toolCallsArray = assistantMessage.putArray("tool_calls");
      for (ToolCall call : entry.toolCalls()) {
        ObjectNode toolCallNode = toolCallsArray.addObject();
        toolCallNode.put("id", call.id());
        toolCallNode.put("type", "function");
        ObjectNode function = toolCallNode.putObject("function");
        function.put("name", toolNames.nameFor(call.toolPath()));
        function.put("arguments", writeJson(call.arguments()));
      }
      for (ToolCallResult result : entry.toolResults()) {
        ObjectNode toolResultMessage = messages.addObject();
        toolResultMessage.put("role", "tool");
        toolResultMessage.put("tool_call_id", result.toolCallId());
        toolResultMessage.put("content", result.resultJson());
      }
    }
  }

  private List<ToolCall> readToolCalls(JsonNode toolCallsNode, ToolNameMapping toolNames) {
    List<ToolCall> calls = new ArrayList<>();
    for (JsonNode toolCallNode : toolCallsNode) {
      String id = toolCallNode.path("id").asText(null);
      JsonNode function = toolCallNode.path("function");
      String name = function.path("name").asText(null);
      if (id == null || name == null) {
        throw new LlmResponseParsingException("OpenAI-compatible tool_calls entry is missing id/function.name: " + toolCallNode);
      }
      String argumentsJson = function.path("arguments").asText("{}");
      Map<String, Object> arguments = readArguments(argumentsJson);
      calls.add(new ToolCall(id, toolNames.pathFor(name), arguments));
    }
    return calls;
  }

  private Map<String, Object> readArguments(String argumentsJson) {
    try {
      return MAPPER.readValue(argumentsJson, new TypeReference<Map<String, Object>>() {
      });
    } catch (Exception e) {
      throw new LlmResponseParsingException("Could not parse tool_call function.arguments as a JSON object: " + argumentsJson, e);
    }
  }

  private String send(ObjectNode body) {
    HttpRequest httpRequest;
    try {
      httpRequest = HttpRequest.newBuilder()
          .uri(URI.create(baseUrl + "/chat/completions"))
          .header("Authorization", "Bearer " + apiKey)
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)))
          .build();
    } catch (Exception e) {
      throw new LlmResponseParsingException("Failed to build OpenAI-compatible request", e);
    }

    HttpResponse<String> response;
    try {
      response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
    } catch (IOException | InterruptedException e) {
      throw new LlmResponseParsingException("OpenAI-compatible endpoint at " + baseUrl + " was unreachable", e);
    }

    if (response.statusCode() != 200) {
      throw new LlmResponseParsingException(
          "OpenAI-compatible endpoint returned HTTP " + response.statusCode() + ": " + response.body());
    }
    return response.body();
  }

  private static JsonNode parseJson(String text, String what) {
    try {
      return MAPPER.readTree(text);
    } catch (Exception e) {
      throw new LlmResponseParsingException("Could not parse " + what + " as JSON: " + text, e);
    }
  }

  private static String writeJson(Object value) {
    try {
      return MAPPER.writeValueAsString(value);
    } catch (Exception e) {
      throw new LlmResponseParsingException("Could not serialize tool call arguments back to JSON", e);
    }
  }

}
