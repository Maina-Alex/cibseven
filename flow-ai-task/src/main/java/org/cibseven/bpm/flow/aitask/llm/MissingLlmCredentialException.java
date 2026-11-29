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
 * Thrown when an AI Task's {@code llmCredentialEnvVar} is blank, or names an environment
 * variable that isn't actually set — fails loudly rather than silently sending an unauthenticated
 * request to a real LLM provider.
 */
public class MissingLlmCredentialException extends RuntimeException {

  public MissingLlmCredentialException(String llmCredentialEnvVar) {
    super(llmCredentialEnvVar == null || llmCredentialEnvVar.isBlank()
        ? "AI Task has no llmCredentialEnvVar configured; cannot resolve an LLM API credential."
        : "Environment variable '" + llmCredentialEnvVar + "' named by this AI Task's "
            + "llmCredentialEnvVar is not set.");
  }

}
