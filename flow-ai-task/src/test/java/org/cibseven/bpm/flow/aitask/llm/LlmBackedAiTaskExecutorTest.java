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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.cibseven.bpm.flow.aitask.AiTaskConfig;
import org.cibseven.bpm.flow.aitask.AiTaskResult;
import org.cibseven.bpm.flow.tools.ToolRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

/**
 * End-to-end: a real {@link AiTaskConfig} naming "openai-compatible" and this test's own fake
 * server, through the full {@link LlmBackedAiTaskExecutor} -&gt; {@link LlmClientFactory} -&gt;
 * {@link OpenAiCompatibleLlmClient} path — not a direct call to one client in isolation, and
 * not a live call to a real provider (no real credentials exist in this environment). The
 * tool-calling tests below also exercise real {@code flow-tools} {@code Tool} implementations
 * ({@link AddNumbersTool}, {@link AlwaysThrowingTool}) through a real, test-local
 * {@link ToolRegistry} instance, not a mock of the tool contract.
 */
class LlmBackedAiTaskExecutorTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private HttpServer server;
  private final Deque<String> responseQueue = new ArrayDeque<>();
  private final List<String> capturedRequestBodies = new ArrayList<>();
  private final AtomicInteger requestCount = new AtomicInteger();
  private volatile boolean requestReceived;

  @BeforeEach
  void startFakeServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/chat/completions", exchange -> {
      requestReceived = true;
      requestCount.incrementAndGet();
      capturedRequestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      String response = responseQueue.isEmpty()
          ? "{\"choices\":[{\"message\":{\"content\":\"{\\\"output\\\":\\\"looks fine\\\",\\\"confidence\\\":0.97,\\\"recommendedDisposition\\\":\\\"approve\\\"}\"}}]}"
          : responseQueue.poll();
      byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(200, bytes.length);
      exchange.getResponseBody().write(bytes);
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

  private static String toolCallResponse(String callId, String functionName, String argumentsJson) {
    return """
        {"choices":[{"message":{"tool_calls":[
          {"id":"%s","type":"function","function":{"name":"%s","arguments":"%s"}}
        ]}}]}""".formatted(callId, functionName, argumentsJson.replace("\"", "\\\""));
  }

  private static String finalAnswerResponse(String output, double confidence, String disposition) {
    return """
        {"choices":[{"message":{"content":"{\\"output\\":\\"%s\\",\\"confidence\\":%s,\\"recommendedDisposition\\":\\"%s\\"}"}}]}"""
        .formatted(output, confidence, disposition);
  }

  @Test
  void executesAnAiTaskEndToEndThroughTheRealProviderSelectionAndClientPath() throws Exception {
    AiTaskConfig config = new AiTaskConfig(
        "Decide whether to approve the request.", List.of(), 0.8, "reviewQueue",
        "openai-compatible", "gpt-test-model", baseUrl(), "FAKE_OPENAI_KEY", "");

    LlmClientFactory factory = new LlmClientFactory(Map.of("FAKE_OPENAI_KEY", "sk-fake-test")::get, HttpClient.newHttpClient());
    LlmBackedAiTaskExecutor executor = new LlmBackedAiTaskExecutor(factory);

    AiTaskResult result = executor.execute(config, Map.of("requestId", "REQ-42", "amount", 100));

    assertThat(result.output()).isEqualTo("looks fine");
    assertThat(result.confidence()).isEqualTo(0.97);
    assertThat(result.recommendedDisposition()).isEqualTo("approve");

    assertThat(requestReceived).isTrue();
    JsonNode requestJson = MAPPER.readTree(capturedRequestBodies.get(0));
    assertThat(requestJson.path("model").asText()).isEqualTo("gpt-test-model");
    String systemMessage = requestJson.path("messages").get(0).path("content").asText();
    assertThat(systemMessage).contains("Decide whether to approve the request.");
    assertThat(systemMessage).contains("recommendedDisposition");
    String userMessage = requestJson.path("messages").get(1).path("content").asText();
    assertThat(userMessage).contains("REQ-42");
  }

  @Test
  void aTaskWithNoResolvableCredentialFailsLoudlyAndNeverCallsTheServer() {
    AiTaskConfig config = new AiTaskConfig(
        "sop prompt", List.of(), 0.8, "reviewQueue", "openai-compatible", "gpt-test-model", baseUrl(), "NEVER_SET", "");

    LlmClientFactory factory = new LlmClientFactory(name -> null, HttpClient.newHttpClient());
    LlmBackedAiTaskExecutor executor = new LlmBackedAiTaskExecutor(factory);

    assertThatThrownBy(() -> executor.execute(config, Map.of()))
        .isInstanceOf(MissingLlmCredentialException.class);
    assertThat(requestReceived).isFalse();
  }

  @Test
  void theModelCallsOneRealToolOnceThenProducesAFinalAnswer() throws Exception {
    responseQueue.add(toolCallResponse("call-1", "math_add", "{\"a\":2,\"b\":3}"));
    responseQueue.add(finalAnswerResponse("the sum is 5", 0.9, "approve"));

    ToolRegistry registry = new ToolRegistry();
    registry.register(new AddNumbersTool());

    AiTaskConfig config = new AiTaskConfig(
        "Add the numbers.", List.of("math/add"), 0.8, "reviewQueue",
        "openai-compatible", "gpt-test-model", baseUrl(), "FAKE_KEY", "");
    LlmClientFactory factory = new LlmClientFactory(Map.of("FAKE_KEY", "sk-fake")::get, HttpClient.newHttpClient());
    LlmBackedAiTaskExecutor executor = new LlmBackedAiTaskExecutor(factory, registry, 8);

    AiTaskResult result = executor.execute(config, Map.of());

    assertThat(result.output()).isEqualTo("the sum is 5");
    assertThat(requestCount.get()).isEqualTo(2);

    JsonNode secondRequest = MAPPER.readTree(capturedRequestBodies.get(1));
    assertThat(secondRequest.path("messages")).hasSize(4);
    assertThat(secondRequest.path("messages").get(3).path("content").asText()).contains("\"sum\":5.0");
  }

  @Test
  void multipleSequentialToolCallsAcrossMultipleTurnsHappenBeforeTheFinalAnswer() {
    responseQueue.add(toolCallResponse("call-1", "math_add", "{\"a\":2,\"b\":3}"));
    responseQueue.add(toolCallResponse("call-2", "math_add", "{\"a\":5,\"b\":10}"));
    responseQueue.add(finalAnswerResponse("the running total is 15", 0.9, "approve"));

    ToolRegistry registry = new ToolRegistry();
    registry.register(new AddNumbersTool());

    AiTaskConfig config = new AiTaskConfig(
        "Add the numbers, twice.", List.of("math/add"), 0.8, "reviewQueue",
        "openai-compatible", "gpt-test-model", baseUrl(), "FAKE_KEY", "");
    LlmClientFactory factory = new LlmClientFactory(Map.of("FAKE_KEY", "sk-fake")::get, HttpClient.newHttpClient());
    LlmBackedAiTaskExecutor executor = new LlmBackedAiTaskExecutor(factory, registry, 8);

    AiTaskResult result = executor.execute(config, Map.of());

    assertThat(result.output()).isEqualTo("the running total is 15");
    assertThat(requestCount.get()).isEqualTo(3);
  }

  @Test
  void aModelThatNeverStopsCallingToolsFailsLoudlyOnceTheTurnLimitIsExhausted() {
    for (int i = 0; i < 5; i++) {
      responseQueue.add(toolCallResponse("call-" + i, "math_add", "{\"a\":1,\"b\":1}"));
    }

    ToolRegistry registry = new ToolRegistry();
    registry.register(new AddNumbersTool());

    AiTaskConfig config = new AiTaskConfig(
        "Add the numbers.", List.of("math/add"), 0.8, "reviewQueue",
        "openai-compatible", "gpt-test-model", baseUrl(), "FAKE_KEY", "");
    LlmClientFactory factory = new LlmClientFactory(Map.of("FAKE_KEY", "sk-fake")::get, HttpClient.newHttpClient());
    LlmBackedAiTaskExecutor executor = new LlmBackedAiTaskExecutor(factory, registry, 3);

    assertThatThrownBy(() -> executor.execute(config, Map.of()))
        .isInstanceOf(ToolCallTurnLimitExceededException.class)
        .hasMessageContaining("3");
    assertThat(requestCount.get()).isEqualTo(3);
  }

  @Test
  void aToolInvocationErrorIsFedBackToTheModelAsAnErrorResultInsteadOfFailingTheWholeTask() throws Exception {
    responseQueue.add(toolCallResponse("call-1", "test_alwaysFails", "{}"));
    responseQueue.add(finalAnswerResponse("recovered after the tool failed", 0.5, "flagForReview"));

    ToolRegistry registry = new ToolRegistry();
    registry.register(new AlwaysThrowingTool());

    AiTaskConfig config = new AiTaskConfig(
        "Try the tool.", List.of("test/alwaysFails"), 0.8, "reviewQueue",
        "openai-compatible", "gpt-test-model", baseUrl(), "FAKE_KEY", "");
    LlmClientFactory factory = new LlmClientFactory(Map.of("FAKE_KEY", "sk-fake")::get, HttpClient.newHttpClient());
    LlmBackedAiTaskExecutor executor = new LlmBackedAiTaskExecutor(factory, registry, 8);

    AiTaskResult result = executor.execute(config, Map.of());

    assertThat(result.output()).isEqualTo("recovered after the tool failed");
    assertThat(requestCount.get()).isEqualTo(2);

    JsonNode secondRequest = MAPPER.readTree(capturedRequestBodies.get(1));
    String toolResultContent = secondRequest.path("messages").get(3).path("content").asText();
    assertThat(toolResultContent).contains("this tool always fails");
  }

}
