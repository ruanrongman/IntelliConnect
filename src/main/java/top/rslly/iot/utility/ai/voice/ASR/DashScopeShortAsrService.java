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
package top.rslly.iot.utility.ai.voice.ASR;

import com.alibaba.dashscope.audio.asr.transcription.Transcription;
import com.alibaba.dashscope.audio.asr.transcription.TranscriptionParam;
import com.alibaba.dashscope.audio.asr.transcription.TranscriptionQueryParam;
import com.alibaba.dashscope.audio.asr.transcription.TranscriptionResult;
import com.alibaba.dashscope.audio.asr.transcription.TranscriptionTaskResult;
import com.alibaba.dashscope.utils.Constants;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * DashScope Qwen-Audio 3.1 短录音/扩展语种识别服务（非流式，与原有 dashscope 链路隔离）。
 */
@Component
@Slf4j
public class DashScopeShortAsrService implements AsrService {
  static final String SHORT_MODEL = "qwen-audio-3.1-asr-flash";
  static final String FILETRANS_MODEL = "qwen-audio-3.1-asr-flash-filetrans";

  private final HttpClient shortAsrClient =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  private String apiKey;
  private volatile Semaphore realtimeSemaphore = new Semaphore(20, true);
  private int dashscopeMaxConcurrent = 20;
  private long dashscopeAcquireTimeoutMs = 30000;

  @Value("${ai.dashscope-key}")
  public void setApiKey(String apiKey) {
    this.apiKey = apiKey;
  }

  @Value("${ai.asr.dashscope-max-concurrent:20}")
  public void setDashscopeMaxConcurrent(int dashscopeMaxConcurrent) {
    this.dashscopeMaxConcurrent = Math.max(1, dashscopeMaxConcurrent);
    this.realtimeSemaphore = new Semaphore(this.dashscopeMaxConcurrent, true);
  }

  @Value("${ai.asr.dashscope-acquire-timeout-ms:30000}")
  public void setDashscopeAcquireTimeoutMs(long dashscopeAcquireTimeoutMs) {
    this.dashscopeAcquireTimeoutMs = Math.max(0L, dashscopeAcquireTimeoutMs);
  }

  @Override
  public String getText(String url) {
    try {
      var param = TranscriptionParam.builder()
          .apiKey(apiKey)
          .model(FILETRANS_MODEL)
          .fileUrls(List.of(url))
          .build();
      Transcription transcription = new Transcription();
      TranscriptionResult result = transcription.asyncCall(param);
      log.debug("TaskId: {}", result.getTaskId());
      result = transcription.wait(
          TranscriptionQueryParam.FromTranscriptionParam(param, result.getTaskId()));
      List<TranscriptionTaskResult> taskResultList = result.getResults();
      if (taskResultList != null && !taskResultList.isEmpty()) {
        String transcriptionUrl = taskResultList.get(0).getTranscriptionUrl();
        HttpURLConnection connection =
            (HttpURLConnection) new URL(transcriptionUrl).openConnection();
        connection.setRequestMethod("GET");
        connection.connect();
        try (BufferedReader reader =
            new BufferedReader(new InputStreamReader(connection.getInputStream()))) {
          Gson gson = new GsonBuilder().setPrettyPrinting().create();
          String jsonStr = gson.toJson(gson.fromJson(reader, JsonObject.class));
          JSONObject jsonObject = JSON.parseObject(jsonStr);
          JSONArray transcripts =
              jsonObject == null ? null : jsonObject.getJSONArray("transcripts");
          if (transcripts == null || transcripts.isEmpty()) {
            return "语音识别失败";
          }
          String res = transcripts.getJSONObject(0).getString("text");
          log.debug("Qwen文件转写结果: {}", res);
          return res == null ? "" : res;
        }
      }
      return "语音识别失败";
    } catch (Exception e) {
      log.error("Qwen文件转写失败", e);
      return "语音识别失败";
    }
  }

