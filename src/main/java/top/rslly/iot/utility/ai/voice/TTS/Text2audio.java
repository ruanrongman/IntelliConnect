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

import com.alibaba.dashscope.audio.tts.SpeechSynthesisResult;
import com.alibaba.dashscope.audio.ttsv2.SpeechSynthesisAudioFormat;
import com.alibaba.dashscope.audio.ttsv2.SpeechSynthesisParam;
import com.alibaba.dashscope.audio.ttsv2.SpeechSynthesizer;
import com.alibaba.dashscope.audio.http_tts.HttpSpeechSynthesisParam;
import com.alibaba.dashscope.audio.http_tts.HttpSpeechSynthesisResult;
import com.alibaba.dashscope.audio.http_tts.HttpSpeechSynthesizer;
import com.alibaba.dashscope.common.ResultCallback;
import com.alibaba.dashscope.protocol.ConnectionConfigurations;
import com.alibaba.dashscope.protocol.ConnectionOptions;
import com.alibaba.dashscope.utils.Constants;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import top.rslly.iot.services.agent.ProductRoleServiceImpl;
import top.rslly.iot.utility.ai.voice.AudioFrameDuration;
import top.rslly.iot.utility.ai.voice.OpusEncoderUtils;
import top.rslly.iot.utility.ai.voice.VoiceTimbre;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

@Component
@Slf4j
public class Text2audio implements TtsService {
  private static final String QWEN_MODEL = "qwen-audio-3.1-tts-flash";
  private static final long CANCELLATION_CHECK_INTERVAL_MS = 100L;
  private static final Set<String> QWEN_LANGUAGE_HINTS =
      Set.of("zh", "en", "fr", "de", "ja", "ko", "ru", "pt", "th", "id", "vi", "es", "it", "ms",
          "ar");

  // Filled from the DashScope API key, and copied when each request is created.
  private static SpeechSynthesisParam param;
  // Created from the connection pool and timeout settings during application startup.
  private static volatile ConnectionOptions connectionOptions;
  // Initialized alongside the permit count supplied in application.yaml.
  private volatile Semaphore ttsSemaphore;
  private int dashscopeMaxConcurrent;
  private long dashscopeAcquireTimeoutMs;
  private int connectionPoolSize;
  private int maximumAsyncRequests;
  private int maximumAsyncRequestsPerHost;
  private long connectTimeoutSeconds;
  private long writeTimeoutSeconds;
  private long readTimeoutSeconds;
  private int boundaryFadeMs;
  @Autowired
  private TtsOpusConfig opusConfig = TtsOpusConfig.DEFAULT;
  @Autowired
  private ProductRoleServiceImpl productRoleService;

  static class ReactCallback extends ResultCallback<SpeechSynthesisResult> {
    private final CountDownLatch latch = new CountDownLatch(1);
    private final Consumer<byte[]> onChunk;
    private final OpusEncoderUtils encoder;
    private final AtomicBoolean terminal = new AtomicBoolean();
    private volatile boolean emitted;
    private volatile boolean failed;
    private volatile boolean cancelled;

    ReactCallback(String chatId, Consumer<byte[]> onChunk) {
      this(AudioFrameDuration.resolveOutboundSampleRate(chatId),
          AudioFrameDuration.resolveOutboundFrameDurationMs(chatId), onChunk);
    }

    ReactCallback(int sampleRate, int frameDurationMs, Consumer<byte[]> onChunk) {
      this(TtsOpusConfig.DEFAULT.createEncoder(sampleRate, frameDurationMs, 0), onChunk);
    }

    ReactCallback(OpusEncoderUtils encoder, Consumer<byte[]> onChunk) {
      this.onChunk = onChunk;
      this.encoder = encoder;
    }

    @Override
    public synchronized void onEvent(SpeechSynthesisResult message) {
      if (terminal.get() || failed || message.getAudioFrame() == null) {
        return;
      }
      acceptPcm(readAllBytes(message.getAudioFrame()));
    }

    synchronized void acceptPcm(byte[] pcmData) {
      if (terminal.get() || failed || pcmData == null || pcmData.length == 0) {
        return;
      }
      try {
        emitPackets(encoder.encodePcmToOpus(pcmData, false));
      } catch (CancellationException e) {
        cancel();
      } catch (Exception e) {
        failed = true;
        log.error("PCM processing error: {}", e.getMessage(), e);
      }
    }

