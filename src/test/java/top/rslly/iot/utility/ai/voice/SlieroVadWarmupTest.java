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
package top.rslly.iot.utility.ai.voice;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SlieroVadWarmupTest {

  @Test
  void warmUpIsIdempotentAndMakesSubsequentInitFast() {
    assertTrue(SlieroVadListener.warmUp());
    assertTrue(SlieroVadListener.warmUp());

    long startMs = System.currentTimeMillis();
    SlieroVadListener listener = new SlieroVadListener();
    listener.init();
    try {
      long elapsedMs = System.currentTimeMillis() - startMs;
      assertTrue(listener.isReady(), "VAD listener should be ready after warmup");
      assertTrue(elapsedMs < 1000L,
          "Expected warm VAD init under 1000ms, actual=" + elapsedMs + "ms");
    } finally {
      listener.destroy();
    }
  }
}
