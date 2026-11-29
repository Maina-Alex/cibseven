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

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import software.amazon.awssdk.core.document.Document;

/**
 * The AWS SDK's Bedrock Converse API represents arbitrary JSON (tool input schemas, tool-call
 * arguments, tool results, the structured final-answer payload) as {@link Document}, its own
 * JSON-like value type — not as raw JSON text the way {@code OpenAiCompatibleLlmClient}/
 * {@code AnthropicLlmClient} send plain strings. This converts between {@link Document} and
 * both the plain-Java-object shape {@link BedrockLlmClient} needs for {@link ToolCall#arguments()}
 * and Jackson's {@link JsonNode}, so {@link StructuredResult} (which only knows {@code JsonNode})
 * can validate a Bedrock final answer exactly the same way it validates the other two providers'.
 */
final class BedrockDocuments {

  private BedrockDocuments() {
  }

  static Document fromJson(JsonNode node) {
    if (node == null || node.isNull()) {
      return Document.fromNull();
    }
    if (node.isBoolean()) {
      return Document.fromBoolean(node.booleanValue());
    }
    if (node.isTextual()) {
      return Document.fromString(node.textValue());
    }
    if (node.isNumber()) {
      return Document.fromNumber(node.decimalValue());
    }
    if (node.isArray()) {
      List<Document> list = new ArrayList<>();
      node.forEach(child -> list.add(fromJson(child)));
      return Document.fromList(list);
    }
    if (node.isObject()) {
      Map<String, Document> map = new LinkedHashMap<>();
      node.fields().forEachRemaining(entry -> map.put(entry.getKey(), fromJson(entry.getValue())));
      return Document.fromMap(map);
    }
    throw new LlmResponseParsingException("Unrecognized JSON node shape for a Bedrock Document: " + node);
  }

  static Document fromPlainObject(Object value) {
    if (value == null) {
      return Document.fromNull();
    }
    if (value instanceof Document document) {
      return document;
    }
    if (value instanceof Boolean bool) {
      return Document.fromBoolean(bool);
    }
    if (value instanceof String text) {
      return Document.fromString(text);
    }
    if (value instanceof BigDecimal decimal) {
      return Document.fromNumber(decimal);
    }
    if (value instanceof Number number) {
      return Document.fromNumber(BigDecimal.valueOf(number.doubleValue()));
    }
    if (value instanceof Map<?, ?> map) {
      Map<String, Document> result = new LinkedHashMap<>();
      map.forEach((key, mapValue) -> result.put(String.valueOf(key), fromPlainObject(mapValue)));
      return Document.fromMap(result);
    }
    if (value instanceof List<?> list) {
      return Document.fromList(list.stream().map(BedrockDocuments::fromPlainObject).toList());
    }
    throw new LlmResponseParsingException("Unrecognized value shape for a Bedrock Document: " + value);
  }

  static Object toPlainObject(Document document) {
    if (document == null || document.isNull()) {
      return null;
    }
    if (document.isBoolean()) {
      return document.asBoolean();
    }
    if (document.isString()) {
      return document.asString();
    }
    if (document.isNumber()) {
      return document.asNumber().doubleValue();
    }
    if (document.isList()) {
      return document.asList().stream().map(BedrockDocuments::toPlainObject).toList();
    }
    if (document.isMap()) {
      Map<String, Object> map = new LinkedHashMap<>();
      document.asMap().forEach((key, value) -> map.put(key, toPlainObject(value)));
      return map;
    }
    throw new LlmResponseParsingException("Unrecognized Bedrock Document shape: " + document);
  }

  @SuppressWarnings("unchecked")
  static Map<String, Object> toArgumentsMap(Document document) {
    Object plain = toPlainObject(document);
    if (!(plain instanceof Map)) {
      throw new LlmResponseParsingException("Expected a Bedrock tool_use input to be a JSON object, got: " + document);
    }
    return (Map<String, Object>) plain;
  }

  static JsonNode toJsonNode(Document document, ObjectMapper mapper) {
    return mapper.valueToTree(toPlainObject(document));
  }

}