  @Override
  public String getTextRealtime(File file, int sampleRate, String format) {
    if (file == null || !file.exists() || file.length() == 0) {
      return "";
    }
    boolean acquired = false;
    try {
      acquired = realtimeSemaphore.tryAcquire(dashscopeAcquireTimeoutMs, TimeUnit.MILLISECONDS);
      if (!acquired) {
        log.warn("DashScope短录音ASR本地并发闸门已满: maxConcurrent={}, acquireTimeoutMs={}, file={}",
            dashscopeMaxConcurrent, dashscopeAcquireTimeoutMs, file.getName());
        return "";
      }
      byte[] audio = Files.readAllBytes(file.toPath());
      String audioFormat = format == null ? "wav" : format.toLowerCase(Locale.ROOT);
      if ("pcm".equals(audioFormat)) {
        audio = withWavHeader(audio, sampleRate);
        audioFormat = "wav";
      }
      String encodedAudio = "data:audio/" + audioFormat + ";base64,"
          + Base64.getEncoder().encodeToString(audio);
      return transcribeShortAudio(encodedAudio, audioFormat, sampleRate);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return "";
    } catch (Exception e) {
      if (isRateLimitError(e)) {
        log.warn("DashScope短录音ASR触发上游限流: {}", e.getMessage());
      } else {
        log.error("Qwen短音频识别失败: {}", e.getMessage(), e);
      }
      return "";
    } finally {
      if (acquired) {
        realtimeSemaphore.release();
      }
    }
  }

  private String transcribeShortAudio(String audio, String format, int sampleRate)
      throws IOException, InterruptedException {
    String json = JSON.toJSONString(Map.of(
        "model", SHORT_MODEL,
        "input", Map.of("messages", List.of(Map.of(
            "role", "user", "content", List.of(Map.of("type", "input_audio",
                "input_audio", Map.of("data", audio)))))),
        "parameters", Map.of("format", format, "sample_rate", Integer.toString(sampleRate))));
    String baseUrl = Constants.baseHttpApiUrl == null
        ? "https://dashscope.aliyuncs.com/api/v1"
        : Constants.baseHttpApiUrl.replaceAll("/+$", "");
    HttpRequest request = HttpRequest.newBuilder(
        URI.create(baseUrl + "/services/aigc/multimodal-generation/generation"))
        .timeout(Duration.ofSeconds(15))
        .header("Authorization", "Bearer " + apiKey)
        .header("Content-Type", "application/json")
        .header("X-DashScope-SSE", "disable")
        .POST(HttpRequest.BodyPublishers.ofString(json))
        .build();
    HttpResponse<String> response =
        shortAsrClient.send(request, HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() != 200) {
      String body = response.body();
      String detail = body == null || body.isBlank() ? "" : ": " + body;
      throw new IOException("DashScope short ASR HTTP " + response.statusCode() + detail);
    }
    return readShortTranscript(response.body());
  }

  static boolean isRateLimitError(Exception e) {
    if (e == null || e.getMessage() == null) {
      return false;
    }
    String message = e.getMessage();
    return message.contains("HTTP 429")
        || message.contains("Throttling.RateQuota")
        || message.contains("Requests rate limit exceeded");
  }

  static String readShortTranscript(String body) {
    if (body == null || body.isBlank()) {
      return "";
    }
    JSONObject root = JSON.parseObject(body);
    JSONObject output = root == null ? null : root.getJSONObject("output");
    JSONObject sentence = output == null ? null : output.getJSONObject("sentence");
    String text = sentence == null ? null : sentence.getString("text");
    return text == null ? "" : text;
  }

  static byte[] withWavHeader(byte[] pcm, int sampleRate) {
    return ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(0x46464952).putInt(36 + pcm.length).putInt(0x45564157)
        .putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) 1)
        .putInt(sampleRate).putInt(sampleRate * 2).putShort((short) 2).putShort((short) 16)
        .putInt(0x61746164).putInt(pcm.length).put(pcm).array();
  }
}
