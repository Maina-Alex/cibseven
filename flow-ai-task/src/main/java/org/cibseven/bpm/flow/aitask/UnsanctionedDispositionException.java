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

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * Thrown by {@link AiTaskBehavior} when an {@link AiTaskExecutor} (including the real
 * LLM-backed one) returns a {@code recommendedDisposition} outside {@link AiTaskDisposition}'s
 * sanctioned values — fails loudly rather than silently clamping or coercing an unrecognized
 * value into the process.
 */
public class UnsanctionedDispositionException extends RuntimeException {

  public UnsanctionedDispositionException(String actualDisposition) {
    super("AiTaskExecutor returned recommendedDisposition '" + actualDisposition
        + "', which is not one of the sanctioned values: "
        + Arrays.stream(AiTaskDisposition.values())
            .map(AiTaskDisposition::value)
            .collect(Collectors.joining(", ")));
  }

}