    @Override
    public synchronized void onComplete() {
      if (!terminal.compareAndSet(false, true)) {
        return;
      }
      log.debug("synthesis onComplete!");
      try {
        if (!failed) {
          emitPackets(encoder.encodePcmToOpus(new byte[0], true));
        }
      } catch (CancellationException e) {
        cancelled = true;
      } catch (Exception e) {
        failed = true;
        log.error("PCM processing error: {}", e.getMessage(), e);
      } finally {
        latch.countDown();
      }
    }

    @Override
    public synchronized void onError(Exception e) {
      if (!terminal.compareAndSet(false, true)) {
        return;
      }
      log.debug("synthesis onError!");
      failed = true;
      latch.countDown();
      log.error("TTS合成失败: {}", e.getMessage());
    }

    synchronized void cancel() {
      if (terminal.compareAndSet(false, true)) {
        cancelled = true;
        latch.countDown();
      }
    }

    public void waitForComplete() throws InterruptedException {
      latch.await();
    }

    boolean hasAudio() {
      return emitted && !failed && !cancelled;
    }

    private void emitPackets(List<byte[]> packets) {
      for (byte[] packet : packets) {
        if (packet == null || packet.length == 0) {
          continue;
        }
        onChunk.accept(packet);
        emitted = true;
      }
    }

    private byte[] readAllBytes(ByteBuffer buffer) {
      ByteBuffer duplicate = buffer.asReadOnlyBuffer();
      byte[] data = new byte[duplicate.remaining()];
      duplicate.get(data);
      return data;
    }
  }

  @Value("${ai.dashscope-key}")
  public void setApiKey(String apiKey) {
    ResolvedVoice defaultVoice = resolveVoice(null);
    // 填写自己的api key
    param =
        SpeechSynthesisParam.builder()
            // 若没有将API Key配置到环境变量中，需将下面这行代码注释放开，并将apiKey替换为自己的API Key
            .apiKey(apiKey)
            .model(defaultVoice.model())
            .format(SpeechSynthesisAudioFormat.PCM_16000HZ_MONO_16BIT)
            .voice(defaultVoice.voice())
            .build();
  }

  @Value("${ai.tts.dashscope-max-concurrent}")
  public void setDashscopeMaxConcurrent(int dashscopeMaxConcurrent) {
    this.dashscopeMaxConcurrent = Math.max(1, dashscopeMaxConcurrent);
    this.ttsSemaphore = new Semaphore(this.dashscopeMaxConcurrent, true);
  }

  @Value("${ai.tts.dashscope-acquire-timeout-ms}")
  public void setDashscopeAcquireTimeoutMs(long dashscopeAcquireTimeoutMs) {
    this.dashscopeAcquireTimeoutMs = Math.max(0L, dashscopeAcquireTimeoutMs);
  }

  @Value("${ai.tts.dashscope-connection-pool-size}")
  public void setConnectionPoolSize(int connectionPoolSize) {
    this.connectionPoolSize = Math.max(1, connectionPoolSize);
  }

  @Value("${ai.tts.dashscope-max-async-requests}")
  public void setMaximumAsyncRequests(int maximumAsyncRequests) {
    this.maximumAsyncRequests = Math.max(1, maximumAsyncRequests);
  }

  @Value("${ai.tts.dashscope-max-async-requests-per-host}")
  public void setMaximumAsyncRequestsPerHost(int maximumAsyncRequestsPerHost) {
    this.maximumAsyncRequestsPerHost = Math.max(1, maximumAsyncRequestsPerHost);
  }

  @Value("${ai.tts.dashscope-connect-timeout-seconds}")
  public void setConnectTimeoutSeconds(long connectTimeoutSeconds) {
    this.connectTimeoutSeconds = Math.max(1L, connectTimeoutSeconds);
  }

  @Value("${ai.tts.dashscope-write-timeout-seconds}")
  public void setWriteTimeoutSeconds(long writeTimeoutSeconds) {
    this.writeTimeoutSeconds = Math.max(1L, writeTimeoutSeconds);
  }

  @Value("${ai.tts.dashscope-read-timeout-seconds}")
  public void setReadTimeoutSeconds(long readTimeoutSeconds) {
    this.readTimeoutSeconds = Math.max(1L, readTimeoutSeconds);
  }

  @Value("${ai.tts.boundary-fade-ms}")
  public void setBoundaryFadeMs(int boundaryFadeMs) {
    this.boundaryFadeMs = Math.max(0, boundaryFadeMs);
  }

