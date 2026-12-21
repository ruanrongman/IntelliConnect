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
package top.rslly.iot.utility.ai.voice.TTS;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import top.rslly.iot.utility.ai.voice.OpusEncoderUtils;

@Component
public final class TtsOpusConfig {
  private static final int DEFAULT_COMPLEXITY = 5;
  public static final TtsOpusConfig DEFAULT = new TtsOpusConfig(DEFAULT_COMPLEXITY);
  private final int complexity;

  public TtsOpusConfig(
      @Value("${ai.tts.opus-complexity:" + DEFAULT_COMPLEXITY + "}") int complexity) {
    if (complexity < 0 || complexity > 10) {
      throw new IllegalArgumentException("ai.tts.opus-complexity must be between 0 and 10");
    }
    this.complexity = complexity;
  }

  public int getComplexity() {
    return complexity;
  }

  OpusEncoderUtils createEncoder(int sampleRate, int frameDurationMs, int boundaryFadeMs) {
    return new OpusEncoderUtils(sampleRate, 1, frameDurationMs, boundaryFadeMs, complexity);
  }
}
