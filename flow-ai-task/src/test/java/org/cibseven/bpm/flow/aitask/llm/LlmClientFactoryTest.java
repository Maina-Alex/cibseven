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

import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;

import org.cibseven.bpm.flow.aitask.AiTaskConfig;
import org.junit.jupiter.api.Test;

/**
 * Proves provider selection and credential resolution are per-task, not app-wide: two configs
 * naming different providers/endpoints/credential variables resolve to different client types
 * and different credentials from the same factory instance, and a task with no usable
 * credential fails loudly before any client is even constructed.
 */
class LlmClientFactoryTest {

  private static AiTaskConfig configFor(String provider, String model, String endpoint, String credentialEnvVar) {
    return configFor(provider, model, endpoint, credentialEnvVar, "");
  }

  private static AiTaskConfig configFor(
      String provider, String model, String endpoint, String credentialEnvVar, String region) {
    return new AiTaskConfig(
        "sop prompt", List.of(), 0.8, "handoverQueue", provider, model, endpoint, credentialEnvVar, region);
  }

  @Test
  void resolvesTheOpenAiCompatibleClientForThatProvider() {
    LlmClientFactory factory = new LlmClientFactory(Map.of("OPENAI_KEY", "sk-test")::get, HttpClient.newHttpClient());

    LlmClient client = factory.forTask(configFor("openai-compatible", "gpt-test", "", "OPENAI_KEY"));

    assertThat(client).isInstanceOf(OpenAiCompatibleLlmClient.class);
  }

  @Test
  void resolvesTheAnthropicClientForThatProvider() {
    LlmClientFactory factory = new LlmClientFactory(Map.of("ANTHROPIC_KEY", "sk-ant-test")::get, HttpClient.newHttpClient());

    LlmClient client = factory.forTask(configFor("anthropic", "claude-test", "", "ANTHROPIC_KEY"));

    assertThat(client).isInstanceOf(AnthropicLlmClient.class);
  }

  @Test
  void providerSelectionIsCaseInsensitiveAndTrimmed() {
    LlmClientFactory factory = new LlmClientFactory(Map.of("KEY", "value")::get, HttpClient.newHttpClient());

    LlmClient client = factory.forTask(configFor("  Anthropic  ", "claude-test", "", "KEY"));

    assertThat(client).isInstanceOf(AnthropicLlmClient.class);
  }

  @Test
  void twoDifferentTasksInTheSameFactoryResolveTwoIndependentProvidersAndCredentials() {
    LlmClientFactory factory = new LlmClientFactory(
        Map.of("OPENAI_KEY", "sk-openai", "ANTHROPIC_KEY", "sk-ant")::get, HttpClient.newHttpClient());

    LlmClient first = factory.forTask(configFor("openai-compatible", "gpt-test", "", "OPENAI_KEY"));
    LlmClient second = factory.forTask(configFor("anthropic", "claude-test", "", "ANTHROPIC_KEY"));

    assertThat(first).isInstanceOf(OpenAiCompatibleLlmClient.class);
    assertThat(second).isInstanceOf(AnthropicLlmClient.class);
  }

  @Test
  void anUnsupportedProviderNameFailsLoudly() {
    LlmClientFactory factory = new LlmClientFactory(Map.of("KEY", "value")::get, HttpClient.newHttpClient());

    assertThatThrownBy(() -> factory.forTask(configFor("azure-openai-but-not-really", "model", "", "KEY")))
        .isInstanceOf(UnsupportedLlmProviderException.class)
        .hasMessageContaining("azure-openai-but-not-really");
  }

  @Test
  void resolvesTheBedrockClientForThatProvider() {
    LlmClientFactory factory = new LlmClientFactory(
        Map.of("BEDROCK_KEY", "AKIAFAKEFAKEFAKEFAKE:fakeSecretAccessKeyFakeSecretAccessKey")::get, HttpClient.newHttpClient());

    LlmClient client = factory.forTask(configFor("bedrock", "anthropic.claude-test-model", "", "BEDROCK_KEY", "us-east-1"));

    assertThat(client).isInstanceOf(BedrockLlmClient.class);
  }

  @Test
  void aBedrockTaskWithNoRegionConfiguredFailsLoudlyBeforeBuildingAnyClient() {
    LlmClientFactory factory = new LlmClientFactory(
        Map.of("BEDROCK_KEY", "AKIAFAKEFAKEFAKEFAKE:fakeSecretAccessKeyFakeSecretAccessKey")::get, HttpClient.newHttpClient());

    assertThatThrownBy(() -> factory.forTask(configFor("bedrock", "anthropic.claude-test-model", "", "BEDROCK_KEY", "")))
        .isInstanceOf(MissingLlmRegionException.class);
  }

  @Test
  void aBedrockCredentialThatIsNotAnAccessKeySecretPairFailsLoudly() {
    LlmClientFactory factory = new LlmClientFactory(Map.of("BEDROCK_KEY", "not-a-key-secret-pair")::get, HttpClient.newHttpClient());

    assertThatThrownBy(() -> factory.forTask(configFor("bedrock", "anthropic.claude-test-model", "", "BEDROCK_KEY", "us-east-1")))
        .isInstanceOf(MalformedBedrockCredentialException.class);
  }

  @Test
  void twoBedrockTasksInTheSameFactoryResolveTwoIndependentRegionsAndCredentials() {
    LlmClientFactory factory = new LlmClientFactory(Map.of(
        "BEDROCK_KEY_ONE", "AKIAONE00000000000A:secretAccessKeyNumberOneSecretKey",
        "BEDROCK_KEY_TWO", "AKIATWO00000000000B:secretAccessKeyNumberTwoSecretKey")::get, HttpClient.newHttpClient());

    LlmClient first = factory.forTask(configFor("bedrock", "model-one", "", "BEDROCK_KEY_ONE", "us-east-1"));
    LlmClient second = factory.forTask(configFor("bedrock", "model-two", "", "BEDROCK_KEY_TWO", "eu-west-1"));

    assertThat(first).isInstanceOf(BedrockLlmClient.class);
    assertThat(second).isInstanceOf(BedrockLlmClient.class);
    assertThat(first).isNotSameAs(second);
  }

  @Test
  void aBlankCredentialEnvVarNameFailsLoudlyBeforeAnyClientIsBuilt() {
    LlmClientFactory factory = new LlmClientFactory(name -> {
      throw new AssertionError("environment should never be consulted for a blank env var name");
    }, HttpClient.newHttpClient());

    assertThatThrownBy(() -> factory.forTask(configFor("openai-compatible", "gpt-test", "", "")))
        .isInstanceOf(MissingLlmCredentialException.class);
  }

  @Test
  void anUnsetEnvironmentVariableFailsLoudlyRatherThanSendingAnUnauthenticatedRequest() {
    LlmClientFactory factory = new LlmClientFactory(name -> null, HttpClient.newHttpClient());

    assertThatThrownBy(() -> factory.forTask(configFor("openai-compatible", "gpt-test", "", "NEVER_SET")))
        .isInstanceOf(MissingLlmCredentialException.class)
        .hasMessageContaining("NEVER_SET");
  }

}
