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


import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import top.rslly.iot.services.agent.ProductRoleServiceImpl;
import top.rslly.iot.services.agent.ProductVoiceDiyServiceImpl;
import top.rslly.iot.utility.smartVoice.XiaoZhiWebsocket;

import jakarta.websocket.Session;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

@Component
public class TtsServiceFactory {
  @Autowired
  private TtsService text2audio;
  @Autowired
  private EdgeTTs edgeTTs;
  @Autowired
  private MiniMaxTtsService miniMaxTtsService;
  @Autowired
  private ProductRoleServiceImpl productRoleService;
  @Autowired
  private ProductVoiceDiyServiceImpl productVoiceDiyService;

  public TtsService getTtsService(String type) {
    if (type.equals("edge")) {
      return edgeTTs;
    } else if (type.equals("minimax")) {
      return miniMaxTtsService;
    }
    return text2audio;
  }

  public String getCacheFingerprint(int productId) {
    TtsOptions options = resolveTtsOptions(productId);
    String voiceFingerprint = "dashscope".equals(options.provider)
        ? Text2audio.resolveVoiceFingerprint(options.voice)
        : options.voice;
    return options.provider + "|" + voiceFingerprint + "|" + options.pitch + "|" + options.speed;
  }

  @Deprecated
  public void websocketAudioSync(String text, Session session, String chatId, int productId,
      long generation) {
    if (session == null || !session.isOpen()
        || !XiaoZhiWebsocket.isCurrentGeneration(chatId, generation)) {
      return;
    }
    TtsOptions options = resolveTtsOptions(productId);
    TtsService ttsService = getTtsService(options.provider);
    ttsService.websocketAudioSync(text, options.pitch, options.speed, session, chatId,
        options.voice, generation);
  }

  public List<byte[]> getTextAudio(String chatId, String text, int productId) {
    TtsOptions options = resolveTtsOptions(productId);
    TtsService ttsService = getTtsService(options.provider);
    return ttsService.getTextAudio(chatId, text, options.pitch, options.speed, options.voice);
  }

  public boolean streamTextAudio(String chatId, String text, int productId,
      Consumer<byte[]> onChunk) {
    TtsOptions options = resolveTtsOptions(productId);
    TtsService ttsService = getTtsService(options.provider);
    return ttsService.streamTextAudio(chatId, text, options.pitch, options.speed, options.voice,
        onChunk);
  }

  public boolean streamTextAudio(String chatId, String text, int productId,
      BooleanSupplier isActive, Consumer<byte[]> onChunk) {
    if (!isActive.getAsBoolean()) {
      return false;
    }
    TtsOptions options = resolveTtsOptions(productId);
    if (!isActive.getAsBoolean()) {
      return false;
    }
    return getTtsService(options.provider).streamTextAudio(chatId, text, options.pitch,
        options.speed, options.voice, isActive, onChunk);
  }

  public boolean streamTextAudio(String chatId, String text, int productId, int sampleRate,
      int frameDurationMs, Consumer<byte[]> onChunk) {
    TtsOptions options = resolveTtsOptions(productId);
    return getTtsService(options.provider).streamTextAudio(chatId, text, options.pitch,
        options.speed, options.voice, sampleRate, frameDurationMs, onChunk);
  }

  private TtsOptions resolveTtsOptions(int productId) {
    String provider = "dashscope";
    // 语音音调 (0.5-2.0)
    float pitch = 1.0f;

    // 语音语速 (0.5-2.0)
    float speed = 1.0f;
    String voice = null;
    try {
      var roles = productRoleService.findAllByProductId(productId);
      if (!roles.isEmpty() && roles.get(0).getVoice() != null) {
        voice = roles.get(0).getVoice();
        if (voice.startsWith("edge-")) {
          provider = "edge";
          voice = voice.substring(5);
        } else if (voice.startsWith("minimax-")) {
          provider = "minimax";
          voice = voice.substring(8);
        }
      }
      var voiceDiyEntityList = productVoiceDiyService.findAllByProductId(productId);
      if (!voiceDiyEntityList.isEmpty()) {
        pitch = Float.parseFloat(voiceDiyEntityList.get(0).getPitch());
        speed = Float.parseFloat(voiceDiyEntityList.get(0).getSpeed());
      }
    } catch (Exception ignored) {
    }
    return new TtsOptions(provider, voice, pitch, speed);
  }

  private record TtsOptions(String provider, String voice, float pitch, float speed) {}
}
