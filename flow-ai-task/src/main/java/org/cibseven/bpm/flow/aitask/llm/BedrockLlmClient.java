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

import org.cibseven.bpm.flow.tools.ToolDescription;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.AutoToolChoice;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseRequest;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.SpecificToolChoice;
import software.amazon.awssdk.services.bedrockruntime.model.SystemContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.Tool;
import software.amazon.awssdk.services.bedrockruntime.model.ToolChoice;
import software.amazon.awssdk.services.bedrockruntime.model.ToolConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.ToolInputSchema;
import software.amazon.awssdk.services.bedrockruntime.model.ToolResultBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ToolResultContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ToolResultStatus;
import software.amazon.awssdk.services.bedrockruntime.model.ToolSpecification;
import software.amazon.awssdk.services.bedrockruntime.model.ToolUseBlock;

/**
 * AWS Bedrock client using the real AWS SDK v2 ({@code software.amazon.awssdk:bedrockruntime})
 * — real SigV4 request signing via the SDK's own credentials/signer, nothing hand-rolled. Uses
 * Bedrock's unified <em>Converse</em> API rather than the older per-model-family
 * {@code InvokeModel} action: {@code Converse} normalizes messages and tool-calling across every
 * model family Bedrock hosts (Anthropic Claude, Amazon Nova, Meta Llama, ...) into one request/
 * response shape, so this one client works across families instead of needing a different raw
 * JSON body per family the way {@code InvokeModel} would.
 *
 * <p>Same {@code emit_result}-forced-tool structured-output trick {@link AnthropicLlmClient}
 * uses: {@code Converse}'s own {@code toolChoice} supports forcing one specific tool
 * ({@code SpecificToolChoice}), so when no real tools are offered this client forces
 * {@code emit_result}; once real tools join it, {@code toolChoice} switches to {@code auto} so
 * the model may call any of them before eventually calling {@code emit_result} to finish. As
 * with the other two clients, {@link StructuredResult} validates the required fields regardless
 * of how strictly any given model actually honors a forced tool choice. {@code
 * recommendedDisposition}'s schema property itself declares {@code enum: ["approve", "reject"]},
 * same real API-enforced constraint {@link AnthropicLlmClient} declares.
 *
 * <p>Unlike {@code OpenAiCompatibleLlmClient}/{@code AnthropicLlmClient} (a plain
 * {@code java.net.http.HttpClient} shared across every task from one {@link LlmClientFactory}),
 * a {@link BedrockRuntimeClient} bakes credentials and region into the client object itself —
 * there is no equivalent to "the same transport, a different bearer-token header per call" — so
 * {@link LlmClientFactory} builds one per task rather than sharing one across tasks with
 * different credentials/regions, same "resolved fresh per task" guarantee as the other
 * providers, just inherent to one more object instead of one fewer. {@link #close()} releases
 * that client's connection pool once this task's execution is done.
 */
public class BedrockLlmClient implements LlmClient {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final String RESULT_TOOL_NAME = "emit_result";

  private final BedrockRuntimeClient client;

  public BedrockLlmClient(BedrockRuntimeClient client) {
    this.client = client;
  }