  @PostConstruct
  public void configureDashScopeConnectionPool() {
    Constants.connectionConfigurations = ConnectionConfigurations.builder()
        .connectionPoolSize(connectionPoolSize)
        .maximumAsyncRequests(maximumAsyncRequests)
        .maximumAsyncRequestsPerHost(maximumAsyncRequestsPerHost)
        .connectTimeout(Duration.ofSeconds(connectTimeoutSeconds))
        .writeTimeout(Duration.ofSeconds(writeTimeoutSeconds))
        .readTimeout(Duration.ofSeconds(readTimeoutSeconds))
        .build();
    connectionOptions = ConnectionOptions.builder()
        .connectTimeout(Duration.ofSeconds(connectTimeoutSeconds))
        .writeTimeout(Duration.ofSeconds(writeTimeoutSeconds))
        .readTimeout(Duration.ofSeconds(readTimeoutSeconds))
        .build();
    log.info(
        "DashScope TTS连接池配置: poolSize={}, maxRequests={}, maxRequestsPerHost={}, "
            + "connectTimeout={}s, writeTimeout={}s, readTimeout={}s, localMaxConcurrent={}, "
            + "localAcquireTimeoutMs={}",
        connectionPoolSize, maximumAsyncRequests, maximumAsyncRequestsPerHost,
        connectTimeoutSeconds, writeTimeoutSeconds, readTimeoutSeconds, dashscopeMaxConcurrent,
        dashscopeAcquireTimeoutMs);
  }

  public static ByteBuffer synthesizeAndSaveAudio(String text) {
    return synthesizeAndSaveAudio(text, null);
  }

  public static ByteBuffer synthesizeAndSaveAudio(String text, String voice) {
    if (isQwenVoice(voice)) {
      HttpSpeechSynthesisParam request = qwenRequest(text, voice)
          .format("mp3")
          .sampleRate(16000)
          .build();
      ByteBuffer audio;
      try {
        audio = new HttpSpeechSynthesizer().callAndReturnAudio(request);
      } catch (com.alibaba.dashscope.exception.NoApiKeyException
          | com.alibaba.dashscope.exception.InputRequiredException e) {
        throw new IllegalStateException("Qwen-Audio TTS request failed", e);
      }
      if (audio == null || !audio.hasRemaining()) {
        throw new IllegalStateException("Qwen-Audio TTS returned empty audio");
      }
      return audio;
    }
    ResolvedVoice resolvedVoice = resolveVoice(voice);
    SpeechSynthesisParam localParam = SpeechSynthesisParam.builder()
        .apiKey(param.getApiKey())
        .model(resolvedVoice.model())
        .format(SpeechSynthesisAudioFormat.MP3_16000HZ_MONO_128KBPS)
        .voice(resolvedVoice.voice())
        .build();
    SpeechSynthesizer synthesizer = new SpeechSynthesizer(localParam, null, null,
        connectionOptions);
    ByteBuffer audio = synthesizer.call(text);
    log.debug("requestId{}", synthesizer.getLastRequestId());
    // log.info(Arrays.toString(audio.array()));
    return audio;
  }

  private static SpeechSynthesisAudioFormat getPcmFormat(int sampleRate) {
    return switch (sampleRate) {
      case 24000 -> SpeechSynthesisAudioFormat.PCM_24000HZ_MONO_16BIT;
      case 48000 -> SpeechSynthesisAudioFormat.PCM_48000HZ_MONO_16BIT;
      default -> SpeechSynthesisAudioFormat.PCM_16000HZ_MONO_16BIT;
    };
  }

  @Async("taskExecutor")
  public void asyncSynthesizeAndSaveAudio(String text, String chatId) {
    asyncSynthesizeAndSaveAudio(text, chatId, null);
  }

  @Async("taskExecutor")
  @Override
  public void asyncSynthesizeAndSaveAudio(String text, String chatId, String voice) {
    if (isQwenVoice(voice)) {
      streamQwenAudio(chatId, text, 1.0f, 1.0f, voice,
          AudioFrameDuration.resolveOutboundSampleRate(chatId),
          AudioFrameDuration.resolveOutboundFrameDurationMs(chatId), ignored -> {
          });
      return;
    }
    ReactCallback callback = new ReactCallback(opusConfig.createEncoder(
        AudioFrameDuration.resolveOutboundSampleRate(chatId),
        AudioFrameDuration.resolveOutboundFrameDurationMs(chatId), boundaryFadeMs), ignored -> {
        });
    ResolvedVoice resolvedVoice = resolveVoice(voice);
    SpeechSynthesisParam localParam = SpeechSynthesisParam.builder()
        .apiKey(param.getApiKey())
        .model(resolvedVoice.model())
        .format(param.getFormat())
        .voice(resolvedVoice.voice())
        .build();
    SpeechSynthesizer synthesizer = new SpeechSynthesizer(localParam, callback, null,
        connectionOptions);
    synthesizer.call(text);
  }

