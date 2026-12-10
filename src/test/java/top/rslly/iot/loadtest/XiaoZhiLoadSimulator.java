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

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import top.rslly.iot.utility.ai.voice.OpusEncoderUtils;
import top.rslly.iot.utility.ai.voice.concentus.OpusDecoder;

/**
 * 模拟小智设备的高并发 WebSocket 压测与小语种端到端验证工具。
 *
 * <p>
 * 基于 JDK 21 虚拟线程与项目内置的 Concentus Opus 编解码器实现，零外部依赖。 支持 manual / auto / realtime / detect 模式、随机
 * abort 打断、P50/P90/P95/P99 延迟统计、CSV 明细导出以及下行 Opus 音频解码保存为 WAV 供人工抽听。
 */
public class XiaoZhiLoadSimulator {

  public enum Mode {
    MANUAL,
    AUTO,
    REALTIME,
    DETECT;

    public static Mode parse(String value) {
      if (value == null || value.isBlank()) {
        return MANUAL;
      }
      return switch (value.trim().toLowerCase(Locale.ROOT)) {
        case "manual" -> MANUAL;
        case "auto" -> AUTO;
        case "realtime" -> REALTIME;
        case "detect" -> DETECT;
        default -> throw new IllegalArgumentException("Unsupported mode: " + value);
      };
    }

    public String wireMode() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  public record Config(
      String baseUrl,
      int productId,
      String token,
      String devicePrefix,
      int concurrency,
      int rounds,
      long rampUpMs,
      long thinkTimeMs,
      long roundTimeoutMs,
      long connectTimeoutMs,
      Mode mode,
      String detectText,
      Path audioInput,
      int sampleRate,
      int frameDurationMs,
      double paceFactor,
      double abortRate,
      long abortAfterMs,
      long trailingSilenceMs,
      Path csvOut,
      Path saveAudioDir,
      int saveAudioLimit) {

    public static Config parseArgs(String[] args) {
      String baseUrl = "ws://127.0.0.1:8090";
      int productId = 1;
      String token = "";
      String devicePrefix = "sim-xz";
      int concurrency = 10;
      int rounds = 1;
      long rampUpMs = 1000;
      long thinkTimeMs = 500;
      long roundTimeoutMs = 30000;
      long connectTimeoutMs = 10000;
      Mode mode = Mode.MANUAL;
      String detectText = "你好，请用一句话介绍一下你自己";
      Path audioInput = null;
      int sampleRate = 16000;
      int frameDurationMs = 60;
      double paceFactor = 1.0;
      double abortRate = 0.0;
      long abortAfterMs = 400;
      long trailingSilenceMs = 900;
      Path csvOut = null;
      Path saveAudioDir = null;
      int saveAudioLimit = 3;

      for (int i = 0; i < args.length; i++) {
        String arg = args[i];
        if ("-h".equals(arg) || "--help".equals(arg)) {
          printUsage();
          System.exit(0);
        }
        String key = arg;
        String value;
        int eq = arg.indexOf('=');
        if (eq > 0) {
          key = arg.substring(0, eq);
          value = arg.substring(eq + 1);
        } else {
          if (i + 1 >= args.length) {
            throw new IllegalArgumentException("Missing value for argument: " + key);
          }
          value = args[++i];
        }
        switch (key) {
          case "--base-url" -> baseUrl = value.replaceAll("/+$", "");
          case "--product-id" -> productId = Integer.parseInt(value);
          case "--token" -> token = value;
          case "--device-prefix" -> devicePrefix = value;
          case "--concurrency" -> concurrency = Math.max(1, Integer.parseInt(value));
          case "--rounds" -> rounds = Math.max(1, Integer.parseInt(value));
          case "--ramp-up-ms" -> rampUpMs = Math.max(0L, Long.parseLong(value));
          case "--think-time-ms" -> thinkTimeMs = Math.max(0L, Long.parseLong(value));
          case "--timeout-ms" -> roundTimeoutMs = Math.max(1000L, Long.parseLong(value));
          case "--connect-timeout-ms" -> connectTimeoutMs = Math.max(1000L, Long.parseLong(value));
          case "--mode" -> mode = Mode.parse(value);
          case "--detect-text" -> detectText = value;
          case "--audio" -> audioInput = value.isBlank() ? null : Path.of(value);
          case "--sample-rate" -> sampleRate = Integer.parseInt(value);
          case "--frame-duration-ms" -> frameDurationMs = Integer.parseInt(value);
          case "--pace-factor" -> paceFactor = Math.max(0.0, Double.parseDouble(value));
          case "--abort-rate" -> abortRate = Math.max(0.0, Math.min(1.0, Double.parseDouble(value)));
          case "--abort-after-ms" -> abortAfterMs = Math.max(50L, Long.parseLong(value));
          case "--trailing-silence-ms" -> trailingSilenceMs = Math.max(0L, Long.parseLong(value));
          case "--csv-out" -> csvOut = value.isBlank() ? null : Path.of(value);
          case "--save-audio-dir" -> saveAudioDir = value.isBlank() ? null : Path.of(value);
          case "--save-audio-limit" -> saveAudioLimit = Math.max(0, Integer.parseInt(value));
          default -> throw new IllegalArgumentException("Unknown argument: " + key);
        }
      }
      return new Config(baseUrl, productId, token, devicePrefix, concurrency, rounds, rampUpMs,
          thinkTimeMs, roundTimeoutMs, connectTimeoutMs, mode, detectText, audioInput, sampleRate,
          frameDurationMs, paceFactor, abortRate, abortAfterMs, trailingSilenceMs, csvOut,
          saveAudioDir, saveAudioLimit);
    }
  }

