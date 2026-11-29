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

/**
 * AWS credentials aren't a single bearer token the way an OpenAI/Anthropic API key is — they're
 * an access key id plus a secret access key. Rather than adding a second
 * {@code AiTaskConfig} field just for Bedrock, the one env-var-name field this module already
 * has ({@code llmCredentialEnvVar}) is reused: for {@code llmProvider: bedrock}, the named
 * environment variable's value is {@code accessKeyId:secretAccessKey}, parsed here. This keeps
 * every provider's credential configuration the same shape (one secret-bearing env var named
 * per task) rather than growing a provider-specific field for each new backend.
 */
record BedrockCredentials(String accessKeyId, String secretAccessKey) {

  static BedrockCredentials parse(String envVarValue, String envVarName) {
    int separator = envVarValue.indexOf(':');
    if (separator < 0) {
      throw new MalformedBedrockCredentialException(envVarName);
    }
    String accessKeyId = envVarValue.substring(0, separator).trim();
    String secretAccessKey = envVarValue.substring(separator + 1).trim();
    if (accessKeyId.isBlank() || secretAccessKey.isBlank()) {
      throw new MalformedBedrockCredentialException(envVarName);
    }
    return new BedrockCredentials(accessKeyId, secretAccessKey);
  }

}