  @Override
  public List<byte[]> getTextAudio(String chatId, String text, Float pitch, Float speed,
      String voice) {
    return getTextAudio(chatId, text, pitch, speed, voice,
        AudioFrameDuration.resolveOutboundSampleRate(chatId),
        AudioFrameDuration.resolveOutboundFrameDurationMs(chatId));
  }

  @Override
  public List<byte[]> getTextAudio(String chatId, String text, Float pitch, Float speed,
      String voice, int sampleRate, int frameDurationMs) {
    List<byte[]> audioFrames = new ArrayList<>();
    boolean success =
        streamTextAudio(chatId, text, pitch, speed, voice, sampleRate, frameDurationMs,
            audioFrames::add);
    if (!success) {
      return null;
    }
    audioFrames.add(AUDIO_EOS);
    return audioFrames;
  }

  @Override
  public boolean streamTextAudio(String chatId, String text, Float pitch, Float speed,
      String voice, Consumer<byte[]> onChunk) {
    return streamTextAudio(chatId, text, pitch, speed, voice, () -> true, onChunk);
  }

  @Override
  public boolean streamTextAudio(String chatId, String text, Float pitch, Float speed,
      String voice, BooleanSupplier isActive, Consumer<byte[]> onChunk) {
    return streamTextAudio(chatId, text, pitch, speed, voice,
        AudioFrameDuration.resolveOutboundSampleRate(chatId),
        AudioFrameDuration.resolveOutboundFrameDurationMs(chatId), isActive, onChunk);
  }

  @Override
  public boolean streamTextAudio(String chatId, String text, Float pitch, Float speed,
      String voice, int sampleRate, int frameDurationMs, Consumer<byte[]> onChunk) {
    return streamTextAudio(chatId, text, pitch, speed, voice, sampleRate, frameDurationMs,
        () -> true, onChunk);
  }

