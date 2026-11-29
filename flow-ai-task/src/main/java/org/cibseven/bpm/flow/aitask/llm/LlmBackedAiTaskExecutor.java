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

import java.util.Map;

import org.cibseven.bpm.flow.aitask.AiTaskConfig;
import org.cibseven.bpm.flow.aitask.AiTaskExecutor;
import org.cibseven.bpm.flow.aitask.AiTaskResult;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The real {@link AiTaskExecutor}: resolves which provider/model/credential to call for this
 * specific task from its own {@link AiTaskConfig} (via {@link LlmClientFactory}), sends the SOP
 * prompt plus the task's process variables as the model's input, and maps the resulting
 * {@link LlmCompletion} onto {@link AiTaskResult} — the same three fields, 1:1.
 *
 * <p>This is single-shot: one completion request per execution, no multi-turn tool-calling
 * loop. {@code AiTaskConfig#toolPaths()} already names which {@code flow-tools} paths this
 * task may use, but wiring a real agentic loop that lets the model call them mid-conversation
 * is a materially larger feature, deliberately deferred — see the plan doc for this round's
 * scope note.
 */
public class LlmBackedAiTaskExecutor implements AiTaskExecutor {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static final String FORMAT_INSTRUCTIONS = """
      Respond with a JSON object describing the result of this task, with exactly these fields:
      - "output": a string with your findings or answer.
      - "confidence": a number from 0.0 to 1.0, how confident you are in "recommendedDisposition".
      - "recommendedDisposition": the disposition you recommend for this task.
      Do not include any other fields or any text outside the JSON object.""";

  private final LlmClientFactory clientFactory;

  public LlmBackedAiTaskExecutor() {
    this(new LlmClientFactory());
  }

  public LlmBackedAiTaskExecutor(LlmClientFactory clientFactory) {
    this.clientFactory = clientFactory;
  }

  @Override
  public AiTaskResult execute(AiTaskConfig config, Map<String, Object> processVariables) {
    LlmClient client = clientFactory.forTask(config);

    String systemPrompt = config.sopPrompt() + "\n\n" + FORMAT_INSTRUCTIONS;
    String userMessage = "Process variables for this task, as JSON:\n" + toJson(processVariables);

    LlmCompletion completion = client.complete(new LlmRequest(config.llmModel(), systemPrompt, userMessage));

    return new AiTaskResult(completion.output(), completion.confidence(), completion.recommendedDisposition());
  }

  private static String toJson(Map<String, Object> processVariables) {
    try {
      return MAPPER.writeValueAsString(processVariables);
    } catch (Exception e) {
      throw new LlmResponseParsingException("Could not serialize process variables to JSON for the LLM request", e);
    }
  }

}
