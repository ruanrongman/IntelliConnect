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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.utils.Constants;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.config.DashScopeEndpointConfig;
import top.rslly.iot.utility.ai.ModelMessage;
import top.rslly.iot.utility.ai.ModelMessageRole;
import top.rslly.iot.utility.ai.llm.DeepSeek;
import top.rslly.iot.utility.ai.voice.ASR.Audio2Text;
import top.rslly.iot.utility.ai.voice.ASR.DashScopeShortAsrService;
import top.rslly.iot.utility.ai.voice.TTS.Text2audio;

class LocalAiMockServerTest {

  private LocalAiMockServer mockServer;
  private String originalHttpUrl;
  private String originalWsUrl;
  private Object originalTtsParam;

  @BeforeEach
  void setUp() throws Exception {
    originalHttpUrl = Constants.baseHttpApiUrl;
    originalWsUrl = Constants.baseWebsocketApiUrl;
    originalTtsParam = ReflectionTestUtils.getField(Text2audio.class, "param");

    LocalAiMockServer.Config cfg = new LocalAiMockServer.Config(
        "127.0.0.1", 0, 5, 2, 5, 5, 2, 360, 0.0,
        "こんにちは、テストです。",
        "はい、ローカルモック応答です。テスト成功！");
    mockServer = new LocalAiMockServer(cfg);
    mockServer.start();

    DashScopeEndpointConfig endpointConfig = new DashScopeEndpointConfig();
    ReflectionTestUtils.setField(endpointConfig, "sdkBaseUrl", mockServer.baseHttpUrl());
    endpointConfig.apply();
  }

  @AfterEach
  void tearDown() {
    Constants.baseHttpApiUrl = originalHttpUrl;
    Constants.baseWebsocketApiUrl = originalWsUrl;
    ReflectionTestUtils.setField(Text2audio.class, "param", originalTtsParam);
    if (mockServer != null) {
      mockServer.close();
    }
  }

  @Test
  @Timeout(30)
  void realClientsWorkAgainstLocalMockServer(@TempDir Path tempDir) throws Exception {
    // 1. Real DeepSeek OpenAI-compatible LLM (non-streaming)
    DeepSeek llm = new DeepSeek(mockServer.compatibleLlmBaseUrl(), "mock-llm", "mock-key");
    String llmReply = llm.commonChat("hello",
        List.of(new ModelMessage(ModelMessageRole.USER.value(), "hello")), false);
    assertTrue(llmReply.contains("ローカルモック応答"), "Unexpected LLM reply: " + llmReply);

    // 2. Real DashScopeShortAsrService (HTTP short ASR)
    Path pcmFile = tempDir.resolve("sample.pcm");
    Files.write(pcmFile, new byte[3200]);
    DashScopeShortAsrService shortAsr = new DashScopeShortAsrService();
    shortAsr.setApiKey("mock-key");
    String shortTranscript = shortAsr.getTextRealtime(pcmFile.toFile(), 16000, "pcm");
    assertEquals("こんにちは、テストです。", shortTranscript);

    // 3. Real Audio2Text streaming ASR (DashScope WebSocket)
    Audio2Text streamAsr = new Audio2Text();
    streamAsr.setApiKey("mock-key");
    try {
      var session = streamAsr.startStreaming("mock-stream-test");
      assertTrue(session.sendPcm(new byte[1920]));
      String streamTranscript = session.finish().get(10, TimeUnit.SECONDS);
      assertEquals("こんにちは、テストです。", streamTranscript);
    } finally {
      streamAsr.shutdownStreamingSessions();
    }

    // 4. Real Text2audio CosyVoice WebSocket TTS + Qwen-Audio 3.1 HTTP TTS
    Text2audio tts = new Text2audio();
    tts.setApiKey("mock-key");
    tts.setDashscopeMaxConcurrent(4);
    tts.setReadTimeoutSeconds(15);

    AtomicInteger cosyPackets = new AtomicInteger();
    boolean cosyOk = tts.streamTextAudio("mock-cosy", "你好", 1.0f, 1.0f,
        "cosy_v3_flash_longxiaochun_v3", 16000, 60, packet -> {
          if (packet.length > 0) {
            cosyPackets.incrementAndGet();
          }
        });
    assertTrue(cosyOk, "CosyVoice WebSocket mock TTS failed");
    assertTrue(cosyPackets.get() > 0, "Expected CosyVoice Opus packets");

    AtomicInteger qwenPackets = new AtomicInteger();
    boolean qwenOk = tts.streamTextAudio("mock-qwen", "こんにちは", 1.0f, 1.0f,
        "qwen-audio-3.1-tts-flash-nagi_ja", 16000, 60, packet -> {
          if (packet.length > 0) {
            qwenPackets.incrementAndGet();
          }
        });
    assertTrue(qwenOk, "Qwen-Audio 3.1 HTTP mock TTS failed");
    assertTrue(qwenPackets.get() > 0, "Expected Qwen-Audio Opus packets");

    assertFalse(mockServer.getStats().llmRequests.get() == 0);
    assertEquals(1, mockServer.getStats().asrShortRequests.get());
    assertEquals(1, mockServer.getStats().asrStreamRequests.get());
    assertEquals(1, mockServer.getStats().ttsWsRequests.get());
    assertEquals(1, mockServer.getStats().ttsHttpRequests.get());
  }
}
