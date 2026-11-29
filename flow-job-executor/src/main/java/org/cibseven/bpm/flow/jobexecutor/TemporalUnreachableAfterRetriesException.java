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
package org.cibseven.bpm.flow.jobexecutor;

/**
 * Thrown by {@link ClusterSafeJobExecutor#startExecutingJobs()} when Temporal is still
 * unreachable after exhausting a bounded number of retry/backoff attempts.
 *
 * <p>Deliberately a distinct type from {@code UnsafeIdGeneratorForClusterModeException} (the
 * cluster-mode ID-generator safety check, which stays instant fail-fast with no retry - it guards
 * a permanent misconfiguration, never a transient condition): this exception means "Temporal was
 * never reachable within the configured bounded window", which could be either a permanent
 * misconfiguration (wrong target/namespace) or an unusually long outage - either way, the cluster
 * mode startup tradeoff documented in docs/cib7-fork-engine-plan.md §6/§10 risk 16 (fail-fast vs.
 * bounded retry) means this is the deliberate final failure after retries were already given a
 * chance, not the first-attempt failure the original gap described.
 */
public class TemporalUnreachableAfterRetriesException extends RuntimeException {

  public TemporalUnreachableAfterRetriesException(int attempts, long totalElapsedMillis, Throwable lastFailure) {
    super("Temporal server was still unreachable after " + attempts + " attempt(s) over "
        + totalElapsedMillis + "ms of bounded retry/backoff. This can mean either a permanent "
        + "misconfiguration (wrong temporal-target/namespace) or a Temporal outage that outlasted "
        + "the configured retry window - see docs/cib7-fork-engine-plan.md §6/§10 risk 16. "
        + "Last failure: " + lastFailure, lastFailure);
  }

}