  private boolean streamTextAudio(String chatId, String text, Float pitch, Float speed,
      String voice, int sampleRate, int frameDurationMs, BooleanSupplier isActive,
      Consumer<byte[]> onChunk) {
    if (!isActive.getAsBoolean()) {
      return false;
    }
    Consumer<byte[]> activeConsumer = packet -> {
      if (isActive.getAsBoolean()) {
        onChunk.accept(packet);
      }
    };
    if (isQwenVoice(voice)) {
      return streamQwenAudio(chatId, text, pitch, speed, voice, sampleRate, frameDurationMs,
          isActive, activeConsumer);
    }
    ReactCallback callback =
        new ReactCallback(opusConfig.createEncoder(sampleRate, frameDurationMs, boundaryFadeMs),
            activeConsumer);
    try {
      ResolvedVoice resolvedVoice = resolveVoice(voice);
      // 创建线程安全的参数副本
      SpeechSynthesisParam localParam = SpeechSynthesisParam.builder()
          .apiKey(param.getApiKey())
          .model(resolvedVoice.model())
          .format(getPcmFormat(sampleRate))
          .pitchRate(pitch)
          .speechRate(speed)
          .voice(resolvedVoice.voice())
          .build();
      SpeechSynthesizer synthesizer = new SpeechSynthesizer(localParam, callback, null,
          connectionOptions);
      if (!acquireDashScopeTts("streamTextAudio", chatId, text, isActive)) {
        return false;
      }
      try {
        if (!isActive.getAsBoolean()) {
          return false;
        }
        synthesizer.call(text);
        if (!awaitSynthesis(callback, isActive)) {
          callback.cancel();
          if (synthesizer.getDuplexApi() != null) {
            synthesizer.getDuplexApi().cancel();
          } else {
            synthesizer.streamingCancel();
          }
          if (isActive.getAsBoolean()) {
            log.warn("TTS合成等待超时，chatId={}", chatId);
          }
          return false;
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        callback.cancel();
        if (synthesizer.getDuplexApi() != null) {
          synthesizer.getDuplexApi().cancel();
        }
        return false;
      } finally {
        ttsSemaphore.release();
      }
      if (callback.cancelled || !isActive.getAsBoolean()) {
        return false;
      }
      if (!callback.hasAudio()) {
        log.warn("TTS未生成有效音频: chatId={}, textLength={}", chatId,
            text == null ? 0 : text.length());
        return false;
      }
      return true;
    } catch (InterruptedException e) {
      callback.cancel();
      Thread.currentThread().interrupt();
      log.debug("等待DashScope TTS并发许可被中断: chatId={}", chatId);
    } catch (Exception e) {
      callback.cancel();
      if (isActive.getAsBoolean()) {
        log.error("streamTextAudio error{}", e.getMessage());
      } else {
        log.debug("DashScope TTS已取消，chatId={}", chatId, e);
      }
    }
    return false;
  }

  private boolean streamQwenAudio(String chatId, String text, Float pitch, Float speed,
      String voice, int sampleRate, int frameDurationMs, Consumer<byte[]> onChunk) {
    return streamQwenAudio(chatId, text, pitch, speed, voice, sampleRate, frameDurationMs,
        () -> true, onChunk);
  }

  private boolean streamQwenAudio(String chatId, String text, Float pitch, Float speed,
      String voice, int sampleRate, int frameDurationMs, BooleanSupplier isActive,
      Consumer<byte[]> onChunk) {
    ReactCallback pcmCallback = new ReactCallback(
        opusConfig.createEncoder(sampleRate, frameDurationMs, boundaryFadeMs), onChunk);
    try {
      HttpSpeechSynthesisParam request = qwenRequest(text, voice)
          .format("pcm")
          .sampleRate(sampleRate)
          .rate(speed)
          .pitch(pitch)
          .build();
      if (!acquireDashScopeTts("streamQwenAudio", chatId, text, isActive)) {
        return false;
      }
      try {
        if (!isActive.getAsBoolean()) {
          return false;
        }
        new HttpSpeechSynthesizer().streamCall(request,
            new ResultCallback<HttpSpeechSynthesisResult>() {
              @Override
              public void onEvent(HttpSpeechSynthesisResult result) {
                if (isActive.getAsBoolean() && result.hasAudioData()) {
                  pcmCallback.acceptPcm(result.getAudioData());
                }
              }

              @Override
              public void onComplete() {
                pcmCallback.onComplete();
              }

              @Override
              public void onError(Exception error) {
                if (isActive.getAsBoolean()) {
                  pcmCallback.onError(error);
                } else {
                  pcmCallback.cancel();
                }
              }
            });
        if (!pcmCallback.latch.await(Math.max(1, readTimeoutSeconds), TimeUnit.SECONDS)) {
          pcmCallback.cancel();
          return false;
        }
      } finally {
        ttsSemaphore.release();
      }
      return isActive.getAsBoolean() && pcmCallback.hasAudio();
    } catch (InterruptedException error) {
      pcmCallback.cancel();
      Thread.currentThread().interrupt();
      return false;
    } catch (Exception error) {
      pcmCallback.cancel();
      if (isActive.getAsBoolean()) {
        log.error("Qwen-Audio TTS合成失败: chatId={}, error={}", chatId, error.getMessage(), error);
      } else {
        log.debug("Qwen-Audio TTS已取消，chatId={}", chatId, error);
      }
      return false;
    }
  }

  public static String resolveVoiceFingerprint(String voice) {
    if (isQwenVoice(voice)) {
      return QWEN_MODEL + "|" + voice.strip();
    }
    ResolvedVoice resolvedVoice = resolveVoice(voice);
    return resolvedVoice.model() + "|" + resolvedVoice.voice();
  }

  static ResolvedVoice resolveVoice(String requestedVoice) {
    String configuredVoice = StringUtils.isNotBlank(requestedVoice)
        ? VoiceTimbre.normalizeVoice(requestedVoice)
        : VoiceTimbre.CosyVoiceV3FlashLongXiaoChun.getTimbre();
    if (configuredVoice.startsWith("cosy_v3_flash_")) {
      return new ResolvedVoice("cosyvoice-v3-flash",
          configuredVoice.substring("cosy_v3_flash_".length()));
    }
    if (configuredVoice.startsWith("cosy_v2_")) {
      return new ResolvedVoice("cosyvoice-v2", configuredVoice.substring("cosy_v2_".length()));
    }
    // Only migrate to IDs present in the flash catalog; some voices have no _v3 suffix.
    if (VoiceTimbre.isValidVoice("cosy_v3_flash_" + configuredVoice)) {
      return new ResolvedVoice("cosyvoice-v3-flash", configuredVoice);
    }
    if (VoiceTimbre.isValidVoice("cosy_v3_flash_" + configuredVoice + "_v3")) {
      return new ResolvedVoice("cosyvoice-v3-flash", configuredVoice + "_v3");
    }
    return resolveVoice(null);
  }

  record ResolvedVoice(String model, String voice) {}

  record QwenVoice(String languageHint, String voice) {}

  private static HttpSpeechSynthesisParam.HttpSpeechSynthesisParamBuilder<?, ?> qwenRequest(
      String text, String voice) {
    QwenVoice route = resolveQwenVoiceRoute(voice);
    var request = HttpSpeechSynthesisParam.builder()
        .apiKey(param.getApiKey())
        .model(QWEN_MODEL)
        .text(text)
        .voice(route.voice());
    if (route.languageHint() != null) {
      request.parameter("language_hints", List.of(route.languageHint()));
    }
    return request;
  }

  private static boolean isQwenVoice(String voice) {
    return voice != null && voice.strip().startsWith(QWEN_MODEL + "-");
  }

  static QwenVoice resolveQwenVoiceRoute(String configuredVoice) {
    if (!isQwenVoice(configuredVoice) || !VoiceTimbre.isValidVoice(configuredVoice)) {
      throw new IllegalArgumentException("Invalid Qwen TTS voice");
    }
    String voice = configuredVoice.strip();
    String suffix = voice.substring((QWEN_MODEL + "-").length());
    // The Mandarin catalog uses bare voice IDs and needs no language hint.
    if (suffix.endsWith("_v3.1")) {
      return new QwenVoice(null, suffix);
    }
    int firstUnderscore = suffix.indexOf('_');
    String language = firstUnderscore >= 0 ? suffix.substring(firstUnderscore + 1) : "";
    int regionUnderscore = language.indexOf('_');
    if (regionUnderscore >= 0) {
      language = language.substring(0, regionUnderscore);
    }
    String hint = "tl".equals(language) ? "fil"
        : QWEN_LANGUAGE_HINTS.contains(language) ? language : "other";
    return new QwenVoice(hint, voice);
  }

  private boolean awaitSynthesis(ReactCallback callback, BooleanSupplier isActive)
      throws InterruptedException {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Math.max(1, readTimeoutSeconds));
    while (callback.latch.getCount() != 0L) {
      if (!isActive.getAsBoolean()) {
        return false;
      }
      long remaining = deadline - System.nanoTime();
      if (remaining <= 0L) {
        return false;
      }
      callback.latch.await(Math.min(remaining,
          TimeUnit.MILLISECONDS.toNanos(CANCELLATION_CHECK_INTERVAL_MS)), TimeUnit.NANOSECONDS);
    }
    return true;
  }

