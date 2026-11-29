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
    LlmCompletion completion = client.complete(new LlmRequest("claude-test-model", "You are a helpful SOP agent.", "Please decide."));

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

}
