/**
 * Copyright © 2023-2030 The ruanrongman Authors
 *
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package top.rslly.iot.utility.ai.sandbox;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@EnabledIfSystemProperty(named = "sandbox.loadtest", matches = "true")
class SandboxConcurrencyLoadTest {

  @Test
  void benchmarkConcurrentSandboxCreation() throws Exception {
    String domain = System.getProperty("sandbox.domain", "192.168.49.129:8080");
    String image = System.getProperty("sandbox.image", "my-code-interpreter:v1.1.0-cjk");
    String stagesProp = System.getProperty("sandbox.stages", "2,4,8,12,16,24,32");
    List<Integer> stages = Arrays.stream(stagesProp.split(","))
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .map(Integer::parseInt)
        .toList();

    System.out.println("=== OpenSandbox Concurrent Capacity Benchmark ===");
    System.out.println("Target: http://" + domain + " | Image: " + image + " | Stages: " + stages);

    boolean printedHostInfo = false;
    for (int n : stages) {
      SandboxProperty property = new SandboxProperty();
      property.setEnabled(true);
      property.setDomain(domain);
      property.setProtocol("http");
      property.setApiKey(System.getProperty("sandbox.apiKey", "opensandbox-bench"));
      property.setUseServerProxy(
          Boolean.parseBoolean(System.getProperty("sandbox.useServerProxy", "true")));
      property.setSkipHealthCheck(false);
      property.setImage(image);
      property.setRequestTimeout(Duration.ofSeconds(90));
      property.setCommandTimeout(Duration.ofSeconds(30));
      property.setIdleTimeout(Duration.ofMinutes(10));
      property.setMaxInstances(n);
      property.setPoolEnabled(false);
      property.setPoolMaxIdle(0);

      SandboxService service = new SandboxService(property);
      List<Long> coldLatenciesMs = new CopyOnWriteArrayList<>();
      List<Long> warmLatenciesMs = new CopyOnWriteArrayList<>();
      List<String> errors = new CopyOnWriteArrayList<>();
      CountDownLatch ready = new CountDownLatch(n);
      CountDownLatch startGate = new CountDownLatch(1);
      CountDownLatch done = new CountDownLatch(n);
      List<String> hostSamples = new CopyOnWriteArrayList<>();

      long stageStart = System.nanoTime();
      try {
        for (int i = 0; i < n; i++) {
          final int idx = i + 1;
          final String chatId = "sb-bench-c" + n + "-" + idx;
          Thread.ofVirtual().name("sb-bench-" + n + "-" + idx).start(() -> {
            ready.countDown();
            try {
              startGate.await(10, TimeUnit.SECONDS);
              long t0 = System.nanoTime();
              SandboxResult cold = service.runCommand(chatId, "python3 -c \"print(1+1)\"");
              long coldMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
              if (!cold.ok() || cold.stdout() == null || !cold.stdout().contains("2")) {
                errors.add("cold[" + idx + "]: exit=" + cold.exitCode() + " out="
                    + truncate(cold.summary(), 120));
                return;
              }
              coldLatenciesMs.add(coldMs);

              long t1 = System.nanoTime();
              SandboxResult warm = service.runCommand(chatId,
                  idx == 1 ? "echo ok && nproc && free -m | sed -n '1,2p'" : "echo ok");
              long warmMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t1);
              if (!warm.ok() || warm.stdout() == null
                  || !warm.stdout().contains("ok")) {
                errors.add("warm[" + idx + "]: exit=" + warm.exitCode() + " out="
                    + truncate(warm.summary(), 120));
                return;
              }
              warmLatenciesMs.add(warmMs);
              if (idx == 1) {
                hostSamples.add(warm.stdout().trim());
              }
            } catch (Exception e) {
              errors.add("ex[" + idx + "]: " + e.getClass().getSimpleName() + ": "
                  + truncate(e.getMessage(), 120));
            } finally {
              done.countDown();
            }
          });
        }

        ready.await(15, TimeUnit.SECONDS);
        startGate.countDown();
        boolean finished = done.await(150, TimeUnit.SECONDS);
        long stageWallMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stageStart);

        int ok = warmLatenciesMs.size();
        int failed = n - ok;
        double errPct = (failed * 100.0) / n;

        long shutdownStart = System.nanoTime();
        service.shutdown();
        long shutdownMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - shutdownStart);

        System.out.printf(
            "[N=%2d] ok=%d/%d err=%.1f%% | wall=%dms | cold(p50/p95/max)=%d/%d/%dms | warm(p50/p95/max)=%d/%d/%dms | cleanup=%dms%n",
            n, ok, n, errPct, stageWallMs,
            percentile(coldLatenciesMs, 50), percentile(coldLatenciesMs, 95),
            percentile(coldLatenciesMs, 100),
            percentile(warmLatenciesMs, 50), percentile(warmLatenciesMs, 95),
            percentile(warmLatenciesMs, 100),
            shutdownMs);
        if (!printedHostInfo && !hostSamples.isEmpty()) {
          System.out.println("  Container visible resources:\n  "
              + hostSamples.get(0).replace("\n", "\n  "));
          printedHostInfo = true;
        }
        if (!errors.isEmpty()) {
          System.out.println("  Sample errors (" + errors.size() + " total):");
          errors.stream().limit(3).forEach(err -> System.out.println("    - " + err));
        }

        if (!finished || failed > 0 || percentile(coldLatenciesMs, 95) > 45_000L) {
          System.out.println("!!! BOTTLENECK / LIMIT REACHED at N=" + n
              + " (finished=" + finished + ", failed=" + failed + "). Stopping ramp-up.");
          break;
        }
        // Brief cooldown between stages so Docker finishes reclaiming containers
        Thread.sleep(3000L);
      } finally {
        service.shutdown();
      }
    }
  }

  private static long percentile(List<Long> values, int p) {
    if (values.isEmpty()) {
      return 0L;
    }
    List<Long> sorted = new ArrayList<>(values);
    Collections.sort(sorted);
    int idx = (int) Math.ceil((p / 100.0) * sorted.size()) - 1;
    idx = Math.max(0, Math.min(sorted.size() - 1, idx));
    return sorted.get(idx);
  }

  private static String truncate(String s, int max) {
    if (s == null) {
      return "null";
    }
    String clean = s.replace("\r", " ").replace("\n", " ").trim();
    return clean.length() <= max ? clean : clean.substring(0, max) + "...";
  }
}