  private boolean acquireDashScopeTts(String scene, String chatId, String text,
      BooleanSupplier isActive)
      throws InterruptedException {
    long waitStartNs = System.nanoTime();
    long deadline = waitStartNs + TimeUnit.MILLISECONDS.toNanos(dashscopeAcquireTimeoutMs);
    long remaining;
    do {
      if (!isActive.getAsBoolean()) {
        return false;
      }
      remaining = Math.max(0L, deadline - System.nanoTime());
      if (ttsSemaphore.tryAcquire(Math.min(remaining,
          TimeUnit.MILLISECONDS.toNanos(CANCELLATION_CHECK_INTERVAL_MS)), TimeUnit.NANOSECONDS)) {
        if (isActive.getAsBoolean()) {
          return true;
        }
        ttsSemaphore.release();
        return false;
      }
    } while (remaining > 0L && System.nanoTime() < deadline);
    if (!isActive.getAsBoolean()) {
      return false;
    }
    long waitMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - waitStartNs);
    log.warn(
        "DashScope TTS本地并发闸门已满: scene={}, chatId={}, maxConcurrent={}, "
            + "acquireTimeoutMs={}, waitedMs={}, textLength={}, text={}",
        scene, chatId, dashscopeMaxConcurrent, dashscopeAcquireTimeoutMs, waitMs,
        text == null ? 0 : text.length(), abbreviate(text));
    throw new IllegalStateException("DashScope TTS local concurrency gate timeout");
  }

  private String abbreviate(String text) {
    if (text == null) {
      return "";
    }
    String normalized = text.replace("\r", " ").replace("\n", " ").trim();
    return normalized.length() <= 40 ? normalized : normalized.substring(0, 40) + "...";
  }
}
