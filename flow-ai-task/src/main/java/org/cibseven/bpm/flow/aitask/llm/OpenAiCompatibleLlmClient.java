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
 * Chat Completions client for OpenAI itself and any OpenAI-compatible endpoint (Azure OpenAI,
 * a self-hosted gateway) — they all share this request/response shape, differing only in
 * {@code baseUrl}. Forces the response to be valid JSON via {@code response_format:
 * json_object}; the caller's own system prompt is responsible for instructing the model to
 * produce the {@code output}/{@code confidence}/{@code recommendedDisposition} shape — this
 * mode only guarantees syntactically valid JSON, not a particular schema (unlike
 * {@link AnthropicLlmClient}'s forced tool-use, which enforces the schema structurally).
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
  public LlmCompletion complete(LlmRequest request) {
    ObjectNode body = MAPPER.createObjectNode();
    body.put("model", request.model());
    ArrayNode messages = body.putArray("messages");
    messages.addObject().put("role", "system").put("content", request.systemPrompt());
    messages.addObject().put("role", "user").put("content", request.userMessage());
    body.putObject("response_format").put("type", "json_object");

    String responseBody = send(body);

    JsonNode root = parseJson(responseBody, "OpenAI-compatible response body");
    JsonNode choices = root.path("choices");
    if (!choices.isArray() || choices.isEmpty()) {
      throw new LlmResponseParsingException("OpenAI-compatible response has no choices: " + responseBody);
    }
    String content = choices.get(0).path("message").path("content").asText(null);
    if (content == null) {
      throw new LlmResponseParsingException("OpenAI-compatible response's choices[0].message.content is missing: " + responseBody);
    }

    JsonNode structured = parseJson(content, "OpenAI-compatible message content");
    return StructuredResult.fromJson(structured, content);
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

}
