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
 * Thrown when an AI Task's {@code llmCredentialEnvVar} resolves to a value that isn't a real
 * {@code accessKeyId:secretAccessKey} pair — see {@link BedrockCredentials}. Fails loudly rather
 * than sending a malformed or empty credential to AWS and getting back an opaque signing error.
 */
public class MalformedBedrockCredentialException extends RuntimeException {

  public MalformedBedrockCredentialException(String llmCredentialEnvVar) {
    super("Environment variable '" + llmCredentialEnvVar + "' named by this Bedrock AI Task's "
        + "llmCredentialEnvVar must hold 'accessKeyId:secretAccessKey', with both parts non-blank.");
  }

}
