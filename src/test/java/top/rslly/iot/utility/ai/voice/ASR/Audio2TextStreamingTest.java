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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.alibaba.dashscope.audio.asr.recognition.RecognitionParam;
import com.alibaba.dashscope.audio.asr.recognition.RecognitionResult;
import com.alibaba.dashscope.audio.asr.recognition.timestamp.Sentence;
import com.alibaba.dashscope.common.ResultCallback;
import com.alibaba.dashscope.utils.Constants;
import com.alibaba.fastjson.JSON;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Audio2TextStreamingTest {

  @Test
  void streamingParamUsesLatestQwenAudioPcmModel() {
    Audio2Text audio2Text = new Audio2Text();
    audio2Text.setApiKey("test-key");

    RecognitionParam param = audio2Text.buildStreamingParam();

    assertEquals("qwen-audio-3.1-asr-flash-streaming", param.getModel());
    assertEquals("qwen-audio-3.0-asr-flash-streaming",
        audio2Text.buildStreamingParam(Audio2Text.FALLBACK_STREAMING_MODEL).getModel());
    assertEquals("pcm", param.getFormat());
    assertEquals(16000, param.getSampleRate());
    assertEquals("test-key", param.getApiKey());
    assertTrue(param.getParameters().get("language_hints") == null);
  }

  @Test
  void shortAudioResponseAndPcmWavContainerAreParsed() {
    assertEquals("Xin chào.", DashScopeShortAsrService.readShortTranscript(
        "{\"output\":{\"sentence\":{\"text\":\"Xin chào.\"}}}"));
    assertEquals("", DashScopeShortAsrService.readShortTranscript("{\"output\":{}}"));
    assertEquals("",
        DashScopeShortAsrService.readShortTranscript("{\"output\":{\"sentence\":{}}}"));
    assertEquals("", DashScopeShortAsrService.readShortTranscript(""));
    assertEquals("", DashScopeShortAsrService.readShortTranscript(null));
    assertTrue(DashScopeShortAsrService.isRateLimitError(
        new IOException("DashScope short ASR HTTP 429: too many requests")));
    byte[] wav = DashScopeShortAsrService.withWavHeader(new byte[] {1, 2, 3, 4}, 16000);
    assertEquals(48, wav.length);
    assertEquals(16000, java.nio.ByteBuffer.wrap(wav).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        .getInt(24));
    assertEquals(4, java.nio.ByteBuffer.wrap(wav).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        .getInt(40));
  }

  @Test
  void shortAudioSendsWavAndReadsUnicodeTranscript(@TempDir Path directory) throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    var requestBody = new AtomicReference<String>();
    server.createContext("/api/v1/services/aigc/multimodal-generation/generation", exchange -> {
      try (exchange) {
        requestBody
            .set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        byte[] response = "{\"output\":{\"sentence\":{\"text\":\"नमस्ते।\"}}}"
            .getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
      }
    });

    String originalEndpoint = Constants.baseHttpApiUrl;
    server.start();
    try {
      Constants.baseHttpApiUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1";
      Path pcm = Files.write(directory.resolve("utterance.pcm"), new byte[] {1, 2, 3, 4});
      DashScopeShortAsrService client = new DashScopeShortAsrService();
      client.setApiKey("test-key");

      assertEquals("नमस्ते।", client.getTextRealtime(pcm.toFile(), 16000, "pcm"));
      var request = JSON.parseObject(requestBody.get());
      assertEquals("qwen-audio-3.1-asr-flash", request.getString("model"));
      var parameters = request.getJSONObject("parameters");
      assertEquals("wav", parameters.getString("format"));
      assertEquals("16000", parameters.getString("sample_rate"));
      var content = request.getJSONObject("input").getJSONArray("messages").getJSONObject(0)
          .getJSONArray("content").getJSONObject(0);
      assertTrue(content.getJSONObject("input_audio").getString("data")
          .startsWith("data:audio/wav;base64,UklGR"));
    } finally {
      Constants.baseHttpApiUrl = originalEndpoint;
      server.stop(0);
    }
  }

  @Test
  void sendsPcmInOrderAndCompletesAfterAllFinalSentences() throws Exception {
    FakeStreamingRecognizer recognizer = new FakeStreamingRecognizer();
    Audio2Text audio2Text = createClient(recognizer);
    StreamingAsrSession session = audio2Text.startStreaming("chat-round-1");
    assertTrue(recognizer.started.await(1, TimeUnit.SECONDS));

    assertTrue(session.sendPcm(new byte[] {1, 2, 3}));
    assertTrue(session.sendPcm(new byte[] {4, 5}));
    var finalResult = session.finish();
    assertTrue(recognizer.stopped.await(1, TimeUnit.SECONDS));

    recognizer.emit("临时结果", false);
    assertFalse(finalResult.isDone());
    recognizer.emit("第一句。", true);
    recognizer.emit("第二句。", true);
    assertFalse(finalResult.isDone());
    recognizer.complete();

    assertEquals("第一句。第二句。", finalResult.get(1, TimeUnit.SECONDS));
    assertEquals(2, recognizer.frames.size());
    assertArrayEquals(new byte[] {1, 2, 3}, recognizer.frames.get(0));
    assertArrayEquals(new byte[] {4, 5}, recognizer.frames.get(1));
    assertTrue(recognizer.closed.get());
  }

  @Test
  void callbackErrorFallsBackFrom31To30AndReplaysFrames() throws Exception {
    FakeStreamingRecognizer primary = new FakeStreamingRecognizer();
    FakeStreamingRecognizer fallback = new FakeStreamingRecognizer();
    Audio2Text audio2Text = createClient(primary, fallback);
    StreamingAsrSession session = audio2Text.startStreaming("chat-round-fallback");
    assertTrue(primary.started.await(1, TimeUnit.SECONDS));
    assertEquals("qwen-audio-3.1-asr-flash-streaming", primary.startedModel);

    assertTrue(session.sendPcm(new byte[] {1, 2, 3}));
    assertTrue(session.sendPcm(new byte[] {4, 5}));
    var finalResult = session.finish();
    assertTrue(primary.stopped.await(1, TimeUnit.SECONDS));

    primary.error(new IOException("3.1 unavailable"));

    assertTrue(fallback.started.await(1, TimeUnit.SECONDS));
    assertEquals("qwen-audio-3.0-asr-flash-streaming", fallback.startedModel);
    assertTrue(fallback.stopped.await(1, TimeUnit.SECONDS));
    assertEquals(2, fallback.frames.size());
    assertArrayEquals(new byte[] {1, 2, 3}, fallback.frames.get(0));
    assertArrayEquals(new byte[] {4, 5}, fallback.frames.get(1));

    fallback.emit("回退识别成功", true);
    fallback.complete();

    assertEquals("回退识别成功", finalResult.get(1, TimeUnit.SECONDS));
    assertTrue(primary.closed.get());
    assertTrue(fallback.closed.get());
  }

  @Test
  void startExceptionFallsBackFrom31To30() throws Exception {
    FakeStreamingRecognizer primary = new FakeStreamingRecognizer(true);
    FakeStreamingRecognizer fallback = new FakeStreamingRecognizer();
    Audio2Text audio2Text = createClient(primary, fallback);
    StreamingAsrSession session = audio2Text.startStreaming("chat-round-start-fallback");

    assertTrue(fallback.started.await(1, TimeUnit.SECONDS));
    assertEquals("qwen-audio-3.0-asr-flash-streaming", fallback.startedModel);
    assertTrue(session.sendPcm(new byte[] {9, 8}));
    var finalResult = session.finish();
    assertTrue(fallback.stopped.await(1, TimeUnit.SECONDS));

    fallback.emit("启动回退成功", true);
    fallback.complete();

    assertEquals("启动回退成功", finalResult.get(1, TimeUnit.SECONDS));
    assertTrue(primary.closed.get());
    assertTrue(fallback.closed.get());
  }

  @Test
  void callbackErrorFailsAndClosesSessionWhenFallbackAlsoFails() throws Exception {
    FakeStreamingRecognizer primary = new FakeStreamingRecognizer();
    FakeStreamingRecognizer fallback = new FakeStreamingRecognizer();
    Audio2Text audio2Text = createClient(primary, fallback);
    StreamingAsrSession session = audio2Text.startStreaming("chat-round-error");
    assertTrue(primary.started.await(1, TimeUnit.SECONDS));

    primary.error(new IOException("primary connection lost"));
    assertTrue(fallback.started.await(1, TimeUnit.SECONDS));
    fallback.error(new IOException("fallback connection lost"));

    ExecutionException error = assertThrows(
        ExecutionException.class, () -> session.finish().get(1, TimeUnit.SECONDS));
    assertInstanceOf(IOException.class, error.getCause());
    assertTrue(primary.closed.get());
    assertTrue(fallback.closed.get());
  }

  @Test
  void missingCompletionTimesOutAndClosesSession() throws Exception {
    FakeStreamingRecognizer recognizer = new FakeStreamingRecognizer();
    Audio2Text audio2Text = createClient(recognizer);
    audio2Text.setDashscopeStreamingFinalTimeoutMs(50);
    StreamingAsrSession session = audio2Text.startStreaming("chat-round-timeout");
    assertTrue(recognizer.started.await(1, TimeUnit.SECONDS));

    var finalResult = session.finish();
    assertTrue(recognizer.stopped.await(1, TimeUnit.SECONDS));

    ExecutionException error = assertThrows(
        ExecutionException.class, () -> finalResult.get(1, TimeUnit.SECONDS));
    assertInstanceOf(TimeoutException.class, error.getCause());
    assertTrue(recognizer.closed.get());
  }

  private Audio2Text createClient(FakeStreamingRecognizer... recognizers) {
    Audio2Text audio2Text = new Audio2Text();
    audio2Text.setApiKey("test-key");
    audio2Text.setDashscopeAcquireTimeoutMs(1000);
    audio2Text.setDashscopeStreamingFinalTimeoutMs(1000);
    var index = new java.util.concurrent.atomic.AtomicInteger(0);
    audio2Text.setStreamingRecognizerFactory(
        () -> recognizers[Math.min(index.getAndIncrement(), recognizers.length - 1)]);
    return audio2Text;
  }

  private static final class FakeStreamingRecognizer
      implements Audio2Text.StreamingRecognizer {
    private final boolean failOnStart;
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch stopped = new CountDownLatch(1);
    private final List<byte[]> frames = new CopyOnWriteArrayList<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile String startedModel;
    private volatile ResultCallback<RecognitionResult> callback;

    private FakeStreamingRecognizer() {
      this(false);
    }

    private FakeStreamingRecognizer(boolean failOnStart) {
      this.failOnStart = failOnStart;
    }

    @Override
    public void start(
        RecognitionParam param, ResultCallback<RecognitionResult> callback) {
      this.startedModel = param.getModel();
      this.callback = callback;
      if (failOnStart) {
        throw new IllegalStateException("model unavailable: " + startedModel);
      }
      started.countDown();
    }

    @Override
    public void sendAudioFrame(ByteBuffer pcmData) {
      ByteBuffer copy = pcmData.asReadOnlyBuffer();
      byte[] bytes = new byte[copy.remaining()];
      copy.get(bytes);
      frames.add(bytes);
    }

    @Override
    public void stop() {
      stopped.countDown();
    }

    @Override
    public void close() {
      closed.set(true);
    }

    private void emit(String text, boolean sentenceEnd) {
      Sentence sentence = new Sentence();
      sentence.setText(text);
      sentence.setEndTime(sentenceEnd ? 100L : null);
      RecognitionResult result = new RecognitionResult();
      result.setSentence(sentence);
      callback.onEvent(result);
    }

    private void complete() {
      callback.onComplete();
    }

    private void error(Exception error) {
      callback.onError(error);
    }
  }
}
