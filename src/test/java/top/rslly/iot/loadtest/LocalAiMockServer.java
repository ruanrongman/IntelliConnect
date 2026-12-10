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
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.websocket.Endpoint;
import jakarta.websocket.EndpointConfig;
import jakarta.websocket.MessageHandler;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerContainer;
import jakarta.websocket.server.ServerEndpointConfig;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.catalina.Context;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.websocket.server.WsSci;

/**
 * 本地零成本 Mock 上游 AI 服务（同时模拟 OpenAI 兼容 LLM、DashScope 流式/短录音 ASR、CosyVoice 与 Qwen-Audio 3.1 TTS）。
 *
 * <p>
 * 配合后端启动参数：
 * <ul>
 * <li>{@code --ai.dashscope-base-url=http://127.0.0.1:18080/compatible-mode}</li>
 * <li>{@code --ai.dashscope-sdk-base-url=http://127.0.0.1:18080}</li>
 * </ul>
 * 即可在不消耗任何上游 token 或音视频额度的情况下对小智后端进行高并发压测。
 */
public class LocalAiMockServer implements AutoCloseable {

  public record Config(
      String host,
      int port,
      long llmFirstTokenMs,
      long llmChunkMs,
      long asrLatencyMs,
      long ttsFirstChunkMs,
      long ttsChunkMs,
      int ttsAudioMs,
      double rateLimitRate,
      String asrTranscript,
      String llmReply) {

    public static Config defaults(int port) {
      return new Config("127.0.0.1", port, 40, 15, 30, 25, 10, 960, 0.0,
          "你好，请帮我测试一下本地高并发压测。",
          "收到，这是来自本地模拟大模型的流式回复。当前压测链路工作正常！");
    }

    public static Config parseArgs(String[] args) {
      Config d = defaults(18080);
      String host = d.host();
      int port = d.port();
      long llmFirstTokenMs = d.llmFirstTokenMs();
      long llmChunkMs = d.llmChunkMs();
      long asrLatencyMs = d.asrLatencyMs();
      long ttsFirstChunkMs = d.ttsFirstChunkMs();
      long ttsChunkMs = d.ttsChunkMs();
      int ttsAudioMs = d.ttsAudioMs();
      double rateLimitRate = d.rateLimitRate();
      String asrTranscript = d.asrTranscript();
      String llmReply = d.llmReply();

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
          case "--host" -> host = value;
          case "--port" -> port = Integer.parseInt(value);
          case "--llm-first-token-ms" -> llmFirstTokenMs = Math.max(0L, Long.parseLong(value));
          case "--llm-chunk-ms" -> llmChunkMs = Math.max(0L, Long.parseLong(value));
          case "--asr-latency-ms" -> asrLatencyMs = Math.max(0L, Long.parseLong(value));
          case "--tts-first-chunk-ms" -> ttsFirstChunkMs = Math.max(0L, Long.parseLong(value));
          case "--tts-chunk-ms" -> ttsChunkMs = Math.max(0L, Long.parseLong(value));
          case "--tts-audio-ms" -> ttsAudioMs = Math.max(120, Integer.parseInt(value));
          case "--rate-limit-rate" -> rateLimitRate =
              Math.max(0.0, Math.min(1.0, Double.parseDouble(value)));
          case "--asr-text" -> asrTranscript = value;
          case "--llm-reply" -> llmReply = value;
          default -> throw new IllegalArgumentException("Unknown argument: " + key);
        }
      }
      return new Config(host, port, llmFirstTokenMs, llmChunkMs, asrLatencyMs, ttsFirstChunkMs,
          ttsChunkMs, ttsAudioMs, rateLimitRate, asrTranscript, llmReply);
    }
  }

  public static final class Stats {
    public final AtomicLong llmRequests = new AtomicLong();
    public final AtomicLong asrShortRequests = new AtomicLong();
    public final AtomicLong asrStreamRequests = new AtomicLong();
    public final AtomicLong ttsWsRequests = new AtomicLong();
    public final AtomicLong ttsHttpRequests = new AtomicLong();
    public final AtomicLong rateLimitedRequests = new AtomicLong();
    public final AtomicInteger activeRequests = new AtomicInteger();

    public JSONObject toJson() {
      JSONObject json = new JSONObject();
      json.put("llmRequests", llmRequests.get());
      json.put("asrShortRequests", asrShortRequests.get());
      json.put("asrStreamRequests", asrStreamRequests.get());
      json.put("ttsWsRequests", ttsWsRequests.get());
      json.put("ttsHttpRequests", ttsHttpRequests.get());
      json.put("rateLimitedRequests", rateLimitedRequests.get());
      json.put("activeRequests", activeRequests.get());
      return json;
    }
  }

  private final Config config;
  private final Stats stats = new Stats();
  private final byte[] mockPcm16k;
  private Tomcat tomcat;
  private Path tempBaseDir;
  private int boundPort;

  public LocalAiMockServer(Config config) {
    this.config = config;
    this.mockPcm16k = generateTonePcm(16000, config.ttsAudioMs());
  }

  public static void main(String[] args) throws Exception {
    Config cfg = Config.parseArgs(args);
    LocalAiMockServer server = new LocalAiMockServer(cfg);
    server.start();
    Runtime.getRuntime().addShutdownHook(new Thread(server::close));
    System.out.println("====================================================================");
    System.out.printf(Locale.ROOT, "LocalAiMockServer started at http://%s:%d%n",
        cfg.host(), server.getPort());
    System.out.println("Endpoints:");
    System.out.printf(Locale.ROOT, "  LLM  : http://%s:%d/compatible-mode/v1/chat/completions%n",
        cfg.host(), server.getPort());
    System.out.printf(Locale.ROOT,
        "  HTTP : http://%s:%d/api/v1/services/aigc/multimodal-generation/generation%n",
        cfg.host(), server.getPort());
    System.out.printf(Locale.ROOT, "  WS   : ws://%s:%d/api-ws/v1/inference/%n",
        cfg.host(), server.getPort());
    System.out.printf(Locale.ROOT, "  Stats: http://%s:%d/mock/stats%n",
        cfg.host(), server.getPort());
    System.out.println("--------------------------------------------------------------------");
    System.out.println("Start IntelliConnect backend with:");
    System.out.printf(Locale.ROOT,
        "  --ai.dashscope-base-url=http://%s:%d/compatible-mode --ai.dashscope-sdk-base-url=http://%s:%d%n",
        cfg.host(), server.getPort(), cfg.host(), server.getPort());
    System.out.println("Press Ctrl+C to stop.");
    System.out.println("====================================================================");
    Thread.currentThread().join();
  }

  public void start() throws Exception {
    tempBaseDir = Files.createTempDirectory("local-ai-mock-tomcat-");
    tomcat = new Tomcat();
    tomcat.setBaseDir(tempBaseDir.toAbsolutePath().toString());
    tomcat.setHostname(config.host());
    tomcat.setPort(config.port());
    tomcat.getConnector().setProperty("address", config.host());
    tomcat.getConnector().setProperty("maxConnections", "8192");
    tomcat.getConnector().setProperty("acceptCount", "1024");
    tomcat.getConnector().getProtocolHandler()
        .setExecutor(Executors.newVirtualThreadPerTaskExecutor());

    Context ctx = tomcat.addContext("", tempBaseDir.toAbsolutePath().toString());
    ctx.addServletContainerInitializer(new WsSci(), Collections.emptySet());

    Tomcat.addServlet(ctx, "mockHttp", new MockHttpServlet(config, stats, mockPcm16k));
    ctx.addServletMappingDecoded("/*", "mockHttp");

    tomcat.start();
    boundPort = tomcat.getConnector().getLocalPort();

    ServerContainer wsContainer =
        (ServerContainer) ctx.getServletContext().getAttribute(ServerContainer.class.getName());
    wsContainer.setDefaultMaxBinaryMessageBufferSize(1024 * 1024);
    wsContainer.setDefaultMaxTextMessageBufferSize(1024 * 1024);

    ServerEndpointConfig.Configurator configurator = new ServerEndpointConfig.Configurator() {
      @Override
      @SuppressWarnings("unchecked")
      public <T> T getEndpointInstance(Class<T> endpointClass) {
        return (T) new DashScopeWsEndpoint(config, stats, mockPcm16k);
      }
    };
    wsContainer.addEndpoint(ServerEndpointConfig.Builder
        .create(DashScopeWsEndpoint.class, "/api-ws/v1/inference/")
        .configurator(configurator)
        .build());
    wsContainer.addEndpoint(ServerEndpointConfig.Builder
        .create(DashScopeWsEndpoint.class, "/api-ws/v1/inference")
        .configurator(configurator)
        .build());
  }

  public int getPort() {
    return boundPort;
  }

  public String baseHttpUrl() {
    return "http://" + config.host() + ":" + boundPort;
  }

  public String compatibleLlmBaseUrl() {
    return baseHttpUrl() + "/compatible-mode";
  }

  public Stats getStats() {
    return stats;
  }

  @Override
  public void close() {
    if (tomcat != null) {
      try {
        tomcat.stop();
        tomcat.destroy();
      } catch (Exception ignored) {
      }
      tomcat = null;
    }
    if (tempBaseDir != null) {
      try (var walk = Files.walk(tempBaseDir)) {
        walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
          try {
            Files.deleteIfExists(p);
          } catch (IOException ignored) {
          }
        });
      } catch (IOException ignored) {
      }
    }
  }

  private static boolean shouldRateLimit(Config config, Stats stats) {
    if (config.rateLimitRate() > 0.0
        && ThreadLocalRandom.current().nextDouble() < config.rateLimitRate()) {
      stats.rateLimitedRequests.incrementAndGet();
      return true;
    }
    return false;
  }

  private static void sleepQuietly(long ms) {
    if (ms <= 0) {
      return;
    }
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  static byte[] generateTonePcm(int sampleRate, int durationMs) {
    int totalSamples = (sampleRate * durationMs) / 1000;
    ByteBuffer buf = ByteBuffer.allocate(totalSamples * 2).order(ByteOrder.LITTLE_ENDIAN);
    for (int i = 0; i < totalSamples; i++) {
      double t = (double) i / sampleRate;
      double env = Math.min(1.0, Math.min(i / 200.0, (totalSamples - i) / 200.0));
      short sample = (short) Math.round(Math.sin(2.0 * Math.PI * 440.0 * t) * env * 8000.0);
      buf.putShort(sample);
    }
    return buf.array();
  }

  private static final class MockHttpServlet extends HttpServlet {
    private final Config config;
    private final Stats stats;
    private final byte[] mockPcm16k;

    MockHttpServlet(Config config, Stats stats, byte[] mockPcm16k) {
      this.config = config;
      this.stats = stats;
      this.mockPcm16k = mockPcm16k;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
      String path = req.getRequestURI();
      if ("/mock/stats".equals(path) || "/health".equals(path)) {
        resp.setStatus(200);
        resp.setContentType("application/json;charset=UTF-8");
        resp.getWriter().write(stats.toJson().toJSONString());
        return;
      }
      if (path.endsWith("/models")) {
        resp.setStatus(200);
        resp.setContentType("application/json;charset=UTF-8");
        resp.getWriter()
            .write("{\"object\":\"list\",\"data\":[{\"id\":\"mock-llm\",\"object\":\"model\"}]}");
        return;
      }
      resp.setStatus(404);
      resp.getWriter().write("{\"error\":\"Not found: " + path + "\"}");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
      String path = req.getRequestURI();
      stats.activeRequests.incrementAndGet();
      try {
        if (path.endsWith("/chat/completions")) {
          handleChatCompletions(req, resp);
        } else if (path.startsWith("/api/v1/services/")) {
          handleDashScopeMultimodal(req, resp);
        } else {
          System.err.println("LocalAiMockServer 404 POST " + path);
          resp.setStatus(404);
          resp.setContentType("application/json;charset=UTF-8");
          resp.getWriter().write("{\"error\":\"Unsupported mock path: " + path + "\"}");
        }
      } finally {
        stats.activeRequests.decrementAndGet();
      }
    }

    private void handleChatCompletions(HttpServletRequest req, HttpServletResponse resp)
        throws IOException {
      stats.llmRequests.incrementAndGet();
      if (shouldRateLimit(config, stats)) {
        resp.setStatus(429);
        resp.setContentType("application/json;charset=UTF-8");
        resp.getWriter().write(
            "{\"error\":{\"message\":\"Mock rate limit exceeded\",\"type\":\"rate_limit_error\",\"code\":\"429\"}}");
        return;
      }

      String body = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      JSONObject json = JSON.parseObject(body);
      boolean stream = json != null && Boolean.TRUE.equals(json.getBoolean("stream"));
      String model = json != null && json.getString("model") != null
          ? json.getString("model")
          : "mock-llm";
      String replyText = pickLlmReply(json, config.llmReply());
      String completionId = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "");
      long created = System.currentTimeMillis() / 1000L;

      sleepQuietly(config.llmFirstTokenMs());

      if (!stream) {
        JSONObject msg = new JSONObject();
        msg.put("role", "assistant");
        msg.put("content", replyText);
        JSONObject choice = new JSONObject();
        choice.put("index", 0);
        choice.put("message", msg);
        choice.put("finish_reason", "stop");
        JSONObject usage = new JSONObject();
        usage.put("prompt_tokens", 32);
        usage.put("completion_tokens", Math.max(1, replyText.length()));
        usage.put("total_tokens", 32 + Math.max(1, replyText.length()));
        JSONObject payload = new JSONObject();
        payload.put("id", completionId);
        payload.put("object", "chat.completion");
        payload.put("created", created);
        payload.put("model", model);
        payload.put("choices", List.of(choice));
        payload.put("usage", usage);

        resp.setStatus(200);
        resp.setContentType("application/json;charset=UTF-8");
        resp.getWriter().write(payload.toJSONString());
        return;
      }

      resp.setStatus(200);
      resp.setContentType("text/event-stream;charset=UTF-8");
      resp.setHeader("Cache-Control", "no-cache");
      PrintWriter writer = resp.getWriter();

      // 按短片段流式吐字，方便触发后端 SpeechText 分句和流式 TTS
      int step = Math.max(4, replyText.length() / 5);
      for (int i = 0; i < replyText.length(); i += step) {
        String piece = replyText.substring(i, Math.min(replyText.length(), i + step));
        JSONObject delta = new JSONObject();
        if (i == 0) {
          delta.put("role", "assistant");
        }
        delta.put("content", piece);
        JSONObject choice = new JSONObject();
        choice.put("index", 0);
        choice.put("delta", delta);
        choice.put("finish_reason", null);
        JSONObject chunk = new JSONObject();
        chunk.put("id", completionId);
        chunk.put("object", "chat.completion.chunk");
        chunk.put("created", created);
        chunk.put("model", model);
        chunk.put("choices", List.of(choice));

        writer.write("data: " + chunk.toJSONString() + "\n\n");
        writer.flush();
        sleepQuietly(config.llmChunkMs());
      }

      JSONObject finishChoice = new JSONObject();
      finishChoice.put("index", 0);
      finishChoice.put("delta", new JSONObject());
      finishChoice.put("finish_reason", "stop");
      JSONObject finishChunk = new JSONObject();
      finishChunk.put("id", completionId);
      finishChunk.put("object", "chat.completion.chunk");
      finishChunk.put("created", created);
      finishChunk.put("model", model);
      finishChunk.put("choices", List.of(finishChoice));
      writer.write("data: " + finishChunk.toJSONString() + "\n\n");
      writer.write("data: [DONE]\n\n");
      writer.flush();
    }

    private static String pickLlmReply(JSONObject req, String defaultReply) {
      if (req == null) {
        return defaultReply;
      }
      JSONArray messages = req.getJSONArray("messages");
      if (messages == null || messages.isEmpty()) {
        return defaultReply;
      }
      StringBuilder systemText = new StringBuilder();
      for (int i = 0; i < messages.size(); i++) {
        JSONObject m = messages.getJSONObject(i);
        if (m != null && "system".equalsIgnoreCase(m.getString("role"))) {
          String c = m.getString("content");
          if (c != null) {
            systemText.append(c).append('\n');
          }
        }
      }
      String sys = systemText.toString().toLowerCase(Locale.ROOT);
      if (sys.contains("emoji") || sys.contains("emotion")) {
        return "{\"emoji\":\"😊\",\"text\":\"happy\"}";
      }
      if (sys.contains("classifier") || sys.contains("意图") || sys.contains("classification")) {
        return "{\"thought\":\"mock chat\",\"action\":\"chat\"}";
      }
      return defaultReply;
    }

    private void handleDashScopeMultimodal(HttpServletRequest req, HttpServletResponse resp)
        throws IOException {
      String body = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      JSONObject json = JSON.parseObject(body);
      String model = json != null && json.getString("model") != null
          ? json.getString("model").toLowerCase(Locale.ROOT)
          : "";
      boolean sseEnabled = "enable".equalsIgnoreCase(req.getHeader("X-DashScope-SSE"));

      if (shouldRateLimit(config, stats)) {
        resp.setStatus(429);
        resp.setContentType("application/json;charset=UTF-8");
        resp.getWriter().write(
            "{\"code\":\"Throttling.RateQuota\",\"message\":\"Requests rate limit exceeded\"}");
        return;
      }

      if (model.contains("tts")) {
        stats.ttsHttpRequests.incrementAndGet();
        handleQwenHttpTts(resp, sseEnabled);
      } else {
        stats.asrShortRequests.incrementAndGet();
        sleepQuietly(config.asrLatencyMs());
        JSONObject sentence = new JSONObject();
        sentence.put("text", config.asrTranscript());
        JSONObject output = new JSONObject();
        output.put("sentence", sentence);
        JSONObject response = new JSONObject();
        response.put("request_id", UUID.randomUUID().toString());
        response.put("output", output);
        resp.setStatus(200);
        resp.setContentType("application/json;charset=UTF-8");
        resp.getWriter().write(response.toJSONString());
      }
    }

    private void handleQwenHttpTts(HttpServletResponse resp, boolean sseEnabled)
        throws IOException {
      String requestId = UUID.randomUUID().toString();
      sleepQuietly(config.ttsFirstChunkMs());

      if (!sseEnabled) {
        String encoded = Base64.getEncoder().encodeToString(mockPcm16k);
        JSONObject audio = new JSONObject();
        audio.put("id", "audio_" + requestId);
        audio.put("data", encoded);
        JSONObject output = new JSONObject();
        output.put("finish_reason", "stop");
        output.put("audio", audio);
        JSONObject payload = new JSONObject();
        payload.put("request_id", requestId);
        payload.put("output", output);
        resp.setStatus(200);
        resp.setContentType("application/json;charset=UTF-8");
        resp.getWriter().write(payload.toJSONString());
        return;
      }

      resp.setStatus(200);
      resp.setContentType("text/event-stream;charset=UTF-8");
      resp.setHeader("Cache-Control", "no-cache");
      PrintWriter writer = resp.getWriter();

      int chunkBytes = 3840; // 120ms @ 16kHz 16-bit mono
      int eventId = 1;
      for (int offset = 0; offset < mockPcm16k.length; offset += chunkBytes) {
        int end = Math.min(mockPcm16k.length, offset + chunkBytes);
        byte[] slice = new byte[end - offset];
        System.arraycopy(mockPcm16k, offset, slice, 0, slice.length);
        boolean isLast = end >= mockPcm16k.length;

        JSONObject audio = new JSONObject();
        audio.put("id", "audio_" + requestId);
        audio.put("data", Base64.getEncoder().encodeToString(slice));
        JSONObject output = new JSONObject();
        output.put("finish_reason", isLast ? "stop" : "null");
        output.put("audio", audio);
        JSONObject payload = new JSONObject();
        payload.put("request_id", requestId);
        payload.put("output", output);

        writer.write("id:" + (eventId++) + "\n");
        writer.write("event:result\n");
        writer.write("data:" + payload.toJSONString() + "\n\n");
        writer.flush();
        if (!isLast) {
          sleepQuietly(config.ttsChunkMs());
        }
      }
    }
  }

  public static final class DashScopeWsEndpoint extends Endpoint {
    private final Config config;
    private final Stats stats;
    private final byte[] mockPcm16k;
    private volatile String taskId;
    private volatile String taskType; // "asr" or "tts"
    private volatile boolean ttsSynthesized = false;

    public DashScopeWsEndpoint(Config config, Stats stats, byte[] mockPcm16k) {
      this.config = config;
      this.stats = stats;
      this.mockPcm16k = mockPcm16k;
    }

    @Override
    public void onOpen(Session session, EndpointConfig endpointConfig) {
      session.addMessageHandler(String.class, text -> onTextMessage(session, text));
      session.addMessageHandler(byte[].class, bytes -> {
        // 接收客户端流式上传的 PCM 音频帧（Mock 无需真实解码）
      });
    }

    private void onTextMessage(Session session, String text) {
      try {
        JSONObject msg = JSON.parseObject(text);
        if (msg == null) {
          return;
        }
        JSONObject header = msg.getJSONObject("header");
        JSONObject payload = msg.getJSONObject("payload");
        String action = header != null ? header.getString("action") : "";
        String reqTaskId = header != null && header.getString("task_id") != null
            ? header.getString("task_id")
            : UUID.randomUUID().toString();

        switch (action) {
          case "run-task" -> {
            this.taskId = reqTaskId;
            String task = payload != null && payload.getString("task") != null
                ? payload.getString("task").toLowerCase(Locale.ROOT)
                : "";
            String model = payload != null && payload.getString("model") != null
                ? payload.getString("model").toLowerCase(Locale.ROOT)
                : "";
            this.taskType = (task.contains("tts") || model.contains("cosyvoice")
                || model.contains("tts")) ? "tts" : "asr";
            this.ttsSynthesized = false;

            if (shouldRateLimit(config, stats)) {
              sendTaskFailed(session, reqTaskId, "Throttling.RateQuota",
                  "Mock DashScope rate limit exceeded");
              return;
            }
            if ("tts".equals(taskType)) {
              stats.ttsWsRequests.incrementAndGet();
            } else {
              stats.asrStreamRequests.incrementAndGet();
            }
            sendEvent(session, reqTaskId, "task-started", new JSONObject());
          }
          case "continue-task" -> {
            if ("tts".equals(taskType)) {
              emitTtsAudio(session);
            }
          }
          case "finish-task" -> {
            if ("tts".equals(taskType)) {
              if (!ttsSynthesized) {
                emitTtsAudio(session);
              }
              sendEvent(session, this.taskId != null ? this.taskId : reqTaskId,
                  "task-finished", new JSONObject());
            } else {
              sleepQuietly(config.asrLatencyMs());
              JSONObject sentence = new JSONObject();
              sentence.put("begin_time", 0);
              sentence.put("end_time", 1200);
              sentence.put("text", config.asrTranscript());
              sentence.put("sentence_end", true);
              JSONObject output = new JSONObject();
              output.put("sentence", sentence);
              JSONObject eventPayload = new JSONObject();
              eventPayload.put("output", output);
              String tid = this.taskId != null ? this.taskId : reqTaskId;
              sendEvent(session, tid, "result-generated", eventPayload);
              sendEvent(session, tid, "task-finished", new JSONObject());
            }
          }
          default -> {
          }
        }
      } catch (Exception ignored) {
      }
    }

    private void emitTtsAudio(Session session) throws IOException {
      ttsSynthesized = true;
      sleepQuietly(config.ttsFirstChunkMs());
      int chunkBytes = 3840; // 120ms @ 16kHz 16-bit mono
      for (int offset = 0; offset < mockPcm16k.length; offset += chunkBytes) {
        if (!session.isOpen()) {
          return;
        }
        int end = Math.min(mockPcm16k.length, offset + chunkBytes);
        ByteBuffer slice = ByteBuffer.wrap(mockPcm16k, offset, end - offset);
        synchronized (session) {
          session.getBasicRemote().sendBinary(slice);
        }
        if (end < mockPcm16k.length) {
          sleepQuietly(config.ttsChunkMs());
        }
      }
    }

    private void sendEvent(Session session, String tid, String event, JSONObject payload)
        throws IOException {
      if (!session.isOpen()) {
        return;
      }
      JSONObject header = new JSONObject();
      header.put("task_id", tid);
      header.put("event", event);
      header.put("attributes", Map.of());
      JSONObject msg = new JSONObject();
      msg.put("header", header);
      msg.put("payload", payload);
      synchronized (session) {
        session.getBasicRemote().sendText(msg.toJSONString());
      }
    }

    private void sendTaskFailed(Session session, String tid, String errorCode, String errorMessage)
        throws IOException {
      if (!session.isOpen()) {
        return;
      }
      JSONObject header = new JSONObject();
      header.put("task_id", tid);
      header.put("event", "task-failed");
      header.put("error_code", errorCode);
      header.put("error_message", errorMessage);
      JSONObject msg = new JSONObject();
      msg.put("header", header);
      msg.put("payload", new JSONObject());
      synchronized (session) {
        session.getBasicRemote().sendText(msg.toJSONString());
      }
    }
  }

  private static void printUsage() {
    System.out.println("""
        Usage: LocalAiMockServer [options]
          --host <ip>                  Bind host (default: 127.0.0.1)
          --port <int>                 Bind port (default: 18080)
          --llm-first-token-ms <long>  Simulated LLM TTFT ms (default: 40)
          --llm-chunk-ms <long>        Delay between LLM SSE chunks ms (default: 15)
          --asr-latency-ms <long>      Simulated ASR recognition latency ms (default: 30)
          --tts-first-chunk-ms <long>  Simulated TTS first audio chunk latency ms (default: 25)
          --tts-chunk-ms <long>        Delay between TTS PCM chunks ms (default: 10)
          --tts-audio-ms <int>         Generated mock TTS audio duration ms (default: 960)
          --rate-limit-rate <0.0-1.0>  Probability of returning 429/Throttling (default: 0.0)
          --asr-text <string>          Transcript text returned by Mock ASR
          --llm-reply <string>         Reply text returned by Mock LLM
        """);
  }
}
