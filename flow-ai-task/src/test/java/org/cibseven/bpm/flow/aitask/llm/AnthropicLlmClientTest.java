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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.cibseven.bpm.flow.tools.ToolDescription;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

/**
 * Proves {@link AnthropicLlmClient} sends a correctly-shaped Messages API request — forcing
 * the {@code emit_result} tool via {@code tool_choice} — and correctly parses a real
 * forced-tool-use response shape back into an {@link LlmCompletion}. Against a local fake
 * server mimicking Anthropic's actual wire format, not a live call to the real API — this
 * environment has no real LLM credentials, so this proves the integration contract and wire
 * format, not live behavior against Anthropic itself.
 */
class AnthropicLlmClientTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private HttpServer server;
  private volatile String capturedApiKeyHeader;
  private volatile String capturedVersionHeader;
  private volatile String capturedRequestBody;
  private volatile String responseToSend;
  private volatile int statusToSend = 200;

  @BeforeEach
  void startFakeServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/messages", exchange -> {
      capturedApiKeyHeader = exchange.getRequestHeaders().getFirst("x-api-key");
      capturedVersionHeader = exchange.getRequestHeaders().getFirst("anthropic-version");
      capturedRequestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      byte[] response = responseToSend.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(statusToSend, response.length);
      exchange.getResponseBody().write(response);
      exchange.close();
    });
    server.start();
  }

  @AfterEach
  void stopFakeServer() {
    server.stop(0);
  }

  private String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  @Test
  void forcesTheEmitResultToolAndParsesTheToolUseInputDirectly() throws Exception {
    responseToSend = """
        {
          "content": [
            {
              "type": "tool_use",
              "name": "emit_result",
              "input": { "output": "escalate to human", "confidence": 0.41, "recommendedDisposition": "flagForReview" }
            }
          ]
        }""";

    AnthropicLlmClient client = new AnthropicLlmClient(baseUrl(), "fake-test-key", HttpClient.newHttpClient());
    LlmTurn turn = client.complete(new LlmRequest("claude-test-model", "You are a helpful SOP agent.", "Please decide."));

    assertThat(turn.isFinal()).isTrue();
    LlmCompletion completion = turn.finalResult();
    assertThat(completion.output()).isEqualTo("escalate to human");
    assertThat(completion.confidence()).isEqualTo(0.41);
    assertThat(completion.recommendedDisposition()).isEqualTo("flagForReview");

    assertThat(capturedApiKeyHeader).isEqualTo("fake-test-key");
    assertThat(capturedVersionHeader).isEqualTo("2023-06-01");

    JsonNode requestJson = MAPPER.readTree(capturedRequestBody);
    assertThat(requestJson.path("model").asText()).isEqualTo("claude-test-model");
    assertThat(requestJson.path("system").asText()).isEqualTo("You are a helpful SOP agent.");
    assertThat(requestJson.path("messages")).hasSize(1);
    assertThat(requestJson.path("messages").get(0).path("content").asText()).isEqualTo("Please decide.");
    assertThat(requestJson.path("tool_choice").path("type").asText()).isEqualTo("tool");
    assertThat(requestJson.path("tool_choice").path("name").asText()).isEqualTo("emit_result");
    assertThat(requestJson.path("tools")).hasSize(1);
    JsonNode schema = requestJson.path("tools").get(0).path("input_schema");
    assertThat(schema.path("required")).extracting(JsonNode::asText)
        .containsExactlyInAnyOrder("output", "confidence", "recommendedDisposition");
    assertThat(schema.path("properties").path("recommendedDisposition").path("enum"))
        .extracting(JsonNode::asText)
        .containsExactlyInAnyOrder("approve", "reject");
  }

  @Test
  void aResponseWithNoToolUseBlockFailsLoudlyRatherThanReturningAFabricatedCompletion() {
    responseToSend = """
        {
          "content": [
            { "type": "text", "text": "I decided not to call the tool." }
          ]
        }""";

    AnthropicLlmClient client = new AnthropicLlmClient(baseUrl(), "fake-test-key", HttpClient.newHttpClient());

    assertThatThrownBy(() -> client.complete(new LlmRequest("claude-test-model", "system", "user")))
        .isInstanceOf(LlmResponseParsingException.class)
        .hasMessageContaining("emit_result");
  }

  @Test
  void aNonTwoHundredResponseFailsLoudly() {
    statusToSend = 529;
    responseToSend = "{\"error\":{\"message\":\"overloaded\"}}";

    AnthropicLlmClient client = new AnthropicLlmClient(baseUrl(), "fake-test-key", HttpClient.newHttpClient());

    assertThatThrownBy(() -> client.complete(new LlmRequest("claude-test-model", "system", "user")))
        .isInstanceOf(LlmResponseParsingException.class)
        .hasMessageContaining("529");
  }

  @Test
  void whenRealToolsAreOfferedToolChoiceBecomesAutoAndBothTheRealToolAndEmitResultAreDeclared() throws Exception {
    responseToSend = """
        {
          "content": [
            { "type": "tool_use", "id": "toolu_1", "name": "math_add", "input": { "a": 2, "b": 3 } }
          ]
        }""";

    ToolDescription addTool = new ToolDescription("math/add", "Adds two numbers.",
        "{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"number\"},\"b\":{\"type\":\"number\"}}}",
        "{\"type\":\"object\"}");

    AnthropicLlmClient client = new AnthropicLlmClient(baseUrl(), "fake-test-key", HttpClient.newHttpClient());
    LlmTurn turn = client.complete(new LlmRequest("claude-test-model", "system", "user", List.of(addTool), List.of()));

    assertThat(turn.isFinal()).isFalse();
    assertThat(turn.toolCalls()).hasSize(1);
    assertThat(turn.toolCalls().get(0).id()).isEqualTo("toolu_1");
    assertThat(turn.toolCalls().get(0).toolPath()).isEqualTo("math/add");
    assertThat(turn.toolCalls().get(0).arguments()).containsEntry("a", 2).containsEntry("b", 3);

    JsonNode requestJson = MAPPER.readTree(capturedRequestBody);
    assertThat(requestJson.path("tool_choice").path("type").asText()).isEqualTo("auto");
    assertThat(requestJson.path("tools")).hasSize(2);
    List<String> toolNames = new ArrayList<>();
    requestJson.path("tools").forEach(tool -> toolNames.add(tool.path("name").asText()));
    assertThat(toolNames).contains("emit_result");
    assertThat(toolNames).anyMatch(name -> name.contains("math"));
  }

  @Test
  void aPriorToolCallAndResultAreReplayedAsAssistantAndUserToolResultMessagesOnTheNextRequest() throws Exception {
    responseToSend = """
        {
          "content": [
            { "type": "tool_use", "name": "emit_result",
              "input": { "output": "done", "confidence": 0.8, "recommendedDisposition": "approve" } }
          ]
        }""";

    ToolDescription addTool = new ToolDescription("math/add", "Adds two numbers.", "{\"type\":\"object\"}", "{\"type\":\"object\"}");
    ToolCall priorCall = new ToolCall("toolu_1", "math/add", Map.of("a", 2, "b", 3));
    ToolCallResult priorResult = new ToolCallResult("toolu_1", "math/add", "{\"sum\":5}", false);

    AnthropicLlmClient client = new AnthropicLlmClient(baseUrl(), "fake-test-key", HttpClient.newHttpClient());
    LlmTurn turn = client.complete(new LlmRequest("claude-test-model", "system", "user", List.of(addTool),
        List.of(new ConversationEntry(List.of(priorCall), List.of(priorResult)))));

    assertThat(turn.isFinal()).isTrue();

    JsonNode requestJson = MAPPER.readTree(capturedRequestBody);
    assertThat(requestJson.path("messages")).hasSize(3);
    JsonNode assistantMessage = requestJson.path("messages").get(1);
    assertThat(assistantMessage.path("role").asText()).isEqualTo("assistant");
    assertThat(assistantMessage.path("content").get(0).path("type").asText()).isEqualTo("tool_use");
    assertThat(assistantMessage.path("content").get(0).path("id").asText()).isEqualTo("toolu_1");
    JsonNode toolResultMessage = requestJson.path("messages").get(2);
    assertThat(toolResultMessage.path("role").asText()).isEqualTo("user");
    assertThat(toolResultMessage.path("content").get(0).path("type").asText()).isEqualTo("tool_result");
    assertThat(toolResultMessage.path("content").get(0).path("tool_use_id").asText()).isEqualTo("toolu_1");
    assertThat(toolResultMessage.path("content").get(0).path("content").asText()).isEqualTo("{\"sum\":5}");
  }

}
