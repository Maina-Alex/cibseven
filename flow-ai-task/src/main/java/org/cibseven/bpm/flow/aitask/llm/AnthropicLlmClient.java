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
 * Messages API client for Anthropic Claude models. Unlike {@link OpenAiCompatibleLlmClient}'s
 * JSON mode, Anthropic has no "force the whole response to be JSON" switch — instead this
 * client always declares a single {@code emit_result} tool whose {@code input_schema} exactly
 * matches {@link LlmCompletion}'s three fields, which doubles as "the model is done, here's the
 * final answer." When {@link LlmRequest#availableTools()} is empty, {@code tool_choice} is
 * forced to {@code emit_result} (the original single-shot behavior, unchanged): the model can
 * only respond by calling it, and Claude's tool-use mechanism guarantees the arguments
 * structurally match the schema. When real tools are offered too, {@code tool_choice} switches
 * to {@code auto} so the model may call any of them or, once ready, call {@code emit_result} to
 * finish — {@link StructuredResult} still validates the required fields regardless of how
 * strongly either mode is actually enforced by the provider. {@code recommendedDisposition}'s
 * schema property itself declares {@code enum: ["approve", "reject"]}, a real, API-enforced
 * constraint on top of {@link org.cibseven.bpm.flow.aitask.AiTaskBehavior}'s own validation —
 * not the only enforcement, but one fewer way to end up with a wrong value in the first place.
 */
public class AnthropicLlmClient implements LlmClient {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String ANTHROPIC_VERSION = "2023-06-01";
  private static final String RESULT_TOOL_NAME = "emit_result";

  private final String baseUrl;
  private final String apiKey;
  private final HttpClient httpClient;

  public AnthropicLlmClient(String baseUrl, String apiKey, HttpClient httpClient) {
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    this.apiKey = apiKey;
    this.httpClient = httpClient;
  }

  @Override
  public LlmTurn complete(LlmRequest request) {
    ToolNameMapping toolNames = ToolNameMapping.of(request.availableTools());

    ObjectNode body = MAPPER.createObjectNode();
    body.put("model", request.model());
    body.put("max_tokens", 1024);
    body.put("system", request.systemPrompt());

    ArrayNode messages = body.putArray("messages");
    messages.addObject().put("role", "user").put("content", request.userMessage());
    appendPriorTurns(messages, request.priorTurns(), toolNames);

    ArrayNode tools = body.putArray("tools");
    for (ToolDescription tool : request.availableTools()) {
      ObjectNode toolNode = tools.addObject();
      toolNode.put("name", toolNames.nameFor(tool.path()));
      toolNode.put("description", tool.description());
      toolNode.set("input_schema", parseJson(tool.inputSchema(), "tool input schema for " + tool.path()));
    }
    ObjectNode resultTool = tools.addObject();
    resultTool.put("name", RESULT_TOOL_NAME);
    resultTool.put("description", "Emit the structured result of this task.");
    ObjectNode inputSchema = resultTool.putObject("input_schema");
    inputSchema.put("type", "object");
    ObjectNode properties = inputSchema.putObject("properties");
    properties.putObject("output").put("type", "string");
    properties.putObject("confidence").put("type", "number");
    ObjectNode recommendedDisposition = properties.putObject("recommendedDisposition");
    recommendedDisposition.put("type", "string");
    recommendedDisposition.putArray("enum").add("approve").add("reject");
    ArrayNode required = inputSchema.putArray("required");
    required.add("output").add("confidence").add("recommendedDisposition");

    if (request.availableTools().isEmpty()) {
      body.putObject("tool_choice").put("type", "tool").put("name", RESULT_TOOL_NAME);
    } else {
      body.putObject("tool_choice").put("type", "auto");
    }

    String responseBody = send(body);

    JsonNode root = parseJson(responseBody);
    JsonNode content = root.path("content");
    if (!content.isArray()) {
      throw new LlmResponseParsingException("Anthropic response has no content array: " + responseBody);
    }

    for (JsonNode block : content) {
      if ("tool_use".equals(block.path("type").asText(null)) && RESULT_TOOL_NAME.equals(block.path("name").asText(null))) {
        return LlmTurn.finalAnswer(StructuredResult.fromJson(block.path("input"), responseBody));
      }
    }

    List<ToolCall> toolCalls = readToolCalls(content, toolNames);
    if (!toolCalls.isEmpty()) {
      return LlmTurn.requestingTools(toolCalls);
    }

    throw new LlmResponseParsingException(
        "Anthropic response contains no '" + RESULT_TOOL_NAME + "' tool_use block: " + responseBody);
  }

