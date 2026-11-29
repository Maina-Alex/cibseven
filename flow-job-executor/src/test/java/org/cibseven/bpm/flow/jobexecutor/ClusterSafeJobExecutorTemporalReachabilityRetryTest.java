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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.UUID;

import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.ProcessEngineConfiguration;
import org.cibseven.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;

/**
 * Proves docs/cib7-fork-engine-plan.md §6/§10 risk 16's bounded retry/backoff against a real
 * Temporal 1.29 server (no fake/stub Temporal client) reached through a deliberately unreliable
 * {@link SimpleTcpRelay}: closed (connection refused) for an initial window, then opened so the
 * real server becomes reachable, exactly simulating a transient blip (rolling deploy, pod
 * eviction, autoscale-out) rather than a permanent misconfiguration.
 */
class ClusterSafeJobExecutorTemporalReachabilityRetryTest {

  private ProcessEngine engine;
  private ClusterSafeJobExecutor executor;
  private WorkflowServiceStubs temporalServiceStubs;
  private SimpleTcpRelay relay;

  @AfterEach
  void tearDown() {
    if (executor != null) {
      try {
        executor.shutdown();
      } catch (RuntimeException ignored) {
        // Some tests deliberately leave the worker factory never started.
      }
    }
    if (engine != null) {
      engine.close();
    }
    if (temporalServiceStubs != null) {
      temporalServiceStubs.shutdownNow();
    }
    if (relay != null) {
      relay.stop();
    }
  }

  @Test
  void recoversWhenTemporalBecomesReachableWithinTheBoundedRetryWindow() throws Exception {
    int relayPort = freePort();
    WorkflowClient workflowClient = newWorkflowClientTargeting(relayPort);
    String taskQueue = "flow-job-executor-retry-test-" + UUID.randomUUID();

    // Short, real backoff: attempt 1 at t=0 (fails, nothing listening), sleep ~700ms, attempt 2 at
    // ~700ms (still fails, relay armed at 1200ms), sleep ~1400ms (capped at 1500ms), attempt 3 at
    // ~2100ms - relay has been armed since 1200ms, so this attempt reaches the real Temporal
    // server and succeeds. maxAttempts=6 leaves comfortable margin either side of this timing.
    executor = new ClusterSafeJobExecutor(workflowClient, taskQueue, Long.MAX_VALUE / 2, 6, 700L, 1500L);
    engine = buildEngine("retry-recovery-" + UUID.randomUUID(), executor);

    relay = new SimpleTcpRelay(relayPort, "127.0.0.1", 17234);
    relay.armAfterDelay(1200L);

    long start = System.currentTimeMillis();
    executor.start();
    long elapsedMillis = System.currentTimeMillis() - start;

    assertThat(executor.isActive()).isTrue();
    // Proves this genuinely retried rather than succeeding on the very first attempt (which would
    // be impossible anyway - nothing was listening on relayPort at t=0 - but a sanity bound on
    // elapsed time confirms the retry loop's backoff actually ran, not a coincidental fast pass).
    assertThat(elapsedMillis).isGreaterThanOrEqualTo(1200L);
  }

  @Test
  void failsLoudlyAfterExhaustingRetriesWhenTemporalIsNeverReachable() throws Exception {
    int unreachablePort = freePort(); // Nothing ever listens here in this test.
    WorkflowClient workflowClient = newWorkflowClientTargeting(unreachablePort);
    String taskQueue = "flow-job-executor-retry-test-" + UUID.randomUUID();

    // Short, bounded window so the test itself stays fast: 3 attempts, 150ms initial/max backoff.
    executor = new ClusterSafeJobExecutor(workflowClient, taskQueue, Long.MAX_VALUE / 2, 3, 150L, 150L);
    engine = buildEngine("retry-exhausted-" + UUID.randomUUID(), executor);

    assertThatThrownBy(() -> executor.start())
        .isInstanceOf(TemporalUnreachableAfterRetriesException.class)
        .hasMessageContaining("3 attempt(s)");

    assertThat(executor.isActive())
        .as("a JobExecutor that failed to start must not report itself as active")
        .isFalse();
  }

