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
 * Thrown when an AI Task configures {@code llmProvider: bedrock} but leaves {@code llmRegion}
 * blank. Unlike the OpenAI-compatible/Anthropic clients (a plain HTTPS base URL), the AWS SDK's
 * Bedrock client needs a real AWS region to sign requests and resolve the service endpoint —
 * there is no safe default to fall back to, so this fails loudly before any client is built
 * rather than silently picking a region the deployer never asked for.
 */
public class MissingLlmRegionException extends RuntimeException {

  public MissingLlmRegionException() {
    super("AI Task configures llmProvider 'bedrock' but has no llmRegion set; "
        + "Bedrock requires an AWS region to sign requests and resolve the service endpoint.");
  }

}