  private void appendPriorTurns(ArrayNode messages, List<ConversationEntry> priorTurns, ToolNameMapping toolNames) {
    for (ConversationEntry entry : priorTurns) {
      ObjectNode assistantMessage = messages.addObject();
      assistantMessage.put("role", "assistant");
      ArrayNode assistantContent = assistantMessage.putArray("content");
      for (ToolCall call : entry.toolCalls()) {
        ObjectNode toolUse = assistantContent.addObject();
        toolUse.put("type", "tool_use");
        toolUse.put("id", call.id());
        toolUse.put("name", toolNames.nameFor(call.toolPath()));
        toolUse.set("input", MAPPER.valueToTree(call.arguments()));
      }

      ObjectNode toolResultMessage = messages.addObject();
      toolResultMessage.put("role", "user");
      ArrayNode toolResultContent = toolResultMessage.putArray("content");
      for (ToolCallResult result : entry.toolResults()) {
        ObjectNode toolResult = toolResultContent.addObject();
        toolResult.put("type", "tool_result");
        toolResult.put("tool_use_id", result.toolCallId());
        toolResult.put("content", result.resultJson());
        if (result.isError()) {
          toolResult.put("is_error", true);
        }
      }
    }
  }

  private List<ToolCall> readToolCalls(JsonNode content, ToolNameMapping toolNames) {
    List<ToolCall> calls = new ArrayList<>();
    for (JsonNode block : content) {
      if (!"tool_use".equals(block.path("type").asText(null))) {
        continue;
      }
      String name = block.path("name").asText(null);
      if (RESULT_TOOL_NAME.equals(name)) {
        continue;
      }
      String id = block.path("id").asText(null);
      if (id == null || name == null) {
        throw new LlmResponseParsingException("Anthropic tool_use block is missing id/name: " + block);
      }
      calls.add(new ToolCall(id, toolNames.pathFor(name), readArguments(block.path("input"))));
    }
    return calls;
  }

  private Map<String, Object> readArguments(JsonNode input) {
    return MAPPER.convertValue(input, new TypeReference<Map<String, Object>>() {
    });
  }

  private String send(ObjectNode body) {
    HttpRequest httpRequest;
    try {
      httpRequest = HttpRequest.newBuilder()
          .uri(URI.create(baseUrl + "/v1/messages"))
          .header("x-api-key", apiKey)
          .header("anthropic-version", ANTHROPIC_VERSION)
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)))
          .build();
    } catch (Exception e) {
      throw new LlmResponseParsingException("Failed to build Anthropic request", e);
    }

    HttpResponse<String> response;
    try {
      response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
    } catch (IOException | InterruptedException e) {
      throw new LlmResponseParsingException("Anthropic endpoint at " + baseUrl + " was unreachable", e);
    }

    if (response.statusCode() != 200) {
      throw new LlmResponseParsingException(
          "Anthropic endpoint returned HTTP " + response.statusCode() + ": " + response.body());
    }
    return response.body();
  }

  private static JsonNode parseJson(String text) {
    try {
      return MAPPER.readTree(text);
    } catch (Exception e) {
      throw new LlmResponseParsingException("Could not parse Anthropic response body as JSON: " + text, e);
    }
  }

  private static JsonNode parseJson(String text, String what) {
    try {
      return MAPPER.readTree(text);
    } catch (Exception e) {
      throw new LlmResponseParsingException("Could not parse " + what + " as JSON: " + text, e);
    }
  }

}
