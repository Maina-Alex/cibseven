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

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import org.cibseven.bpm.flow.aitask.AiTaskConfig;
import org.cibseven.bpm.flow.aitask.AiTaskResult;
import org.cibseven.bpm.flow.tools.ToolRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/**
 * Proves {@code llmProvider: bedrock} works through the FULL real path — {@link AiTaskConfig}
 * -&gt; {@link LlmClientFactory} -&gt; a real {@code BedrockRuntimeClient} -&gt;
 * {@link BedrockLlmClient} -&gt; {@link LlmBackedAiTaskExecutor}'s tool-calling loop — not
 * {@link BedrockLlmClient} tested in isolation (see {@link BedrockLlmClientTest} for that).
 * Against a local fake server via the SDK's own {@code endpointOverride}, not a live call to
 * real AWS Bedrock — no real AWS credentials exist in this environment.
 */
class LlmBackedAiTaskExecutorBedrockTest {

  private static final String MODEL_ID = "bedrock-e2e-test-model";

  private HttpServer server;
  private final Deque<String> responseQueue = new ArrayDeque<>();
  private final List<String> capturedAuthorizationHeaders = new java.util.ArrayList<>();

  @BeforeEach
  void startFakeServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/model/" + MODEL_ID + "/converse", exchange -> {
      capturedAuthorizationHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
      exchange.getRequestBody().readAllBytes();
      String response = responseQueue.poll();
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

  private AiTaskConfig configFor(List<String> toolPaths, String credentialEnvVar, String region) {
    return new AiTaskConfig("Decide the outcome.", toolPaths, 0.8, "reviewQueue",
        "bedrock", MODEL_ID, baseUrl(), credentialEnvVar, region);
  }

  @Test
  void executesAnAiTaskEndToEndThroughTheRealBedrockFactoryAndClientPath() {
    responseQueue.add("""
        {"output":{"message":{"role":"assistant","content":[
          {"toolUse":{"toolUseId":"tu1","name":"emit_result",
            "input":{"output":"looks fine","confidence":0.97,"recommendedDisposition":"approve"}}}
        ]}},"stopReason":"tool_use"}""");

    LlmClientFactory factory = new LlmClientFactory(
        Map.of("BEDROCK_E2E_KEY", "AKIAE2ETESTACCESSKEY:fakeSecretAccessKeyForE2ETest")::get, HttpClient.newHttpClient());
    LlmBackedAiTaskExecutor executor = new LlmBackedAiTaskExecutor(factory);

    AiTaskResult result = executor.execute(configFor(List.of(), "BEDROCK_E2E_KEY", "us-east-1"), Map.of("requestId", "REQ-1"));

    assertThat(result.output()).isEqualTo("looks fine");
    assertThat(result.confidence()).isEqualTo(0.97);
    assertThat(result.recommendedDisposition()).isEqualTo("approve");
    assertThat(capturedAuthorizationHeaders).hasSize(1);
    assertThat(capturedAuthorizationHeaders.get(0)).contains("AKIAE2ETESTACCESSKEY");
  }

  @Test
  void theModelCallsOneRealToolThroughBedrockThenProducesAFinalAnswer() {
    responseQueue.add("""
        {"output":{"message":{"role":"assistant","content":[
          {"toolUse":{"toolUseId":"call-1","name":"math_add","input":{"a":2,"b":3}}}
        ]}},"stopReason":"tool_use"}""");
    responseQueue.add("""
        {"output":{"message":{"role":"assistant","content":[
          {"toolUse":{"toolUseId":"tu2","name":"emit_result",
            "input":{"output":"the sum is 5","confidence":0.9,"recommendedDisposition":"approve"}}}
        ]}},"stopReason":"tool_use"}""");

    ToolRegistry registry = new ToolRegistry();
    registry.register(new AddNumbersTool());

    LlmClientFactory factory = new LlmClientFactory(
        Map.of("BEDROCK_E2E_KEY", "AKIAE2ETESTACCESSKEY:fakeSecretAccessKeyForE2ETest")::get, HttpClient.newHttpClient());
    LlmBackedAiTaskExecutor executor = new LlmBackedAiTaskExecutor(factory, registry, 8);

    AiTaskResult result = executor.execute(configFor(List.of("math/add"), "BEDROCK_E2E_KEY", "us-east-1"), Map.of());

    assertThat(result.output()).isEqualTo("the sum is 5");
    assertThat(capturedAuthorizationHeaders).hasSize(2);
  }

  @Test
  void credentialsAndRegionGenuinelyComeFromEachTasksOwnConfigNotAmbientState() {
    responseQueue.add("""
        {"output":{"message":{"role":"assistant","content":[
          {"toolUse":{"toolUseId":"tu1","name":"emit_result",
            "input":{"output":"ok","confidence":0.9,"recommendedDisposition":"approve"}}}
        ]}},"stopReason":"tool_use"}""");
    responseQueue.add("""
        {"output":{"message":{"role":"assistant","content":[
          {"toolUse":{"toolUseId":"tu2","name":"emit_result",
            "input":{"output":"ok","confidence":0.9,"recommendedDisposition":"approve"}}}
        ]}},"stopReason":"tool_use"}""");

    LlmClientFactory factory = new LlmClientFactory(Map.of(
        "BEDROCK_KEY_ONE", "AKIATASKONE000000001:secretAccessKeyForTaskOneHere",
        "BEDROCK_KEY_TWO", "AKIATASKTWO000000002:secretAccessKeyForTaskTwoHere")::get, HttpClient.newHttpClient());
    LlmBackedAiTaskExecutor executor = new LlmBackedAiTaskExecutor(factory);

    executor.execute(configFor(List.of(), "BEDROCK_KEY_ONE", "us-east-1"), Map.of());
    executor.execute(configFor(List.of(), "BEDROCK_KEY_TWO", "eu-west-1"), Map.of());

    assertThat(capturedAuthorizationHeaders).hasSize(2);
    assertThat(capturedAuthorizationHeaders.get(0)).contains("AKIATASKONE000000001").contains("us-east-1");
    assertThat(capturedAuthorizationHeaders.get(1)).contains("AKIATASKTWO000000002").contains("eu-west-1");
  }

}