  public record AudioSample(String name, List<byte[]> opusFrames, int sampleRate,
      int frameDurationMs) {}

  public record RoundMetric(
      String deviceId,
      int roundIndex,
      String sampleName,
      String mode,
      boolean success,
      boolean aborted,
      String error,
      long connectMs,
      long helloMs,
      long uploadMs,
      long sttMs,
      long ttfaMs,
      long totalMs,
      int inboundAudioFrames,
      long inboundAudioBytes,
      String sttText,
      String ttsText) {}

  public record PercentileStats(long min, long p50, long p90, long p95, long p99, long max,
      double avg, int count) {}

  public static void main(String[] args) throws Exception {
    Config config = Config.parseArgs(args);
    XiaoZhiLoadSimulator simulator = new XiaoZhiLoadSimulator(config);
    simulator.run();
  }

  private final Config config;
  private final AtomicInteger savedAudioCounter = new AtomicInteger(0);

  public XiaoZhiLoadSimulator(Config config) {
    this.config = config;
  }

  public List<RoundMetric> run() throws Exception {
    List<AudioSample> samples = config.mode() == Mode.DETECT
        ? List.of(new AudioSample("detect-text", List.of(), config.sampleRate(),
            config.frameDurationMs()))
        : loadAudioSamples(config.audioInput(), config.sampleRate(), config.frameDurationMs(),
            config.mode() == Mode.MANUAL ? 0L : config.trailingSilenceMs());

    if (config.saveAudioDir() != null) {
      Files.createDirectories(config.saveAudioDir());
    }

    System.out.printf(Locale.ROOT,
        "Starting XiaoZhi load test: url=%s/xiaozhi/v1/%d, concurrency=%d, rounds=%d, mode=%s, "
            + "samples=%d, abortRate=%.2f%n",
        config.baseUrl(), config.productId(), config.concurrency(), config.rounds(),
        config.mode().wireMode(), samples.size(), config.abortRate());

    HttpClient httpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofMillis(config.connectTimeoutMs()))
        .build();

    ConcurrentLinkedQueue<RoundMetric> metrics = new ConcurrentLinkedQueue<>();
    long suiteStartNanos = System.nanoTime();

    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      List<CompletableFuture<Void>> futures = new ArrayList<>(config.concurrency());
      for (int i = 0; i < config.concurrency(); i++) {
        final int workerIdx = i;
        futures.add(CompletableFuture.runAsync(() -> {
          try {
            if (config.rampUpMs() > 0 && config.concurrency() > 1) {
              long delayMs = (config.rampUpMs() * workerIdx) / config.concurrency();
              if (delayMs > 0) {
                Thread.sleep(delayMs);
              }
            }
            runDeviceWorker(httpClient, workerIdx, samples, metrics);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
        }, executor));
      }
      CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
    }

