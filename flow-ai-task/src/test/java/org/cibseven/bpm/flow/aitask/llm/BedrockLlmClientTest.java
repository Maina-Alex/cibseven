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
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import org.cibseven.bpm.flow.tools.ToolDescription;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;

/**
 * Proves {@link BedrockLlmClient} sends a correctly-shaped Converse API request — real AWS SDK
 * v2 marshalling and SigV4 signing, pointed at a local fake server via the SDK's own
 * {@code endpointOverride} rather than a real AWS endpoint — and correctly parses a real
 * Converse response shape back into an {@link LlmCompletion}/tool-call request. Every captured
 * request body below was independently confirmed against this fork's real
 * {@code software.amazon.awssdk:bedrockruntime} SDK (not guessed) by running the exact client
 * code against a disposable local server before writing these assertions. Against a local fake
 * server, not a live call to real AWS Bedrock — this environment has no real AWS credentials,
 * so this proves the integration contract and wire format, not live behavior against Bedrock
 * itself.
 */
class BedrockLlmClientTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String MODEL_ID = "bedrock-test-model";

  private HttpServer server;
  private volatile String capturedAuthorizationHeader;
  private final Deque<String> capturedRequestBodies = new ArrayDeque<>();
  private volatile String responseToSend;
  private volatile int statusToSend = 200;

  @BeforeEach
  void startFakeServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/model/" + MODEL_ID + "/converse", exchange -> {
      capturedAuthorizationHeader = exchange.getRequestHeaders().getFirst("Authorization");
      capturedRequestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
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

  private BedrockLlmClient newClient() {
    BedrockRuntimeClient sdkClient = BedrockRuntimeClient.builder()
        .region(Region.of("us-east-1"))
        .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("AKIAFAKETEST", "fakeSecretAccessKey")))
        .endpointOverride(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
        .build();
    return new BedrockLlmClient(sdkClient);
  }

  @Test
  void forcesTheEmitResultToolAndParsesTheToolUseInputDirectly() throws Exception {
    responseToSend = """
        {"output":{"message":{"role":"assistant","content":[
          {"toolUse":{"toolUseId":"tu1","name":"emit_result",
            "input":{"output":"escalate to human","confidence":0.41,"recommendedDisposition":"flagForReview"}}}
        ]}},"stopReason":"tool_use"}""";

    BedrockLlmClient client = newClient();
    LlmTurn turn = client.complete(new LlmRequest(MODEL_ID, "You are a helpful SOP agent.", "Please decide."));
    client.close();

    assertThat(turn.isFinal()).isTrue();
    LlmCompletion completion = turn.finalResult();
    assertThat(completion.output()).isEqualTo("escalate to human");
    assertThat(completion.confidence()).isEqualTo(0.41);
    assertThat(completion.recommendedDisposition()).isEqualTo("flagForReview");

    assertThat(capturedAuthorizationHeader).startsWith("AWS4-HMAC-SHA256");
    assertThat(capturedAuthorizationHeader).contains("AKIAFAKETEST");

    JsonNode requestJson = MAPPER.readTree(capturedRequestBodies.poll());
    assertThat(requestJson.path("system").get(0).path("text").asText()).isEqualTo("You are a helpful SOP agent.");
    assertThat(requestJson.path("messages")).hasSize(1);
    assertThat(requestJson.path("messages").get(0).path("content").get(0).path("text").asText()).isEqualTo("Please decide.");
    assertThat(requestJson.path("toolConfig").path("toolChoice").path("tool").path("name").asText()).isEqualTo("emit_result");
    assertThat(requestJson.path("toolConfig").path("tools")).hasSize(1);
    JsonNode schema = requestJson.path("toolConfig").path("tools").get(0).path("toolSpec").path("inputSchema").path("json");
    assertThat(schema.path("required")).extracting(JsonNode::asText)
        .containsExactlyInAnyOrder("output", "confidence", "recommendedDisposition");
    assertThat(schema.path("properties").path("recommendedDisposition").path("enum"))
        .extracting(JsonNode::asText)
        .containsExactlyInAnyOrder("approve", "reject");
  }

  @Test
  void aResponseWithNoEmitResultToolUseBlockFailsLoudlyRatherThanReturningAFabricatedCompletion() {
    responseToSend = """
        {"output":{"message":{"role":"assistant","content":[
          {"text":"I decided not to call the tool."}
        ]}},"stopReason":"end_turn"}""";

    BedrockLlmClient client = newClient();

    assertThatThrownBy(() -> client.complete(new LlmRequest(MODEL_ID, "system", "user")))
        .isInstanceOf(LlmResponseParsingException.class)
        .hasMessageContaining("emit_result");
    client.close();
  }

  @Test
  void aNonTwoHundredResponseFailsLoudly() {
    statusToSend = 400;
    responseToSend = "{\"message\":\"ValidationException: bad request\"}";

    BedrockLlmClient client = newClient();

    assertThatThrownBy(() -> client.complete(new LlmRequest(MODEL_ID, "system", "user")))
        .isInstanceOf(LlmResponseParsingException.class);
    client.close();
  }

  @Test
  void whenRealToolsAreOfferedToolChoiceBecomesAutoAndBothTheRealToolAndEmitResultAreDeclared() throws Exception {
    responseToSend = """
        {"output":{"message":{"role":"assistant","content":[
          {"toolUse":{"toolUseId":"call-1","name":"math_add","input":{"a":2,"b":3}}}
        ]}},"stopReason":"tool_use"}""";

    ToolDescription addTool = new ToolDescription("math/add", "Adds two numbers.",
        "{\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"number\"},\"b\":{\"type\":\"number\"}}}",
        "{\"type\":\"object\"}");

    BedrockLlmClient client = newClient();
    LlmTurn turn = client.complete(new LlmRequest(MODEL_ID, "system", "user", List.of(addTool), List.of()));
    client.close();

    assertThat(turn.isFinal()).isFalse();
    assertThat(turn.toolCalls()).hasSize(1);
    assertThat(turn.toolCalls().get(0).id()).isEqualTo("call-1");
    assertThat(turn.toolCalls().get(0).toolPath()).isEqualTo("math/add");
    assertThat(turn.toolCalls().get(0).arguments()).containsEntry("a", 2.0).containsEntry("b", 3.0);

    JsonNode requestJson = MAPPER.readTree(capturedRequestBodies.poll());
    assertThat(requestJson.path("toolConfig").path("toolChoice").has("auto")).isTrue();
    assertThat(requestJson.path("toolConfig").path("tools")).hasSize(2);
    List<String> toolNames = new java.util.ArrayList<>();
    requestJson.path("toolConfig").path("tools").forEach(tool -> toolNames.add(tool.path("toolSpec").path("name").asText()));
    assertThat(toolNames).contains("emit_result");
    assertThat(toolNames).anyMatch(name -> name.contains("math"));
  }

  @Test
  void aPriorToolCallAndResultAreReplayedAsAssistantAndUserToolResultMessagesOnTheNextRequest() throws Exception {
    responseToSend = """
        {"output":{"message":{"role":"assistant","content":[
          {"toolUse":{"toolUseId":"tu2","name":"emit_result",
            "input":{"output":"done","confidence":0.8,"recommendedDisposition":"approve"}}}
        ]}},"stopReason":"tool_use"}""";

    ToolDescription addTool = new ToolDescription("math/add", "Adds two numbers.", "{\"type\":\"object\"}", "{\"type\":\"object\"}");
    ToolCall priorCall = new ToolCall("call-1", "math/add", Map.of("a", 2, "b", 3));
    ToolCallResult priorResult = new ToolCallResult("call-1", "math/add", "{\"sum\":5}", false);

    BedrockLlmClient client = newClient();
    LlmTurn turn = client.complete(new LlmRequest(MODEL_ID, "system", "user", List.of(addTool),
        List.of(new ConversationEntry(List.of(priorCall), List.of(priorResult)))));
    client.close();

    assertThat(turn.isFinal()).isTrue();

    JsonNode requestJson = MAPPER.readTree(capturedRequestBodies.poll());
    assertThat(requestJson.path("messages")).hasSize(3);
    JsonNode assistantMessage = requestJson.path("messages").get(1);
    assertThat(assistantMessage.path("role").asText()).isEqualTo("assistant");
    JsonNode assistantToolUse = assistantMessage.path("content").get(0).path("toolUse");
    assertThat(assistantToolUse.path("toolUseId").asText()).isEqualTo("call-1");
    assertThat(assistantToolUse.path("name").asText()).isEqualTo("math_add");

    JsonNode toolResultMessage = requestJson.path("messages").get(2);
    assertThat(toolResultMessage.path("role").asText()).isEqualTo("user");
    JsonNode toolResult = toolResultMessage.path("content").get(0).path("toolResult");
    assertThat(toolResult.path("toolUseId").asText()).isEqualTo("call-1");
    assertThat(toolResult.path("status").asText()).isEqualTo("success");
    assertThat(toolResult.path("content").get(0).path("json").path("sum").asInt()).isEqualTo(5);
  }

  @Test
  void anErrorToolResultIsReplayedWithAnErrorStatusNotSuccess() throws Exception {
    responseToSend = """
        {"output":{"message":{"role":"assistant","content":[
          {"toolUse":{"toolUseId":"tu2","name":"emit_result",
            "input":{"output":"recovered","confidence":0.5,"recommendedDisposition":"flagForReview"}}}
        ]}},"stopReason":"tool_use"}""";

    ToolDescription tool = new ToolDescription("test/alwaysFails", "Always fails.", "{\"type\":\"object\"}", "{\"type\":\"object\"}");
    ToolCall priorCall = new ToolCall("call-1", "test/alwaysFails", Map.of());
    ToolCallResult priorResult = new ToolCallResult("call-1", "test/alwaysFails", "{\"error\":\"boom\"}", true);

    BedrockLlmClient client = newClient();
    client.complete(new LlmRequest(MODEL_ID, "system", "user", List.of(tool),
        List.of(new ConversationEntry(List.of(priorCall), List.of(priorResult)))));
    client.close();

    JsonNode requestJson = MAPPER.readTree(capturedRequestBodies.poll());
    JsonNode toolResult = requestJson.path("messages").get(2).path("content").get(0).path("toolResult");
    assertThat(toolResult.path("status").asText()).isEqualTo("error");
    assertThat(toolResult.path("content").get(0).path("json").path("error").asText()).isEqualTo("boom");
  }

}
