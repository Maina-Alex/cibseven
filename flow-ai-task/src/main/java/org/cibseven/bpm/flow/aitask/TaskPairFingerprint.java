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
package org.cibseven.bpm.flow.aitask;

import java.util.List;

/**
 * Identity of an AI Task's behavior-defining configuration, derived only from the
 * {@link AiTaskConfig} fields that actually change what the AI does: the SOP prompt, the
 * confidence threshold, which tools it may call, and which LLM provider/model answers it —
 * switching models changes calibration and capability just as much as changing the prompt
 * does. {@code handoverQueue}, {@code llmEndpoint}, {@code llmCredentialEnvVar}, and
 * {@code llmRegion} are deliberately excluded — they only change where a result is routed, how
 * the executor connects to the same model, or which AWS region serves it, not how the AI judges
 * or what it's allowed to do, so changing them alone should not invalidate graduation history.
 *
 * <p>Two deployed versions of the same process-definition key whose AI Task carries an equal
 * fingerprint describe the same AI behavior, so graduation analytics may pool their history
 * together; a version whose fingerprint differs describes different behavior, so its own
 * history must not be compared against (or pooled with) an earlier version's — see
 * {@link GraduationHistoryQueryService}.
 */
public record TaskPairFingerprint(
    String sopPrompt, double confidenceThreshold, List<String> toolPaths, String llmProvider, String llmModel) {

  public static TaskPairFingerprint of(AiTaskConfig config) {
    return new TaskPairFingerprint(
        config.sopPrompt(), config.confidenceThreshold(), config.toolPaths(), config.llmProvider(), config.llmModel());
  }

}
