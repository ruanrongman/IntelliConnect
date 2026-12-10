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
package top.rslly.iot.loadtest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class XiaoZhiLoadSimulatorTest {

  @Test
  void parsesCliArgs() {
    XiaoZhiLoadSimulator.Config cfg = XiaoZhiLoadSimulator.Config.parseArgs(new String[] {
        "--base-url", "ws://127.0.0.1:8090/",
        "--product-id=12",
        "--token", "Bearer test-token",
        "--concurrency", "50",
        "--rounds", "3",
        "--mode", "auto",
        "--abort-rate", "0.25",
        "--save-audio-limit", "5"
    });

    assertEquals("ws://127.0.0.1:8090", cfg.baseUrl());
    assertEquals(12, cfg.productId());
    assertEquals("Bearer test-token", cfg.token());
    assertEquals(50, cfg.concurrency());
    assertEquals(3, cfg.rounds());
    assertEquals(XiaoZhiLoadSimulator.Mode.AUTO, cfg.mode());
    assertEquals(0.25, cfg.abortRate(), 1e-6);
    assertEquals(5, cfg.saveAudioLimit());
  }

  @Test
  void roundTripsSyntheticAudioThroughOpusAndWav(@TempDir Path tempDir) throws Exception {
    List<XiaoZhiLoadSimulator.AudioSample> samples =
        XiaoZhiLoadSimulator.loadAudioSamples(null, 16000, 60, 300);
    assertEquals(1, samples.size());
    XiaoZhiLoadSimulator.AudioSample sample = samples.get(0);
    // 1500ms + 300ms = 1800ms -> 30 frames at 60ms (exceeds server >20 frames threshold)
    assertTrue(sample.opusFrames().size() >= 25,
        "Expected >= 25 Opus frames, got " + sample.opusFrames().size());

    byte[] decodedPcm =
        XiaoZhiLoadSimulator.decodeOpusFramesToPcm(sample.opusFrames(), 16000, 60);
    assertTrue(decodedPcm.length > 0);

    byte[] wav = XiaoZhiLoadSimulator.wrapPcmAsWav(decodedPcm, 16000, 1, 16);
    Path wavFile = tempDir.resolve("sample_ja.wav");
    Files.write(wavFile, wav);

    byte[] extractedPcm = XiaoZhiLoadSimulator.readPcmFromFile(wavFile);
    assertEquals(decodedPcm.length, extractedPcm.length);

    List<XiaoZhiLoadSimulator.AudioSample> dirSamples =
        XiaoZhiLoadSimulator.loadAudioSamples(tempDir, 16000, 60, 0);
    assertEquals(1, dirSamples.size());
    assertEquals("sample_ja.wav", dirSamples.get(0).name());
    assertTrue(dirSamples.get(0).opusFrames().size() >= 25);
  }

  @Test
  void computesPercentilesAccurately() {
    List<Long> values = List.of(-1L, 10L, 20L, 30L, 40L, 50L, 60L, 70L, 80L, 90L, 100L);
    XiaoZhiLoadSimulator.PercentileStats stats = XiaoZhiLoadSimulator.computePercentiles(values);
    assertEquals(10, stats.count());
    assertEquals(10L, stats.min());
    assertEquals(50L, stats.p50());
    assertEquals(90L, stats.p90());
    assertEquals(100L, stats.p95());
    assertEquals(100L, stats.p99());
    assertEquals(100L, stats.max());
  }
}