  @Override
  public LlmTurn complete(LlmRequest request) {
    ToolNameMapping toolNames = ToolNameMapping.of(request.availableTools());

    List<Message> messages = new ArrayList<>();
    messages.add(Message.builder()
        .role(ConversationRole.USER)
        .content(ContentBlock.fromText(request.userMessage()))
        .build());
    appendPriorTurns(messages, request.priorTurns(), toolNames);

    List<Tool> tools = new ArrayList<>();
    for (ToolDescription toolDescription : request.availableTools()) {
      tools.add(Tool.builder()
          .toolSpec(ToolSpecification.builder()
              .name(toolNames.nameFor(toolDescription.path()))
              .description(toolDescription.description())
              .inputSchema(ToolInputSchema.builder()
                  .json(BedrockDocuments.fromJson(parseJson(toolDescription.inputSchema(), "tool input schema for " + toolDescription.path())))
                  .build())
              .build())
          .build());
    }
    tools.add(Tool.builder()
        .toolSpec(ToolSpecification.builder()
            .name(RESULT_TOOL_NAME)
            .description("Emit the structured result of this task.")
            .inputSchema(ToolInputSchema.builder().json(resultToolInputSchema()).build())
            .build())
        .build());

    ToolChoice toolChoice = request.availableTools().isEmpty()
        ? ToolChoice.builder().tool(SpecificToolChoice.builder().name(RESULT_TOOL_NAME).build()).build()
        : ToolChoice.builder().auto(AutoToolChoice.builder().build()).build();

    ConverseRequest converseRequest = ConverseRequest.builder()
        .modelId(request.model())
        .system(SystemContentBlock.builder().text(request.systemPrompt()).build())
        .messages(messages)
        .toolConfig(ToolConfiguration.builder().tools(tools).toolChoice(toolChoice).build())
        .build();

    ConverseResponse response;
    try {
      response = client.converse(converseRequest);
    } catch (SdkException e) {
      throw new LlmResponseParsingException("Bedrock Converse call failed", e);
    }

    Message outputMessage = response.output() == null ? null : response.output().message();
    List<ContentBlock> content = outputMessage == null ? List.of() : outputMessage.content();

    for (ContentBlock block : content) {
      ToolUseBlock toolUse = block.toolUse();
      if (toolUse != null && RESULT_TOOL_NAME.equals(toolUse.name())) {
        JsonNode structured = BedrockDocuments.toJsonNode(toolUse.input(), MAPPER);
        return LlmTurn.finalAnswer(StructuredResult.fromJson(structured, response.toString()));
      }
    }

    List<ToolCall> toolCalls = readToolCalls(content, toolNames);
    if (!toolCalls.isEmpty()) {
      return LlmTurn.requestingTools(toolCalls);
    }

    throw new LlmResponseParsingException(
        "Bedrock Converse response contains no '" + RESULT_TOOL_NAME + "' tool_use block: " + response);
  }

  @Override
  public void close() {
    client.close();
  }

  private void appendPriorTurns(List<Message> messages, List<ConversationEntry> priorTurns, ToolNameMapping toolNames) {
    for (ConversationEntry entry : priorTurns) {
      List<ContentBlock> assistantContent = new ArrayList<>();
      for (ToolCall call : entry.toolCalls()) {
        assistantContent.add(ContentBlock.fromToolUse(ToolUseBlock.builder()
            .toolUseId(call.id())
            .name(toolNames.nameFor(call.toolPath()))
            .input(BedrockDocuments.fromPlainObject(call.arguments()))
            .build()));
      }
      messages.add(Message.builder().role(ConversationRole.ASSISTANT).content(assistantContent).build());

      List<ContentBlock> userContent = new ArrayList<>();
      for (ToolCallResult result : entry.toolResults()) {
        JsonNode resultJson = parseJson(result.resultJson(), "tool result for " + result.toolPath());
        userContent.add(ContentBlock.fromToolResult(ToolResultBlock.builder()
            .toolUseId(result.toolCallId())
            .content(ToolResultContentBlock.builder().json(BedrockDocuments.fromJson(resultJson)).build())
            .status(result.isError() ? ToolResultStatus.ERROR : ToolResultStatus.SUCCESS)
            .build()));
      }
      messages.add(Message.builder().role(ConversationRole.USER).content(userContent).build());
    }
  }

  private List<ToolCall> readToolCalls(List<ContentBlock> content, ToolNameMapping toolNames) {
    List<ToolCall> calls = new ArrayList<>();
    for (ContentBlock block : content) {
      ToolUseBlock toolUse = block.toolUse();
      if (toolUse == null || RESULT_TOOL_NAME.equals(toolUse.name())) {
        continue;
      }
      calls.add(new ToolCall(toolUse.toolUseId(), toolNames.pathFor(toolUse.name()), BedrockDocuments.toArgumentsMap(toolUse.input())));
    }
    return calls;
  }

  private static Document resultToolInputSchema() {
    ObjectNode schema = MAPPER.createObjectNode();
    schema.put("type", "object");
    ObjectNode properties = schema.putObject("properties");
    properties.putObject("output").put("type", "string");
    properties.putObject("confidence").put("type", "number");
    ObjectNode recommendedDisposition = properties.putObject("recommendedDisposition");
    recommendedDisposition.put("type", "string");
    recommendedDisposition.putArray("enum").add("approve").add("reject");
    ArrayNode required = schema.putArray("required");
    required.add("output").add("confidence").add("recommendedDisposition");
    return BedrockDocuments.fromJson(schema);
  }

  private static JsonNode parseJson(String text, String what) {
    try {
      return MAPPER.readTree(text);
    } catch (Exception e) {
      throw new LlmResponseParsingException("Could not parse " + what + " as JSON: " + text, e);
    }
  }

}
