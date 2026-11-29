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
 * Proves {@link OpenAiCompatibleLlmClient} sends a correctly-shaped Chat Completions request
 * and correctly parses a real response shape back into an {@link LlmCompletion}. Against a
 * local fake server mimicking OpenAI's actual wire format, not a live call to a real provider
 * — this environment has no real LLM credentials, so this proves the integration contract and
 * wire format, not live behavior against OpenAI itself.
 */
class OpenAiCompatibleLlmClientTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private HttpServer server;
  private volatile String capturedAuthorizationHeader;
  private volatile String capturedRequestBody;
  private volatile String responseToSend;
  private volatile int statusToSend = 200;

  @BeforeEach
  void startFakeServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/chat/completions", exchange -> {
      capturedAuthorizationHeader = exchange.getRequestHeaders().getFirst("Authorization");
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
  void sendsACorrectlyShapedChatCompletionsRequestAndParsesTheStructuredResponse() throws Exception {
    responseToSend = """
        {
          "choices": [
            {
              "message": {
                "content": "{\\"output\\":\\"approve this request\\",\\"confidence\\":0.92,\\"recommendedDisposition\\":\\"approve\\"}"
              }
            }
          ]
        }""";

    OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(baseUrl(), "fake-test-key", HttpClient.newHttpClient());
    LlmTurn turn = client.complete(new LlmRequest("gpt-test-model", "You are a helpful SOP agent.", "Please decide."));

    assertThat(turn.isFinal()).isTrue();
    LlmCompletion completion = turn.finalResult();
    assertThat(completion.output()).isEqualTo("approve this request");
    assertThat(completion.confidence()).isEqualTo(0.92);
    assertThat(completion.recommendedDisposition()).isEqualTo("approve");

    assertThat(capturedAuthorizationHeader).isEqualTo("Bearer fake-test-key");

    JsonNode requestJson = MAPPER.readTree(capturedRequestBody);
    assertThat(requestJson.path("model").asText()).isEqualTo("gpt-test-model");
    assertThat(requestJson.path("response_format").path("type").asText()).isEqualTo("json_object");
    assertThat(requestJson.path("messages")).hasSize(2);
    assertThat(requestJson.path("messages").get(0).path("role").asText()).isEqualTo("system");
    assertThat(requestJson.path("messages").get(0).path("content").asText()).isEqualTo("You are a helpful SOP agent.");
    assertThat(requestJson.path("messages").get(1).path("role").asText()).isEqualTo("user");
    assertThat(requestJson.path("messages").get(1).path("content").asText()).isEqualTo("Please decide.");
  }

  @Test
  void aNonTwoHundredResponseFailsLoudlyRatherThanReturningAFabricatedCompletion() {
    statusToSend = 401;
    responseToSend = "{\"error\":{\"message\":\"invalid api key\"}}";

    OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(baseUrl(), "fake-test-key", HttpClient.newHttpClient());

    assertThatThrownBy(() -> client.complete(new LlmRequest("gpt-test-model", "system", "user")))
        .isInstanceOf(LlmResponseParsingException.class)
        .hasMessageContaining("401")
        .hasMessageContaining("invalid api key");
  }

  @Test
  void aStructuredResponseMissingARequiredFieldFailsLoudlyRatherThanSilentlyDefaulting() {
    responseToSend = """
        {
          "choices": [
            { "message": { "content": "{\\"output\\":\\"approve\\",\\"confidence\\":0.9}" } }
          ]
        }""";

    OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(baseUrl(), "fake-test-key", HttpClient.newHttpClient());

    assertThatThrownBy(() -> client.complete(new LlmRequest("gpt-test-model", "system", "user")))
        .isInstanceOf(LlmResponseParsingException.class)
        .hasMessageContaining("recommendedDisposition");
  }

  @Test
  void whenToolsAreOfferedTheRequestDeclaresThemAndOmitsJsonModeAndAToolCallResponseParsesIntoRequestingTools() throws Exception {
    responseToSend = """
        {
          "choices": [
            {
              "message": {
                "tool_calls": [
                  { "id": "call-1", "type": "function", "function": {
                      "name": "math_add", "arguments": "{\\"a\\":2,\\"b\\":3}" } }
                ]
              }
            }
          ]
        }""";

    ToolDescription addTool = new ToolDescription("math/add", "Adds two numbers.",
        "{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"number\"},\"b\":{\"type\":\"number\"}}}",
        "{\"type\":\"object\",\"properties\":{\"sum\":{\"type\":\"number\"}}}");

    OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(baseUrl(), "fake-test-key", HttpClient.newHttpClient());
    LlmTurn turn = client.complete(new LlmRequest("gpt-test-model", "system", "user", List.of(addTool), List.of()));

    assertThat(turn.isFinal()).isFalse();
    assertThat(turn.toolCalls()).hasSize(1);
    assertThat(turn.toolCalls().get(0).id()).isEqualTo("call-1");
    assertThat(turn.toolCalls().get(0).toolPath()).isEqualTo("math/add");
    assertThat(turn.toolCalls().get(0).arguments()).containsEntry("a", 2).containsEntry("b", 3);

    JsonNode requestJson = MAPPER.readTree(capturedRequestBody);
    assertThat(requestJson.has("response_format")).isFalse();
    assertThat(requestJson.path("tools")).hasSize(1);
    JsonNode function = requestJson.path("tools").get(0).path("function");
    assertThat(function.path("name").asText()).doesNotContain("/");
    assertThat(function.path("description").asText()).isEqualTo("Adds two numbers.");
    assertThat(function.path("parameters").path("type").asText()).isEqualTo("object");
  }

  @Test
  void aPriorToolCallAndResultAreReplayedAsAssistantAndToolMessagesOnTheNextRequest() throws Exception {
    responseToSend = """
        {
          "choices": [
            { "message": { "content": "{\\"output\\":\\"done\\",\\"confidence\\":0.8,\\"recommendedDisposition\\":\\"approve\\"}" } }
          ]
        }""";

    ToolDescription addTool = new ToolDescription("math/add", "Adds two numbers.",
        "{\"type\":\"object\"}", "{\"type\":\"object\"}");
    ToolCall priorCall = new ToolCall("call-1", "math/add", Map.of("a", 2, "b", 3));
    ToolCallResult priorResult = new ToolCallResult("call-1", "math/add", "{\"sum\":5}", false);

    OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(baseUrl(), "fake-test-key", HttpClient.newHttpClient());
    LlmTurn turn = client.complete(new LlmRequest("gpt-test-model", "system", "user", List.of(addTool),
        List.of(new ConversationEntry(List.of(priorCall), List.of(priorResult)))));

    assertThat(turn.isFinal()).isTrue();

    JsonNode requestJson = MAPPER.readTree(capturedRequestBody);
    assertThat(requestJson.path("messages")).hasSize(4);
    JsonNode assistantMessage = requestJson.path("messages").get(2);
    assertThat(assistantMessage.path("role").asText()).isEqualTo("assistant");
    assertThat(assistantMessage.path("tool_calls").get(0).path("id").asText()).isEqualTo("call-1");
    JsonNode toolMessage = requestJson.path("messages").get(3);
    assertThat(toolMessage.path("role").asText()).isEqualTo("tool");
    assertThat(toolMessage.path("tool_call_id").asText()).isEqualTo("call-1");
    assertThat(toolMessage.path("content").asText()).isEqualTo("{\"sum\":5}");
  }

}
