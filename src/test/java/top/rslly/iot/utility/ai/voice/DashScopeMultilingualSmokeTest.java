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

import com.alibaba.dashscope.utils.Constants;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.config.DashScopeEndpointConfig;
import top.rslly.iot.utility.ai.voice.ASR.Audio2Text;
import top.rslly.iot.utility.ai.voice.ASR.DashScopeShortAsrService;
import top.rslly.iot.utility.ai.voice.TTS.Text2audio;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@EnabledIfSystemProperty(named = "dashscope.voice.smoke", matches = "true")
class DashScopeMultilingualSmokeTest {
  private static final int SAMPLE_RATE = 16000;
  private static final int INPUT_FRAME_BYTES = SAMPLE_RATE * 20 / 1000 * Short.BYTES;

  @Test
  @Timeout(120)
  void transcribesRecordingAndSynthesizesTargetLanguage() throws Exception {
    String apiKey = requiredEnv("DASHSCOPE_API_KEY");
    String voice = requiredEnv("BAILIAN_SMOKE_VOICE");
    String text = requiredEnv("BAILIAN_SMOKE_TEXT");
    String expected = requiredEnv("BAILIAN_SMOKE_EXPECTED");
    Path recording = Path.of(requiredEnv("BAILIAN_SMOKE_PCM"));
    byte[] pcm = Files.readAllBytes(recording);
    assertTrue(pcm.length > 0 && pcm.length % Short.BYTES == 0, "Expected nonempty 16-bit PCM");
    assertTrue(voice.startsWith("qwen-audio-3.1-tts-flash-") && VoiceTimbre.isValidVoice(voice),
        "Expected a configured Qwen Audio 3.1 system voice");
    String mode = requiredEnv("BAILIAN_SMOKE_ASR");
    assertTrue("stream".equals(mode) || "short".equals(mode), "ASR mode must be stream or short");

    String originalHttp = Constants.baseHttpApiUrl;
    String originalWs = Constants.baseWebsocketApiUrl;
    Object originalTtsParam = ReflectionTestUtils.getField(Text2audio.class, "param");
    Audio2Text asr = new Audio2Text();
    DashScopeShortAsrService shortAsr = new DashScopeShortAsrService();
    try {
      DashScopeEndpointConfig endpoint = new DashScopeEndpointConfig();
      ReflectionTestUtils.setField(endpoint, "sdkBaseUrl",
          System.getenv("AI_DASHSCOPE_SDK_BASE_URL"));
      endpoint.apply();
      asr.setApiKey(apiKey);
      shortAsr.setApiKey(apiKey);
      String transcript = "short".equals(mode)
          ? shortAsr.getTextRealtime(recording.toFile(), SAMPLE_RATE, "pcm")
          : recognizeStreaming(asr, pcm);
      assertTrue(transcript != null && normalize(transcript).contains(normalize(expected)),
          () -> "Expected transcript to contain “" + expected + "”. Actual transcript: "
              + transcript);
      System.out.println("ASR transcript: " + transcript);

      Text2audio tts = new Text2audio();
      tts.setApiKey(apiKey);
      tts.setDashscopeMaxConcurrent(1);
      tts.setReadTimeoutSeconds(30);
      var packets = new AtomicInteger();
      assertTrue(tts.streamTextAudio("dashscope-voice-smoke", text, 1.0f, 1.0f, voice,
          SAMPLE_RATE, 60, packet -> {
            if (packet.length > 0) {
              packets.incrementAndGet();
            }
          }), "Streaming TTS failed");
      assertTrue(packets.get() > 0, "Streaming TTS produced no Opus packets");

      var mp3 = Text2audio.synthesizeAndSaveAudio(text, voice);
      byte[] audio = new byte[mp3.remaining()];
      mp3.get(audio);
      Path output = Path.of("target", "dashscope-voice-smoke", voice + ".mp3");
      Files.createDirectories(output.getParent());
      Files.write(output, audio);
      System.out.println("TTS Opus packets: " + packets + "; MP3 for listening: " + output);
    } finally {
      asr.shutdownStreamingSessions();
      Constants.baseHttpApiUrl = originalHttp;
      Constants.baseWebsocketApiUrl = originalWs;
      ReflectionTestUtils.setField(Text2audio.class, "param", originalTtsParam);
    }
  }

  private static String recognizeStreaming(Audio2Text asr, byte[] pcm) throws Exception {
    var session = asr.startStreaming("dashscope-voice-smoke");
    try {
      for (int offset = 0; offset < pcm.length; offset += INPUT_FRAME_BYTES) {
        int end = Math.min(pcm.length, offset + INPUT_FRAME_BYTES);
        if (!session.sendPcm(Arrays.copyOfRange(pcm, offset, end))) {
          return fail("Streaming ASR rejected an audio frame");
        }
        TimeUnit.MILLISECONDS.sleep(20);
      }
      return session.finish().get(30, TimeUnit.SECONDS);
    } finally {
      session.cancel();
    }
  }

  private static String normalize(String value) {
    return Normalizer.normalize(value, Normalizer.Form.NFC);
  }

  private static String requiredEnv(String name) {
    String value = System.getenv(name);
    assertFalse(value == null || value.isBlank(),
        () -> "Set " + name + " before running this test");
    return value;
  }
}