  @Test
  void aSingleConfiguredAttemptPreservesTheOriginalNoRetryBehavior() throws Exception {
    int unreachablePort = freePort();
    WorkflowClient workflowClient = newWorkflowClientTargeting(unreachablePort);
    String taskQueue = "flow-job-executor-retry-test-" + UUID.randomUUID();

    executor = new ClusterSafeJobExecutor(workflowClient, taskQueue, Long.MAX_VALUE / 2, 1, 5000L, 5000L);
    engine = buildEngine("retry-single-attempt-" + UUID.randomUUID(), executor);

    long start = System.currentTimeMillis();
    assertThatThrownBy(() -> executor.start())
        .isInstanceOf(TemporalUnreachableAfterRetriesException.class)
        .hasMessageContaining("1 attempt(s)");
    long elapsedMillis = System.currentTimeMillis() - start;

    // maxAttempts=1 must fail on the very first attempt, never sleeping for a backoff that would
    // never be used - proves this isn't just a smaller number of the same retries, it's genuinely
    // zero retries, matching every pre-existing caller/test's expectation before this change.
    assertThat(elapsedMillis).isLessThan(5000L);
  }

  private static ProcessEngine buildEngine(String dbName, ClusterSafeJobExecutor jobExecutor) {
    StandaloneInMemProcessEngineConfiguration config = new StandaloneInMemProcessEngineConfiguration();
    config.setProcessEngineName(dbName);
    config.setJdbcUrl("jdbc:h2:mem:" + dbName + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
    config.setDatabaseSchemaUpdate(ProcessEngineConfiguration.DB_SCHEMA_UPDATE_TRUE);
    config.setJobExecutorActivate(false);
    config.setJobExecutor(jobExecutor);
    config.setBpmnStacktraceVerbose(false);
    config.setDbMetricsReporterActivate(false);
    config.setTaskMetricsEnabled(false);
    config.setEnforceHistoryTimeToLive(false);
    return config.buildProcessEngine();
  }

  private WorkflowClient newWorkflowClientTargeting(int port) {
    temporalServiceStubs = WorkflowServiceStubs.newServiceStubs(
        WorkflowServiceStubsOptions.newBuilder().setTarget("127.0.0.1:" + port).build());
    return WorkflowClient.newInstance(temporalServiceStubs,
        WorkflowClientOptions.newBuilder().setNamespace("default").build());
  }

  private static int freePort() throws IOException {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }

  /**
   * A deliberately unreliable TCP relay: refuses every connection (nothing bound, genuine
   * ECONNREFUSED) until {@link #armAfterDelay(long)}'s delay elapses, then starts forwarding
   * bytes bidirectionally to a real downstream server - simulating a transient Temporal blip
   * followed by real recovery, not a mock.
   */
  private static final class SimpleTcpRelay {

    private final int listenPort;
    private final String targetHost;
    private final int targetPort;
    private volatile ServerSocket serverSocket;
    private volatile boolean stopped;
    private Thread acceptThread;

    SimpleTcpRelay(int listenPort, String targetHost, int targetPort) {
      this.listenPort = listenPort;
      this.targetHost = targetHost;
      this.targetPort = targetPort;
    }

    void armAfterDelay(long delayMillis) {
      Thread armThread = new Thread(() -> {
        try {
          Thread.sleep(delayMillis);
          serverSocket = new ServerSocket(listenPort);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          return;
        } catch (IOException e) {
          throw new IllegalStateException("Failed to arm relay on port " + listenPort, e);
        }
        acceptThread = new Thread(this::acceptLoop, "simple-tcp-relay-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
      }, "simple-tcp-relay-arm");
      armThread.setDaemon(true);
      armThread.start();
    }

    private void acceptLoop() {
      while (!stopped) {
        try {
          Socket client = serverSocket.accept();
          Socket target = new Socket(targetHost, targetPort);
          relay(client, target);
          relay(target, client);
        } catch (IOException e) {
          if (!stopped) {
            throw new IllegalStateException("Relay accept loop failed", e);
          }
        }
      }
    }

    private void relay(Socket from, Socket to) {
      Thread relayThread = new Thread(() -> {
        try (InputStream in = from.getInputStream(); OutputStream out = to.getOutputStream()) {
          byte[] buffer = new byte[8192];
          int read;
          while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
            out.flush();
          }
        } catch (IOException ignored) {
          // Connection closed - normal at test teardown or when either side hangs up.
        }
      }, "simple-tcp-relay-forward");
      relayThread.setDaemon(true);
      relayThread.start();
    }

    void stop() {
      stopped = true;
      try {
        if (serverSocket != null) {
          serverSocket.close();
        }
      } catch (IOException ignored) {
        // Best-effort cleanup.
      }
    }

  }

}
