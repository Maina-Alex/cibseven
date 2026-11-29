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

import java.net.http.HttpClient;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;

import org.cibseven.bpm.flow.aitask.AiTaskConfig;

/**
 * Resolves which {@link LlmClient} to use for one specific AI Task execution, from that task's
 * own {@link AiTaskConfig} — provider/model/endpoint/credential are authored per-task in the
 * deployed BPMN (see {@code AiTaskConfig}'s javadoc), not read from one app-wide client built
 * once at startup, so two AI Tasks in the same deployment may use two different providers.
 *
 * <p>The credential lookup is injected ({@code environment}, defaulting to {@link System#getenv(String)})
 * rather than hardcoded, so tests can resolve a fake task's {@code llmCredentialEnvVar} against
 * an in-memory map instead of needing a real OS environment variable set.
 */
public class LlmClientFactory {

  static final List<String> SUPPORTED_PROVIDERS = List.of("openai-compatible", "anthropic");

  private static final String DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1";
  private static final String DEFAULT_ANTHROPIC_BASE_URL = "https://api.anthropic.com";

  private final UnaryOperator<String> environment;
  private final HttpClient httpClient;

  public LlmClientFactory() {
    this(System::getenv, HttpClient.newHttpClient());
  }

  public LlmClientFactory(UnaryOperator<String> environment, HttpClient httpClient) {
    this.environment = environment;
    this.httpClient = httpClient;
  }

  public LlmClient forTask(AiTaskConfig config) {
    String apiKey = resolveCredential(config.llmCredentialEnvVar());
    String provider = config.llmProvider() == null ? "" : config.llmProvider().toLowerCase(Locale.ROOT).trim();

    return switch (provider) {
      case "openai-compatible" -> new OpenAiCompatibleLlmClient(
          blankToDefault(config.llmEndpoint(), DEFAULT_OPENAI_BASE_URL), apiKey, httpClient);
      case "anthropic" -> new AnthropicLlmClient(
          blankToDefault(config.llmEndpoint(), DEFAULT_ANTHROPIC_BASE_URL), apiKey, httpClient);
      default -> throw new UnsupportedLlmProviderException(config.llmProvider());
    };
  }

  private String resolveCredential(String envVarName) {
    if (envVarName == null || envVarName.isBlank()) {
      throw new MissingLlmCredentialException(envVarName);
    }
    String value = environment.apply(envVarName);
    if (value == null || value.isBlank()) {
      throw new MissingLlmCredentialException(envVarName);
    }
    return value;
  }

  private static String blankToDefault(String value, String defaultValue) {
    return (value == null || value.isBlank()) ? defaultValue : value;
  }

}
