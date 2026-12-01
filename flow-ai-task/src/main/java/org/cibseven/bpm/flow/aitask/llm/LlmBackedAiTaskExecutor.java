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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.cibseven.bpm.flow.aitask.AiTaskConfig;
import org.cibseven.bpm.flow.aitask.AiTaskExecutor;
import org.cibseven.bpm.flow.aitask.AiTaskResult;
import org.cibseven.bpm.flow.tools.Tool;
import org.cibseven.bpm.flow.tools.ToolDescription;
import org.cibseven.bpm.flow.tools.ToolRegistry;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The real {@link AiTaskExecutor}: resolves which provider/model/credential to call for this
 * specific task from its own {@link AiTaskConfig} (via {@link LlmClientFactory}), resolves
 * {@code AiTaskConfig#toolPaths()} to real {@code flow-tools} {@link Tool}s, and runs a
 * bounded multi-turn tool-calling loop — each turn either asks the model to call one or more of
 * those tools (which this executor actually invokes, feeding the real result back as the next
 * turn's input) or produces the final {@code output}/{@code confidence}/{@code
 * recommendedDisposition} answer, mapped 1:1 onto {@link AiTaskResult}.
 *
 * <p><strong>Turn limit</strong>: bounded by {@link #maxToolCallTurns}, same "bounded attempts,
 * then fail loudly" shape as {@code flow-job-executor}'s Temporal-reachability retry — a model
 * that never stops calling tools throws {@link ToolCallTurnLimitExceededException} rather than
 * looping forever or returning a fabricated/partial result.
 *
 * <p><strong>Tool-invocation errors</strong>: if a resolved {@link Tool#invoke} call itself
 * throws, the failure is fed back to the model as an error tool-result (see
 * {@link ToolCallResult#isError()}) rather than failing the whole task outright. A single bad
 * call — wrong arguments, a transient downstream failure — often has a model-visible way to
 * recover (different arguments, a different tool), and {@link #maxToolCallTurns} already bounds
 * how long a persistently-failing tool can keep the loop going, so there's no unbounded-retry
 * risk from choosing not to fail fast here.
 *
 * <p>{@link LlmClient#close()} is always called once this task's execution finishes (success,
 * final-answer, or any thrown exception) — a no-op for the OpenAI-compatible/Anthropic clients,
 * but releases a real {@code BedrockRuntimeClient}'s connection pool for Bedrock.
 */
public class LlmBackedAiTaskExecutor implements AiTaskExecutor {

  private static final int DEFAULT_MAX_TOOL_CALL_TURNS = 8;

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static final String FORMAT_INSTRUCTIONS = """
      Respond with a JSON object describing the result of this task, with exactly these fields:
      - "output": a string with your findings or answer.
      - "confidence": a number from 0.0 to 1.0, how confident you are in "recommendedDisposition".
      - "recommendedDisposition": exactly "approve" or "reject" — no other value is allowed.
      Do not include any other fields or any text outside the JSON object.""";

  private final LlmClientFactory clientFactory;
  private final ToolRegistry toolRegistry;
  private final int maxToolCallTurns;

  public LlmBackedAiTaskExecutor() {
    this(new LlmClientFactory(), ToolRegistry.getDefault(), DEFAULT_MAX_TOOL_CALL_TURNS);
  }

  public LlmBackedAiTaskExecutor(LlmClientFactory clientFactory) {
    this(clientFactory, ToolRegistry.getDefault(), DEFAULT_MAX_TOOL_CALL_TURNS);
  }

  public LlmBackedAiTaskExecutor(LlmClientFactory clientFactory, ToolRegistry toolRegistry, int maxToolCallTurns) {
    if (maxToolCallTurns < 1) {
      throw new IllegalArgumentException("maxToolCallTurns must be at least 1, got " + maxToolCallTurns);
    }
    this.clientFactory = clientFactory;
    this.toolRegistry = toolRegistry;
    this.maxToolCallTurns = maxToolCallTurns;
  }

  @Override
  public AiTaskResult execute(AiTaskConfig config, Map<String, Object> processVariables) {
    LlmClient client = clientFactory.forTask(config);
    try {
      return executeWith(client, config, processVariables);
    } finally {
      client.close();
    }
  }

  private AiTaskResult executeWith(LlmClient client, AiTaskConfig config, Map<String, Object> processVariables) {
    List<ToolDescription> availableTools = resolveTools(config.toolPaths());

    String systemPrompt = config.sopPrompt() + "\n\n" + FORMAT_INSTRUCTIONS;
    String userMessage = "Process variables for this task, as JSON:\n" + toJson(processVariables);

    List<ConversationEntry> priorTurns = new ArrayList<>();
    for (int turn = 1; turn <= maxToolCallTurns; turn++) {
      LlmTurn result = client.complete(new LlmRequest(config.llmModel(), systemPrompt, userMessage, availableTools, priorTurns));

      if (result.isFinal()) {
        LlmCompletion completion = result.finalResult();
        return new AiTaskResult(completion.output(), completion.confidence(), completion.recommendedDisposition());
      }

      List<ToolCallResult> toolResults = new ArrayList<>();
      for (ToolCall call : result.toolCalls()) {
        toolResults.add(invokeTool(call));
      }
      priorTurns.add(new ConversationEntry(result.toolCalls(), toolResults));
    }

    throw new ToolCallTurnLimitExceededException(maxToolCallTurns);
  }

  private List<ToolDescription> resolveTools(List<String> toolPaths) {
    return toolPaths.stream()
        .map(path -> toolRegistry.resolve(path)
            .map(Tool::getDescription)
            .orElseThrow(() -> new UnresolvedToolPathException(path)))
        .toList();
  }

  private ToolCallResult invokeTool(ToolCall call) {
    Tool tool = toolRegistry.resolve(call.toolPath()).orElseThrow(() -> new UnresolvedToolPathException(call.toolPath()));
    try {
      Object result = tool.invoke(call.arguments());
      return new ToolCallResult(call.id(), call.toolPath(), toJson(result), false);
    } catch (Exception e) {
      String errorJson = toJson(Map.of("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
      return new ToolCallResult(call.id(), call.toolPath(), errorJson, true);
    }
  }

  private static String toJson(Object value) {
    try {
      return MAPPER.writeValueAsString(value);
    } catch (Exception e) {
      throw new LlmResponseParsingException("Could not serialize a value to JSON for the LLM request", e);
    }
  }

}
