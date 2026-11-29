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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Messages API client for Anthropic Claude models. Unlike {@link OpenAiCompatibleLlmClient}'s
 * JSON mode, Anthropic has no "force the whole response to be JSON" switch — instead this
 * client declares a single {@code emit_result} tool whose {@code input_schema} exactly matches
 * {@link LlmCompletion}'s three fields, and forces {@code tool_choice} to that tool. The model
 * can then only respond by calling it, and Claude's tool-use mechanism guarantees the
 * arguments structurally match the schema — a stronger guarantee than OpenAI's JSON mode,
 * which only guarantees valid JSON syntax, not a particular shape.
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
  public LlmCompletion complete(LlmRequest request) {
    ObjectNode body = MAPPER.createObjectNode();
    body.put("model", request.model());
    body.put("max_tokens", 1024);
    body.put("system", request.systemPrompt());

    ArrayNode messages = body.putArray("messages");
    messages.addObject().put("role", "user").put("content", request.userMessage());

    ArrayNode tools = body.putArray("tools");
    ObjectNode tool = tools.addObject();
    tool.put("name", RESULT_TOOL_NAME);
    tool.put("description", "Emit the structured result of this task.");
    ObjectNode inputSchema = tool.putObject("input_schema");
    inputSchema.put("type", "object");
    ObjectNode properties = inputSchema.putObject("properties");
    properties.putObject("output").put("type", "string");
    properties.putObject("confidence").put("type", "number");
    properties.putObject("recommendedDisposition").put("type", "string");
    ArrayNode required = inputSchema.putArray("required");
    required.add("output").add("confidence").add("recommendedDisposition");

    body.putObject("tool_choice").put("type", "tool").put("name", RESULT_TOOL_NAME);

    String responseBody = send(body);

    JsonNode root = parseJson(responseBody);
    JsonNode content = root.path("content");
    if (!content.isArray()) {
      throw new LlmResponseParsingException("Anthropic response has no content array: " + responseBody);
    }
    for (JsonNode block : content) {
      if ("tool_use".equals(block.path("type").asText(null)) && RESULT_TOOL_NAME.equals(block.path("name").asText(null))) {
        return StructuredResult.fromJson(block.path("input"), responseBody);
      }
    }
    throw new LlmResponseParsingException(
        "Anthropic response contains no '" + RESULT_TOOL_NAME + "' tool_use block: " + responseBody);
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

}