    long suiteElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - suiteStartNanos);
    List<RoundMetric> result = new ArrayList<>(metrics);
    result.sort(
        Comparator.comparing(RoundMetric::deviceId).thenComparingInt(RoundMetric::roundIndex));
    printSummary(result, suiteElapsedMs);
    if (config.csvOut() != null) {
      writeCsv(config.csvOut(), result);
      System.out.println("CSV report saved to: " + config.csvOut().toAbsolutePath());
    }
    return result;
  }

  private void runDeviceWorker(HttpClient httpClient, int workerIdx, List<AudioSample> samples,
      ConcurrentLinkedQueue<RoundMetric> metrics) {
    String deviceId = String.format(Locale.ROOT, "%s-%04d", config.devicePrefix(), workerIdx + 1);
    String clientId = UUID.randomUUID().toString();
    URI wsUri = URI.create(config.baseUrl() + "/xiaozhi/v1/" + config.productId());
    DeviceSessionListener listener = new DeviceSessionListener();

    long connectStart = System.nanoTime();
    WebSocket ws = null;
    long connectMs = -1L;
    long helloMs = -1L;

    try {
      WebSocket.Builder builder = httpClient.newWebSocketBuilder()
          .connectTimeout(Duration.ofMillis(config.connectTimeoutMs()))
          .header("Device-Id", deviceId)
          .header("Client-Id", clientId)
          .header("Protocol-Version", "1");
      if (config.token() != null && !config.token().isBlank()) {
        builder.header("Authorization", config.token());
      }
      ws = builder.buildAsync(wsUri, listener)
          .get(config.connectTimeoutMs(), TimeUnit.MILLISECONDS);
      connectMs = elapsedMs(connectStart);

      // 发送 hello 握手
      long helloStart = System.nanoTime();
      JSONObject audioParams = new JSONObject();
      audioParams.put("format", "opus");
      audioParams.put("sample_rate", config.sampleRate());
      audioParams.put("download_sample_rate", config.sampleRate());
      audioParams.put("channels", 1);
      audioParams.put("frame_duration", config.frameDurationMs());
      JSONObject hello = new JSONObject();
      hello.put("type", "hello");
      hello.put("version", 1);
      hello.put("transport", "websocket");
      hello.put("audio_params", audioParams);
      ws.sendText(hello.toJSONString(), true).join();

      JSONObject helloResp = listener.awaitHello(config.connectTimeoutMs());
      helloMs = elapsedMs(helloStart);
      if (helloResp == null) {
        String err = listener.firstError("hello timeout");
        metrics.add(failedMetric(deviceId, 1, "-", connectMs, helloMs, err));
        return;
      }
      int downloadSampleRate = config.sampleRate();
      int downloadFrameDurationMs = config.frameDurationMs();
      JSONObject respAudio = helloResp.getJSONObject("audio_params");
      if (respAudio != null) {
        downloadSampleRate = respAudio.getIntValue("download_sample_rate") > 0
            ? respAudio.getIntValue("download_sample_rate")
            : respAudio.getIntValue("sample_rate") > 0
                ? respAudio.getIntValue("sample_rate")
                : config.sampleRate();
        if (respAudio.getIntValue("frame_duration") > 0) {
          downloadFrameDurationMs = respAudio.getIntValue("frame_duration");
        }
      }

      for (int round = 1; round <= config.rounds(); round++) {
        AudioSample sample = samples.get((workerIdx + round - 1) % samples.size());
        RoundMetric metric = executeRound(ws, listener, deviceId, round, sample, connectMs, helloMs,
            downloadSampleRate, downloadFrameDurationMs);
        metrics.add(metric);
        if (listener.isClosed()) {
          break;
        }
        if (round < config.rounds() && config.thinkTimeMs() > 0) {
          Thread.sleep(config.thinkTimeMs());
        }
      }
    } catch (Exception e) {
      metrics.add(failedMetric(deviceId, 1, "-", connectMs, helloMs,
          e.getClass().getSimpleName() + ": " + e.getMessage()));
    } finally {
      if (ws != null && !ws.isOutputClosed()) {
        try {
          ws.sendClose(WebSocket.NORMAL_CLOSURE, "loadtest-done").get(2, TimeUnit.SECONDS);
        } catch (Exception ignored) {
          ws.abort();
        }
      }
    }
  }

  private RoundMetric executeRound(WebSocket ws, DeviceSessionListener listener, String deviceId,
      int roundIndex, AudioSample sample, long connectMs, long helloMs,
      int downloadSampleRate, int downloadFrameDurationMs) {
    boolean saveThisAudio = config.saveAudioDir() != null
        && savedAudioCounter.get() < config.saveAudioLimit()
        && savedAudioCounter.incrementAndGet() <= config.saveAudioLimit();

    RoundTracker tracker = new RoundTracker(saveThisAudio);
    listener.setActiveRound(tracker);

    long roundStartNanos = System.nanoTime();
    long uploadEndNanos = roundStartNanos;
    boolean triggerAbort = config.abortRate() > 0.0
        && ThreadLocalRandom.current().nextDouble() < config.abortRate();

    try {
      if (config.mode() == Mode.DETECT) {
        JSONObject detect = new JSONObject();
        detect.put("type", "listen");
        detect.put("state", "detect");
        detect.put("text", config.detectText());
        ws.sendText(detect.toJSONString(), true).join();
        uploadEndNanos = System.nanoTime();
      } else {
        JSONObject start = new JSONObject();
        start.put("type", "listen");
        start.put("state", "start");
        start.put("mode", config.mode().wireMode());
        ws.sendText(start.toJSONString(), true).join();

        long frameSleepMs = Math.round(sample.frameDurationMs() * config.paceFactor());
        for (byte[] opusFrame : sample.opusFrames()) {
          if (listener.isClosed()) {
            throw new IOException("WebSocket closed during audio upload: "
                + listener.firstError("closed"));
          }
          ws.sendBinary(ByteBuffer.wrap(opusFrame), true).join();
          if (frameSleepMs > 0) {
            Thread.sleep(frameSleepMs);
          }
        }
        if (config.mode() == Mode.MANUAL) {
          JSONObject stop = new JSONObject();
          stop.put("type", "listen");
          stop.put("state", "stop");
          ws.sendText(stop.toJSONString(), true).join();
        }
        uploadEndNanos = System.nanoTime();
      }

      tracker.markUploadComplete(uploadEndNanos);

      boolean aborted = false;
      if (triggerAbort) {
        if (tracker.awaitTtsStartOrAudio(config.roundTimeoutMs())) {
          Thread.sleep(config.abortAfterMs());
          if (!listener.isClosed()) {
            ws.sendText("{\"type\":\"abort\"}", true).join();
            aborted = true;
          }
        }
      }

      boolean completed = tracker.awaitCompletion(config.roundTimeoutMs());
      long totalMs = elapsedMs(roundStartNanos);
      long uploadMs = TimeUnit.NANOSECONDS.toMillis(uploadEndNanos - roundStartNanos);
      long sttMs = tracker.sttLatencyMs();
      long ttfaMs = tracker.ttfaLatencyMs();

      if (saveThisAudio && !tracker.capturedAudioFrames.isEmpty()) {
        saveCapturedRound(deviceId, roundIndex, sample.name(), tracker, downloadSampleRate,
            downloadFrameDurationMs);
      }

      if (completed) {
        return new RoundMetric(deviceId, roundIndex, sample.name(), config.mode().wireMode(),
            true, aborted, "", connectMs, helloMs, uploadMs, sttMs, ttfaMs, totalMs,
            tracker.inboundFrames.get(), tracker.inboundBytes.get(),
            tracker.getSttText(), tracker.getTtsText());
      }
      String err = listener.isClosed()
          ? "closed before tts stop: " + listener.firstError("closed")
          : "timeout waiting for tts stop";
      return new RoundMetric(deviceId, roundIndex, sample.name(), config.mode().wireMode(),
          false, aborted, err, connectMs, helloMs, uploadMs, sttMs, ttfaMs, totalMs,
          tracker.inboundFrames.get(), tracker.inboundBytes.get(),
          tracker.getSttText(), tracker.getTtsText());
    } catch (Exception e) {
      return new RoundMetric(deviceId, roundIndex, sample.name(), config.mode().wireMode(),
          false, false, e.getClass().getSimpleName() + ": " + e.getMessage(),
          connectMs, helloMs, TimeUnit.NANOSECONDS.toMillis(uploadEndNanos - roundStartNanos),
          tracker.sttLatencyMs(), tracker.ttfaLatencyMs(), elapsedMs(roundStartNanos),
          tracker.inboundFrames.get(), tracker.inboundBytes.get(),
          tracker.getSttText(), tracker.getTtsText());
    } finally {
      listener.clearActiveRound(tracker);
    }
  }

  private void saveCapturedRound(String deviceId, int roundIndex, String sampleName,
      RoundTracker tracker, int sampleRate, int frameDurationMs) {
    try {
      String baseName = sanitizeFilename(deviceId + "_r" + roundIndex + "_" + sampleName);
      byte[] pcm = decodeOpusFramesToPcm(tracker.capturedAudioFrames, sampleRate, frameDurationMs);
      Path wavPath = config.saveAudioDir().resolve(baseName + ".wav");
      Files.write(wavPath, wrapPcmAsWav(pcm, sampleRate, 1, 16));
      Path metaPath = config.saveAudioDir().resolve(baseName + ".txt");
      String meta = "deviceId=" + deviceId + System.lineSeparator()
          + "round=" + roundIndex + System.lineSeparator()
          + "sample=" + sampleName + System.lineSeparator()
          + "stt=" + tracker.getSttText() + System.lineSeparator()
          + "tts=" + tracker.getTtsText() + System.lineSeparator()
          + "opusFrames=" + tracker.inboundFrames.get() + System.lineSeparator()
          + "sampleRate=" + sampleRate + System.lineSeparator();
      Files.writeString(metaPath, meta, StandardCharsets.UTF_8);
    } catch (Exception e) {
      System.err.println("Failed to save captured audio for " + deviceId + ": " + e.getMessage());
    }
  }

  private RoundMetric failedMetric(String deviceId, int round, String sampleName,
      long connectMs, long helloMs, String error) {
    return new RoundMetric(deviceId, round, sampleName, config.mode().wireMode(),
        false, false, error, connectMs, helloMs, -1, -1, -1, -1, 0, 0, "", "");
  }

  /**
   * 加载单个音频文件或目录下的全部 .wav / .pcm 文件并预编码为 Opus 帧；未指定路径时生成合成音频。
   */
  public static List<AudioSample> loadAudioSamples(Path audioInput, int sampleRate,
      int frameDurationMs, long trailingSilenceMs) throws IOException {
    if (audioInput == null) {
      byte[] pcm = generateSyntheticSpeechPcm(sampleRate, 1500, trailingSilenceMs);
      return List.of(encodeSample("synthetic-1500ms", pcm, sampleRate, frameDurationMs));
    }
    List<Path> files = new ArrayList<>();
    if (Files.isDirectory(audioInput)) {
      try (Stream<Path> stream = Files.list(audioInput)) {
        stream.filter(Files::isRegularFile)
            .filter(p -> {
              String lower = p.getFileName().toString().toLowerCase(Locale.ROOT);
              return lower.endsWith(".wav") || lower.endsWith(".pcm");
            })
            .sorted()
            .forEach(files::add);
      }
      if (files.isEmpty()) {
        throw new IllegalArgumentException("No .wav or .pcm files found in " + audioInput);
      }
    } else {
      if (!Files.exists(audioInput)) {
        throw new IllegalArgumentException("Audio file does not exist: " + audioInput);
      }
      files.add(audioInput);
    }

    List<AudioSample> samples = new ArrayList<>(files.size());
    for (Path file : files) {
      byte[] pcm = readPcmFromFile(file);
      if (trailingSilenceMs > 0) {
        pcm = appendSilence(pcm, sampleRate, trailingSilenceMs);
      }
      samples.add(encodeSample(file.getFileName().toString(), pcm, sampleRate, frameDurationMs));
    }
    return samples;
  }

  static AudioSample encodeSample(String name, byte[] pcm, int sampleRate, int frameDurationMs) {
    OpusEncoderUtils encoder = new OpusEncoderUtils(sampleRate, 1, frameDurationMs);
    List<byte[]> frames = encoder.encodePcmToOpus(pcm, true);
    return new AudioSample(name, frames, sampleRate, frameDurationMs);
  }

  static byte[] readPcmFromFile(Path path) throws IOException {
    byte[] raw = Files.readAllBytes(path);
    if (raw.length >= 44 && raw[0] == 'R' && raw[1] == 'I' && raw[2] == 'F' && raw[3] == 'F'
        && raw[8] == 'W' && raw[9] == 'A' && raw[10] == 'V' && raw[11] == 'E') {
      // 查找 data chunk，兼容扩展头
      int offset = 12;
      while (offset + 8 <= raw.length) {
        int chunkSize = ByteBuffer.wrap(raw, offset + 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
        if (raw[offset] == 'd' && raw[offset + 1] == 'a' && raw[offset + 2] == 't'
            && raw[offset + 3] == 'a') {
          int dataStart = offset + 8;
          int dataEnd = Math.min(raw.length, dataStart + Math.max(0, chunkSize));
          return Arrays.copyOfRange(raw, dataStart, dataEnd);
        }
        if (chunkSize < 0) {
          break;
        }
        offset += 8 + chunkSize + (chunkSize & 1);
      }
      return Arrays.copyOfRange(raw, 44, raw.length);
    }
    return raw;
  }

  static byte[] generateSyntheticSpeechPcm(int sampleRate, long speechMs, long trailingSilenceMs) {
    int speechSamples = (int) ((sampleRate * speechMs) / 1000L);
    int silenceSamples = (int) ((sampleRate * trailingSilenceMs) / 1000L);
    ByteBuffer buf = ByteBuffer.allocate((speechSamples + silenceSamples) * 2)
        .order(ByteOrder.LITTLE_ENDIAN);
    for (int i = 0; i < speechSamples; i++) {
      double t = (double) i / sampleRate;
      double envelope = Math.min(1.0, Math.min(i / 400.0, (speechSamples - i) / 400.0));
      double wave = 0.5 * Math.sin(2.0 * Math.PI * 320.0 * t)
          + 0.3 * Math.sin(2.0 * Math.PI * 640.0 * t)
          + 0.2 * Math.sin(2.0 * Math.PI * 960.0 * t);
      short sample = (short) Math.round(wave * envelope * 12000.0);
      buf.putShort(sample);
    }
    for (int i = 0; i < silenceSamples; i++) {
      buf.putShort((short) 0);
    }
    return buf.array();
  }

  static byte[] appendSilence(byte[] pcm, int sampleRate, long silenceMs) {
    int silenceBytes = (int) ((sampleRate * silenceMs) / 1000L) * 2;
    byte[] combined = Arrays.copyOf(pcm, pcm.length + silenceBytes);
    return combined;
  }

  public static byte[] decodeOpusFramesToPcm(List<byte[]> opusFrames, int sampleRate,
      int frameDurationMs) throws Exception {
    OpusDecoder decoder = new OpusDecoder(sampleRate, 1);
    int maxFrameSamples =
        Math.max((sampleRate * frameDurationMs) / 1000, (sampleRate * 120) / 1000);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] pcmBuf = new byte[maxFrameSamples * 2];
    for (byte[] frame : opusFrames) {
      if (frame == null || frame.length == 0) {
        continue;
      }
      int decodedSamples =
          decoder.decode(frame, 0, frame.length, pcmBuf, 0, maxFrameSamples, false);
      if (decodedSamples > 0) {
        out.write(pcmBuf, 0, decodedSamples * 2);
      }
    }
    return out.toByteArray();
  }

  public static byte[] wrapPcmAsWav(byte[] pcm, int sampleRate, int channels, int bitsPerSample) {
    int byteRate = sampleRate * channels * bitsPerSample / 8;
    int blockAlign = channels * bitsPerSample / 8;
    ByteBuffer header = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
    header.put("RIFF".getBytes(StandardCharsets.US_ASCII));
    header.putInt(36 + pcm.length);
    header.put("WAVE".getBytes(StandardCharsets.US_ASCII));
    header.put("fmt ".getBytes(StandardCharsets.US_ASCII));
    header.putInt(16);
    header.putShort((short) 1);
    header.putShort((short) channels);
    header.putInt(sampleRate);
    header.putInt(byteRate);
    header.putShort((short) blockAlign);
    header.putShort((short) bitsPerSample);
    header.put("data".getBytes(StandardCharsets.US_ASCII));
    header.putInt(pcm.length);
    header.put(pcm);
    return header.array();
  }

  public static PercentileStats computePercentiles(List<Long> values) {
    List<Long> valid = values.stream().filter(v -> v != null && v >= 0).sorted().toList();
    if (valid.isEmpty()) {
      return new PercentileStats(-1, -1, -1, -1, -1, -1, -1.0, 0);
    }
    long sum = 0L;
    for (long v : valid) {
      sum += v;
    }
    return new PercentileStats(
        valid.get(0),
        percentile(valid, 0.50),
        percentile(valid, 0.90),
        percentile(valid, 0.95),
        percentile(valid, 0.99),
        valid.get(valid.size() - 1),
        (double) sum / valid.size(),
        valid.size());
  }

  private static long percentile(List<Long> sorted, double p) {
    int idx = (int) Math.ceil(p * sorted.size()) - 1;
    idx = Math.max(0, Math.min(sorted.size() - 1, idx));
    return sorted.get(idx);
  }

  private static void printSummary(List<RoundMetric> metrics, long suiteElapsedMs) {
    long success = metrics.stream().filter(RoundMetric::success).count();
    long aborted = metrics.stream().filter(RoundMetric::aborted).count();
    long failed = metrics.size() - success;
    double throughput = suiteElapsedMs > 0 ? (metrics.size() * 1000.0 / suiteElapsedMs) : 0.0;

    System.out.println();
    System.out.println("================= XiaoZhi Load Test Report =================");
    System.out.printf(Locale.ROOT,
        "Total rounds : %d (success=%d, failed=%d, aborted=%d, successRate=%.2f%%)%n",
        metrics.size(), success, failed, aborted,
        metrics.isEmpty() ? 0.0 : (success * 100.0 / metrics.size()));
    System.out.printf(Locale.ROOT,
        "Wall time    : %d ms | Throughput: %.2f rounds/sec%n", suiteElapsedMs, throughput);
    System.out.println("------------------------------------------------------------");
    System.out.printf(Locale.ROOT, "%-14s %6s %7s %7s %7s %7s %7s %7s%n",
        "Metric (ms)", "Count", "Min", "P50", "P90", "P95", "P99", "Max");
    printStatRow("Connect",
        computePercentiles(metrics.stream().map(RoundMetric::connectMs).toList()));
    printStatRow("Hello", computePercentiles(metrics.stream().map(RoundMetric::helloMs).toList()));
    printStatRow("STT", computePercentiles(metrics.stream().map(RoundMetric::sttMs).toList()));
    printStatRow("TTFA (1stAud)",
        computePercentiles(metrics.stream().map(RoundMetric::ttfaMs).toList()));
    printStatRow("Round Total",
        computePercentiles(metrics.stream().map(RoundMetric::totalMs).toList()));
    System.out.println("============================================================");

    if (failed > 0) {
      System.out.println("Top errors:");
      Map<String, Long> errorCounts = new java.util.LinkedHashMap<>();
      for (RoundMetric m : metrics) {
        if (!m.success()) {
          errorCounts.merge(m.error(), 1L, Long::sum);
        }
      }
      errorCounts.entrySet().stream()
          .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
          .limit(10)
          .forEach(e -> System.out.printf(Locale.ROOT, "  [%d] %s%n", e.getValue(), e.getKey()));
    }
  }

  private static void printStatRow(String label, PercentileStats s) {
    if (s.count() == 0) {
      System.out.printf(Locale.ROOT, "%-14s %6d %7s %7s %7s %7s %7s %7s%n",
          label, 0, "-", "-", "-", "-", "-", "-");
      return;
    }
    System.out.printf(Locale.ROOT, "%-14s %6d %7d %7d %7d %7d %7d %7d%n",
        label, s.count(), s.min(), s.p50(), s.p90(), s.p95(), s.p99(), s.max());
  }

  private static void writeCsv(Path path, List<RoundMetric> metrics) throws IOException {
    if (path.getParent() != null) {
      Files.createDirectories(path.getParent());
    }
    StringBuilder sb = new StringBuilder();
    sb.append("deviceId,round,sample,mode,success,aborted,connectMs,helloMs,uploadMs,sttMs,ttfaMs,"
        + "totalMs,inboundFrames,inboundBytes,sttText,ttsText,error\n");
    for (RoundMetric m : metrics) {
      sb.append(csvEscape(m.deviceId())).append(',')
          .append(m.roundIndex()).append(',')
          .append(csvEscape(m.sampleName())).append(',')
          .append(csvEscape(m.mode())).append(',')
          .append(m.success()).append(',')
          .append(m.aborted()).append(',')
          .append(m.connectMs()).append(',')
          .append(m.helloMs()).append(',')
          .append(m.uploadMs()).append(',')
          .append(m.sttMs()).append(',')
          .append(m.ttfaMs()).append(',')
          .append(m.totalMs()).append(',')
          .append(m.inboundAudioFrames()).append(',')
          .append(m.inboundAudioBytes()).append(',')
          .append(csvEscape(m.sttText())).append(',')
          .append(csvEscape(m.ttsText())).append(',')
          .append(csvEscape(m.error())).append('\n');
    }
    Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
  }

  private static String csvEscape(String value) {
    if (value == null) {
      return "";
    }
    String cleaned = value.replace("\r", " ").replace("\n", " ");
    if (cleaned.contains(",") || cleaned.contains("\"")) {
      return "\"" + cleaned.replace("\"", "\"\"") + "\"";
    }
    return cleaned;
  }

  private static String sanitizeFilename(String input) {
    return input.replaceAll("[^a-zA-Z0-9._-]", "_");
  }

  private static long elapsedMs(long startNanos) {
    return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
  }

  private static void printUsage() {
    System.out.println(
        """
            Usage: XiaoZhiLoadSimulator [options]
              --base-url <ws://host:port>      WebSocket base URL (default: ws://127.0.0.1:8090)
              --product-id <int>               Product ID in /xiaozhi/v1/{productId} (default: 1)
              --token <string>                 Authorization header value
              --device-prefix <string>         Simulated Device-Id prefix (default: sim-xz)
              --concurrency <int>              Concurrent simulated devices (default: 10)
              --rounds <int>                   Conversation rounds per device (default: 1)
              --ramp-up-ms <long>              Ramp-up window across all devices (default: 1000)
              --think-time-ms <long>           Pause between rounds per device (default: 500)
              --timeout-ms <long>              Per-round timeout waiting for tts stop (default: 30000)
              --connect-timeout-ms <long>      WS connect & hello timeout (default: 10000)
              --mode <manual|auto|realtime|detect>  Interaction mode (default: manual)
              --detect-text <string>           Prompt text for detect mode
              --audio <file-or-dir>            Input .wav/.pcm file or directory of samples
              --sample-rate <int>              Audio sample rate (default: 16000)
              --frame-duration-ms <int>        Opus frame duration ms (default: 60)
              --pace-factor <double>           Send pacing multiplier, 1.0=realtime, 0=burst (default: 1.0)
              --abort-rate <0.0-1.0>           Probability to send abort mid-TTS (default: 0.0)
              --abort-after-ms <long>          Delay after TTS start before aborting (default: 400)
              --trailing-silence-ms <long>     Silence appended in auto/realtime mode (default: 900)
              --csv-out <path>                 Export per-round metrics CSV
              --save-audio-dir <dir>           Decode & save received Opus audio as .wav + .txt
              --save-audio-limit <int>         Max number of rounds to save audio for (default: 3)
            """);
  }

  private static final class RoundTracker {
    private final boolean captureAudio;
    private final CountDownLatch completedLatch = new CountDownLatch(1);
    private final CountDownLatch ttsOrAudioLatch = new CountDownLatch(1);
    private final AtomicLong uploadCompleteNanos = new AtomicLong(-1L);
    private final AtomicLong sttNanos = new AtomicLong(-1L);
    private final AtomicLong firstAudioNanos = new AtomicLong(-1L);
    private final AtomicInteger inboundFrames = new AtomicInteger(0);
    private final AtomicLong inboundBytes = new AtomicLong(0);
    private final List<byte[]> capturedAudioFrames;
    private final StringBuilder sttBuilder = new StringBuilder();
    private final StringBuilder ttsBuilder = new StringBuilder();

    RoundTracker(boolean captureAudio) {
      this.captureAudio = captureAudio;
      this.capturedAudioFrames =
          captureAudio ? new CopyOnWriteArrayList<>() : Collections.emptyList();
    }

    void markUploadComplete(long nanos) {
      uploadCompleteNanos.compareAndSet(-1L, nanos);
    }

    void onText(JSONObject json) {
      String type = json.getString("type");
      if ("stt".equals(type)) {
        sttNanos.compareAndSet(-1L, System.nanoTime());
        String text = json.getString("text");
        if (text != null) {
          synchronized (sttBuilder) {
            if (!sttBuilder.isEmpty()) {
              sttBuilder.append(' ');
            }
            sttBuilder.append(text);
          }
        }
      } else if ("tts".equals(type)) {
        String state = json.getString("state");
        if ("start".equals(state)) {
          ttsOrAudioLatch.countDown();
        } else if ("sentence_start".equals(state)) {
          ttsOrAudioLatch.countDown();
          String text = json.getString("text");
          if (text != null) {
            synchronized (ttsBuilder) {
              if (!ttsBuilder.isEmpty()) {
                ttsBuilder.append(' ');
              }
              ttsBuilder.append(text);
            }
          }
        } else if ("stop".equals(state)) {
          completedLatch.countDown();
        }
      }
    }

    void onBinary(byte[] data) {
      if (data == null || data.length == 0) {
        return;
      }
      firstAudioNanos.compareAndSet(-1L, System.nanoTime());
      ttsOrAudioLatch.countDown();
      inboundFrames.incrementAndGet();
      inboundBytes.addAndGet(data.length);
      if (captureAudio) {
        capturedAudioFrames.add(data);
      }
    }

    void onClosed() {
      ttsOrAudioLatch.countDown();
      completedLatch.countDown();
    }

    boolean awaitTtsStartOrAudio(long timeoutMs) throws InterruptedException {
      return ttsOrAudioLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
    }

    boolean awaitCompletion(long timeoutMs) throws InterruptedException {
      return completedLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
    }

    long sttLatencyMs() {
      long base = uploadCompleteNanos.get();
      long stt = sttNanos.get();
      return (base > 0 && stt > 0) ? Math.max(0L, TimeUnit.NANOSECONDS.toMillis(stt - base)) : -1L;
    }

    long ttfaLatencyMs() {
      long base = uploadCompleteNanos.get();
      long first = firstAudioNanos.get();
      return (base > 0 && first > 0)
          ? Math.max(0L, TimeUnit.NANOSECONDS.toMillis(first - base))
          : -1L;
    }

    String getSttText() {
      synchronized (sttBuilder) {
        return sttBuilder.toString();
      }
    }

    String getTtsText() {
      synchronized (ttsBuilder) {
        return ttsBuilder.toString();
      }
    }
  }

  private static final class DeviceSessionListener implements WebSocket.Listener {
    private final CompletableFuture<JSONObject> helloFuture = new CompletableFuture<>();
    private final StringBuilder textBuffer = new StringBuilder();
    private final ByteArrayOutputStream binaryBuffer = new ByteArrayOutputStream();
    private volatile RoundTracker activeRound;
    private volatile boolean closed = false;
    private volatile String errorMessage;

    void setActiveRound(RoundTracker tracker) {
      this.activeRound = tracker;
    }

    void clearActiveRound(RoundTracker tracker) {
      if (this.activeRound == tracker) {
        this.activeRound = null;
      }
    }

    JSONObject awaitHello(long timeoutMs) {
      try {
        return helloFuture.get(timeoutMs, TimeUnit.MILLISECONDS);
      } catch (Exception e) {
        return null;
      }
    }

    boolean isClosed() {
      return closed;
    }

    String firstError(String fallback) {
      return errorMessage != null && !errorMessage.isBlank() ? errorMessage : fallback;
    }

    @Override
    public void onOpen(WebSocket webSocket) {
      webSocket.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
      textBuffer.append(data);
      if (last) {
        String payload = textBuffer.toString();
        textBuffer.setLength(0);
        handleText(payload);
      }
      webSocket.request(1);
      return null;
    }

    private void handleText(String payload) {
      try {
        JSONObject json = JSON.parseObject(payload);
        if (json == null) {
          recordNonJsonError(payload);
          return;
        }
        String type = json.getString("type");
        if ("hello".equals(type)) {
          helloFuture.complete(json);
          return;
        }
        if ("error".equals(type) || "system".equals(type)) {
          errorMessage = payload;
        }
        RoundTracker round = this.activeRound;
        if (round != null) {
          round.onText(json);
        }
      } catch (Exception e) {
        recordNonJsonError(payload);
      }
    }

    private void recordNonJsonError(String payload) {
      if (errorMessage == null && payload != null && !payload.isBlank()) {
        errorMessage = payload;
      }
      if (!helloFuture.isDone()) {
        helloFuture.complete(null);
      }
    }

    @Override
    public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
      byte[] chunk = new byte[data.remaining()];
      data.get(chunk);
      binaryBuffer.write(chunk, 0, chunk.length);
      if (last) {
        byte[] full = binaryBuffer.toByteArray();
        binaryBuffer.reset();
        RoundTracker round = this.activeRound;
        if (round != null) {
          round.onBinary(full);
        }
      }
      webSocket.request(1);
      return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
      closed = true;
      if (errorMessage == null) {
        errorMessage = "WS closed (" + statusCode + "): " + reason;
      }
      helloFuture.complete(null);
      RoundTracker round = this.activeRound;
      if (round != null) {
        round.onClosed();
      }
      return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
      closed = true;
      errorMessage = error.getClass().getSimpleName() + ": " + error.getMessage();
      helloFuture.complete(null);
      RoundTracker round = this.activeRound;
      if (round != null) {
        round.onClosed();
      }
    }
  }
}
