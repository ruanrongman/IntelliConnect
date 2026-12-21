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
package top.rslly.iot.utility.smartVoice;

import cn.hutool.captcha.generator.RandomGenerator;
import com.alibaba.druid.sql.visitor.functions.Char;
import com.alibaba.fastjson.JSONObject;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import top.rslly.iot.models.AdminConfigEntity;
import top.rslly.iot.models.ProductAsrEntity;
import top.rslly.iot.services.AdminConfigServiceImpl;
import top.rslly.iot.dao.ProductAsrRepository;
import top.rslly.iot.utility.RedisUtil;
import top.rslly.iot.utility.ai.chain.Router;
import top.rslly.iot.utility.ai.mcp.McpProtocolDeal;
import top.rslly.iot.utility.ai.mcp.McpWebsocket;
import top.rslly.iot.utility.ai.tools.EmotionToolAsync;
import top.rslly.iot.utility.ai.tools.ToolPrefix;
import top.rslly.iot.utility.ai.voice.ASR.AsrServiceFactory;
import top.rslly.iot.utility.ai.voice.ASR.StreamingAsrService;
import top.rslly.iot.utility.ai.voice.ASR.StreamingAsrSession;
import top.rslly.iot.utility.ai.voice.AudioFrameDuration;
import top.rslly.iot.utility.ai.voice.AudioUtils;
import top.rslly.iot.utility.ai.voice.TTS.TtsOpusConfig;
import top.rslly.iot.utility.ai.voice.TTS.TtsServiceFactory;
import top.rslly.iot.utility.ai.voice.concentus.OpusDecoder;

import jakarta.annotation.PreDestroy;
import jakarta.websocket.Session;
import top.rslly.iot.utility.ai.voice.concentus.OpusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;

@Component
@Slf4j
public class XiaoZhiUtil {
  @Autowired
  private AsrServiceFactory asrServiceFactory;
  @Autowired
  private TtsServiceFactory ttsServiceFactory;
  @Autowired
  private TtsOpusConfig opusConfig = TtsOpusConfig.DEFAULT;
  @Autowired
  private EmotionToolAsync emotionToolAsync;
  @Autowired
  private Router router;
  @Autowired
  private RedisUtil redisUtil;
  @Autowired
  private McpProtocolDeal mcpProtocolDeal;
  @Autowired
  private AdminConfigServiceImpl adminConfigService;
  @Autowired
  private ProductAsrRepository productAsrRepository;
  @Autowired
  private RedisTemplate<String, byte[]> bytesRedisTemplate;
  @Autowired
  private RedisTemplate<String, Boolean> redisStateTemplate; // 用于记录TTS段落的处理状态
  @Autowired
  private RedisTemplate<String, String> redisStringTemplate;
  @Value("${ai.vision-explain-url}")
  private String visionExplainUrl;
  @Value("${ai.tts.skip-tool-prefix:true}")
  private boolean skipToolPrefix;
  @Value("${ai.detectRandom:false}")
  private boolean detectRandom;
  @Value("${ai.showThinking:false}")
  private boolean showThinking;
  @Value("${ai.tts.cache-expire-time}")
  private long ttsCacheExpireTime;
  private final ExecutorService routerExecutor = Executors.newVirtualThreadPerTaskExecutor();
  private final ExecutorService streamingAsrExecutor = Executors.newVirtualThreadPerTaskExecutor();
  // Holders and waiters keep the same lock alive until the last user leaves the cache key.
  private final Cache<String, ReentrantLock> ttsCacheLocks = CacheBuilder.newBuilder()
      .weakValues().build();
  private final ConcurrentHashMap<String, StreamingAsrState> streamingAsrStates =
      new ConcurrentHashMap<>();

  private final String STREAM_AUDIO_HANDLER_FLAG = "<|SAH|>";
  private final String STREAM_RESULT_HANDLER_FLAG = "<|SRH|>";
  private final String AUDIO_CONTENT_TOO_SHORT = "<|2SRT|>";
  private final String SSE_DONE_FLAG = "[DONE]";

  private record StreamingAsrState(long inputRound, StreamingAsrSession session,
      AtomicBoolean finishing) {}

  private enum TtsPlaybackType {
    AUDIO,
    TEXT,
    BASE,
    END
  }

  private record TtsPlaybackTask(TtsPlaybackType type, String content,
      BlockingQueue<byte[]> audioQueue, AtomicBoolean cancelled,
      TtsPrefetchWindow.Permit prefetchPermit) {
    private static TtsPlaybackTask audio(String text, BlockingQueue<byte[]> audioQueue,
        AtomicBoolean cancelled, TtsPrefetchWindow.Permit prefetchPermit) {
      return new TtsPlaybackTask(TtsPlaybackType.AUDIO, text, audioQueue, cancelled, prefetchPermit);
    }

    private static TtsPlaybackTask text(String text) {
      return new TtsPlaybackTask(TtsPlaybackType.TEXT, text, null, null, null);
    }

    private static TtsPlaybackTask base(String message) {
      return new TtsPlaybackTask(TtsPlaybackType.BASE, message, null, null, null);
    }

    private static TtsPlaybackTask end() {
      return new TtsPlaybackTask(TtsPlaybackType.END, null, null, null, null);
    }

    private void cancelSynthesis() {
      if (cancelled != null) {
        cancelled.set(true);
      }
      // Let the synthesis worker finish an in-progress JDBC/Redis operation before stopping.
      if (audioQueue != null) {
        audioQueue.clear();
        audioQueue.offer(new byte[0]);
      }
    }

    private void releasePrefetchSlot() {
      if (prefetchPermit != null) {
        prefetchPermit.close();
      }
    }
  }

  public void dealHello(String chatId, JSONObject helloObject, String token, Session source)
      throws IOException {
    if (chatId == null || helloObject == null) {
      log.error("dealHello参数错误: chatId={}, helloObject={}", chatId, helloObject);
      return;
    }

    Session session = XiaoZhiWebsocket.clients.get(chatId);
    if (session == null || !session.isOpen()) {
      log.error("WebSocket session不存在或已关闭: chatId={}", chatId);
      return;
    }

    boolean registering = chatId.startsWith("register");
    boolean supportsMcp = false;
    boolean supportsModernMcp = false;
    if (helloObject.get("features")instanceof JSONObject features) {
      supportsMcp = Boolean.TRUE.equals(features.get("mcp"));
      supportsModernMcp = Boolean.TRUE.equals(features.get("mcp_20260728"));
    }
    if (!registering && supportsModernMcp && session != source) {
      return;
    }
    if (!configureAudioParams(chatId, helloObject, session)) {
      return;
    }
    int frameDurationMs = AudioFrameDuration.resolveOutboundFrameDurationMs(chatId);
    int inboundSampleRate = AudioFrameDuration.resolveInboundSampleRate(chatId);
    int outboundSampleRate = AudioFrameDuration.resolveOutboundSampleRate(chatId);
    JSONObject audioParams = new JSONObject();
    audioParams.put("format", "opus");
    audioParams.put("sample_rate", inboundSampleRate);
    audioParams.put("download_sample_rate", outboundSampleRate);
    audioParams.put("channels", 1);
    audioParams.put("frame_duration", frameDurationMs);
    JSONObject hello = new JSONObject();
    hello.put("type", "hello");
    hello.put("transport", "websocket");
    hello.put("audio_params", audioParams);
    if (registering || !supportsModernMcp) {
      sendBase(chatId, hello.toJSONString());
      if (!registering && supportsMcp && visionExplainUrl != null && token != null) {
        mcpProtocolDeal.startDevice(McpWebsocket.DEVICE_SERVER_NAME, chatId, session, true,
            visionExplainUrl, token,
            () -> XiaoZhiWebsocket.clients.get(chatId) == session,
            message -> sendBase(chatId, message));
      }
      return;
    }

    XiaoZhiWebsocket.enqueueControlText(chatId, session, hello.toJSONString());
    mcpProtocolDeal.startDevice(McpWebsocket.DEVICE_SERVER_NAME, chatId, session,
        false, visionExplainUrl, token,
        () -> XiaoZhiWebsocket.clients.get(chatId) == session,
        message -> XiaoZhiWebsocket.enqueueControlText(chatId, session, message));
  }

  public void dealMcp(String chatId, JSONObject mcpObject, Session session) {
    if (mcpObject.get("payload")instanceof JSONObject payload) {
      mcpProtocolDeal.dealMcp(payload, McpWebsocket.DEVICE_SERVER_NAME, chatId, session);
    }
  }

  private boolean configureAudioParams(String chatId, JSONObject helloObject, Session session) {
    JSONObject audioParams = helloObject.getJSONObject("audio_params");
    int inboundSampleRate = readAudioParam(audioParams, "sample_rate",
        AudioFrameDuration.DEFAULT_SAMPLE_RATE);
    int outboundSampleRate = readAudioParam(audioParams, "download_sample_rate", inboundSampleRate);
    int frameDurationMs = readAudioParam(audioParams, "frame_duration",
        AudioFrameDuration.DEFAULT_FRAME_DURATION_MS);
    if (!AudioFrameDuration.isSupportedAudioParams(inboundSampleRate, frameDurationMs)
        || !AudioFrameDuration.isSupportedAudioParams(outboundSampleRate, frameDurationMs)) {
      closeForInvalidAudioParams(chatId, session,
          "不支持的音频参数 sample_rate=" + inboundSampleRate + ", download_sample_rate="
              + outboundSampleRate + ", frame_duration=" + frameDurationMs);
      return false;
    }
    XiaoZhiWebsocket.setInboundAudioParams(chatId, inboundSampleRate, frameDurationMs);
    XiaoZhiWebsocket.setOutboundSampleRate(chatId, outboundSampleRate);
    XiaoZhiWebsocket.setOutboundFrameDurationMs(chatId, frameDurationMs);
    return true;
  }

  private int readAudioParam(JSONObject audioParams, String key, int defaultValue) {
    if (audioParams == null || !audioParams.containsKey(key)) {
      return defaultValue;
    }
    try {
      Integer value = audioParams.getInteger(key);
      return value == null ? defaultValue : value;
    } catch (Exception e) {
      return Integer.MIN_VALUE;
    }
  }

  private void closeForInvalidAudioParams(String chatId, Session session, String reason) {
    log.warn("小智音频参数校验失败: chatId={}, reason={}", chatId, reason);
    try {
      if (session != null && session.isOpen()) {
        session.getBasicRemote().sendText(
            "{\"type\":\"error\",\"message\":\"" + reason + "\"}");
        session.close();
      }
    } catch (IOException e) {
      log.warn("关闭音频参数非法的小智会话失败: chatId={}, error={}", chatId, e.getMessage());
    }
  }

  public void destroyMcp(String chatId, Session session) {
    mcpProtocolDeal.destroyMcp(McpWebsocket.DEVICE_SERVER_NAME, chatId, session);
  }

  /**
   * ASR处理，同步方法，解码音频二进制流
   * 
   * @param audioList 音频流
   * @param detect 检测文本
   * @return 解码后的数据或Null
   * @throws OpusException Opus异常
   */
  public String ASRHandler(List<byte[]> audioList, String chatId, int productId, String... detect)
      throws OpusException, IOException {
    // 数据太短
    if (audioList.size() <= 20 && detect.length == 0)
      return AUDIO_CONTENT_TOO_SHORT;
    // 如果ASR服务没有启动成功，那么应当字节返回空
    if (asrServiceFactory == null)
      return null;
    // 已有检测文本
    if (detect.length != 0)
      return detect[0];
    String asrProvider = getProductAsrProvider(productId);
    var asrService = asrServiceFactory.getService(asrProvider);
    if (asrService == null)
      return null;
    // 构造解码器
    int sampleRate = AudioFrameDuration.resolveInboundSampleRate(chatId);
    OpusDecoder decoder = new OpusDecoder(sampleRate, 1);
    // 通过字节列表输出流构造字节列表并写入文件，完成WAV->PCM的转换
    ByteArrayOutputStream bos = new ByteArrayOutputStream();
    for (byte[] bytes : audioList) {
      if (bytes == null)
        continue;
      int frameSize = AudioFrameDuration.resolveInboundFrameSizeSamples(chatId);
      byte[] data_packet = new byte[frameSize * 2];
      int pcm_frame = decoder.decode(bytes, 0, bytes.length,
          data_packet, 0, frameSize, false);
      bos.write(data_packet, 0, pcm_frame * 2);
    }
    // 生成WAV文件
    Path tempFile = Files.createTempFile("audio_", ".wav");
    tempFile.toFile().deleteOnExit();
    try {
      Files.write(tempFile, bos.toByteArray());
      bos.close();
      // 读取WAV文件并使用ASR服务提取文本返回
      String ret = asrService.getTextRealtime(tempFile.toFile(), sampleRate, "pcm");
      if (StringUtils.isNotBlank(ret)) {
        return ret;
      }
      return null;
    } finally {
      closeQuietly(bos);
      deleteTempFileQuietly(tempFile);
    }
  }

  public boolean beginStreamingAsr(String chatId, int productId, long inputRound) {
    if (chatId == null || inputRound <= 0L || asrServiceFactory == null) {
      return false;
    }
    cancelStreamingAsr(chatId);
    String asrProvider = getProductAsrProvider(productId);
    StreamingAsrService streamingAsrService =
        asrServiceFactory.getStreamingService(asrProvider);
    if (streamingAsrService == null) {
      return false;
    }
    try {
      StreamingAsrSession session =
          streamingAsrService.startStreaming(chatId + "_round_" + inputRound);
      streamingAsrStates.put(chatId,
          new StreamingAsrState(inputRound, session, new AtomicBoolean(false)));
      return true;
    } catch (Exception e) {
      log.warn("启动ASR流式识别失败，将在输入结束后回退批量识别: chatId={}, inputRound={}",
          chatId, inputRound, e);
      return false;
    }
  }

  public boolean hasStreamingAsr(String chatId, long inputRound) {
    StreamingAsrState state = streamingAsrStates.get(chatId);
    return state != null && state.inputRound() == inputRound;
  }

  public boolean sendStreamingPcm(String chatId, long inputRound, byte[] pcmData) {
    StreamingAsrState state = streamingAsrStates.get(chatId);
    return state != null
        && state.inputRound() == inputRound
        && state.session().sendPcm(pcmData);
  }

  public boolean finishStreamingAsr(List<byte[]> audioSnapshot, String chatId, int productId,
      boolean isManual, long inputRound) {
    StreamingAsrState state = streamingAsrStates.get(chatId);
    if (state == null || state.inputRound() != inputRound) {
      return false;
    }
    if (!state.finishing().compareAndSet(false, true)) {
      return true;
    }
    List<byte[]> stableAudio = audioSnapshot == null ? List.of() : new ArrayList<>(audioSnapshot);
    if (stableAudio.size() <= 20) {
      if (streamingAsrStates.remove(chatId, state)) {
        state.session().cancel();
        CompletableFuture.runAsync(
            () -> dealWithAudio(stableAudio, chatId, productId, isManual, inputRound),
            streamingAsrExecutor);
      }
      return true;
    }
    CompletableFuture<String> finalResult;
    try {
      finalResult = state.session().finish();
    } catch (Exception e) {
      if (streamingAsrStates.remove(chatId, state)) {
        state.session().cancel();
        CompletableFuture.runAsync(() -> {
          if (XiaoZhiWebsocket.isCurrentInputRound(chatId, inputRound)) {
            log.warn("结束ASR流式识别失败，将回退批量识别: chatId={}, inputRound={}, error={}",
                chatId, inputRound, describeError(e));
            dealWithAudio(stableAudio, chatId, productId, isManual, inputRound);
          }
        }, streamingAsrExecutor);
      }
      return true;
    }
    finalResult.whenCompleteAsync((text, error) -> {
      if (!streamingAsrStates.remove(chatId, state)
          || !XiaoZhiWebsocket.isCurrentInputRound(chatId, inputRound)) {
        return;
      }
      if (isCancellation(error)) {
        return;
      }
      if (error != null || StringUtils.isBlank(text)) {
        log.warn("ASR流式识别失败，将回退批量识别: chatId={}, inputRound={}, error={}",
            chatId, inputRound, error == null ? "empty result" : describeError(error));
        dealWithAudio(stableAudio, chatId, productId, isManual, inputRound);
        return;
      }
      dealWithAudio(stableAudio, chatId, productId, isManual, inputRound, text);
    }, streamingAsrExecutor);
    return true;
  }

  public void cancelStreamingAsr(String chatId) {
    if (chatId == null) {
      return;
    }
    StreamingAsrState state = streamingAsrStates.remove(chatId);
    if (state != null) {
      state.session().cancel();
    }
  }

  private boolean isCancellation(Throwable error) {
    Throwable current = error;
    while (current != null) {
      if (current instanceof CancellationException) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }

  private String describeError(Throwable error) {
    if (error == null) {
      return "unknown error";
    }
    String message = error.getMessage();
    return StringUtils.isBlank(message)
        ? error.getClass().getSimpleName()
        : error.getClass().getSimpleName() + ": " + message;
  }

  private void closeQuietly(ByteArrayOutputStream bos) {
    if (bos == null) {
      return;
    }
    try {
      bos.close();
    } catch (IOException e) {
      log.debug("关闭音频缓冲流失败: {}", e.getMessage());
    }
  }

  private void deleteTempFileQuietly(Path tempFile) {
    if (tempFile == null) {
      return;
    }
    for (int i = 0; i < 5; i++) {
      try {
        if (!Files.exists(tempFile) || Files.deleteIfExists(tempFile)) {
          return;
        }
      } catch (IOException e) {
        if (i == 4) {
          log.warn("临时音频文件删除失败，将交给JVM退出时清理: {}", tempFile, e);
          return;
        }
        try {
          Thread.sleep(50L * (i + 1));
        } catch (InterruptedException interruptedException) {
          Thread.currentThread().interrupt();
          return;
        }
      }
    }
  }

  private void sendBase(String chatId, String msg) {
    sendBase(chatId, msg, XiaoZhiWebsocket.currentGeneration(chatId));
  }

  private void sendBase(String chatId, String msg, long generation) {
    XiaoZhiWebsocket.enqueueText(chatId, msg, generation);
  }

  /**
   * 消息太短或无法解析时的回复
   * 
   * @param chatId 聊天的ID
   */
  private void sendForUnclearMsg(String chatId) {
    sendForUnclearMsg(chatId, XiaoZhiWebsocket.currentGeneration(chatId));
  }

  private void sendForUnclearMsg(String chatId, long generation) {
    sendBase(chatId, XiaoZhiWebsocket.buildSttMessage("没听清楚，说太快了"), generation);
  }

  /**
   * 发送文本
   * 
   * @param chatId 聊天ID
   * @param text 需要发送的文本
   */
  private void sendText(String chatId, String text) {
    sendText(chatId, text, XiaoZhiWebsocket.currentGeneration(chatId));
  }

  private void sendText(String chatId, String text, long generation) {
    sendBase(chatId, XiaoZhiWebsocket.buildTtsSentenceStartMessage(text), generation);
  }

  /**
   * 发送助手正在思考的信息
   * 
   * @param chatId 聊天ID
   */
  private void sendWhenThinking(String chatId) {
    sendWhenThinking(chatId, XiaoZhiWebsocket.currentGeneration(chatId));
  }

  private void sendWhenThinking(String chatId, long generation) {
    sendText(chatId, "智能助手思考中", generation);
    JSONObject emotionObject = new JSONObject();
    emotionObject.put("type", "llm");
    emotionObject.put("text", "🤔");
    emotionObject.put("emotion", "thinking");
    sendBase(chatId, emotionObject.toJSONString(), generation);
  }

  private void sendTTSStart(String chatId) {
    sendTTSStart(chatId, XiaoZhiWebsocket.currentGeneration(chatId));
  }

  private void sendTTSStart(String chatId, long generation) {
    sendBase(chatId, "{\"type\":\"tts\",\"state\":\"start\"}", generation);
  }

  private void sendSTT(String chatId, String text) {
    sendSTT(chatId, text, XiaoZhiWebsocket.currentGeneration(chatId));
  }

  private void sendSTT(String chatId, String text, long generation) {
    sendBase(chatId, XiaoZhiWebsocket.buildSttMessage(text), generation);
  }

  /**
   * 发送结束信息
   * 
   * @param chatId 聊天ID
   */
  private void sendEndMsg(String chatId) {
    sendEndMsg(chatId, XiaoZhiWebsocket.currentGeneration(chatId));
  }

  private void sendEndMsg(String chatId, long generation) {
    XiaoZhiWebsocket.enqueueTtsStop(chatId, generation);
  }

  private void clearAudioHandlers(String chatId, long generation) {
    XiaoZhiWebsocket.finishAudioOutput(chatId, generation);
  }

  /**
   * 清空Redis历史缓存
   * 
   * @param chatId 对话ID
   */
  private void clearRedisCache(String chatId) {
    redisStringTemplate.delete(chatId);
    redisStateTemplate.delete(chatId + "_state");
  }

  public static String getShortHash(String input, int bytes) {
    try {
      MessageDigest md = MessageDigest.getInstance("MD5"); // 或 "SHA-1"
      byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
      // 截取前 bytes 个字节
      byte[] truncated = new byte[bytes];
      System.arraycopy(digest, 0, truncated, 0, bytes);
      // 转为十六进制字符串
      return new BigInteger(1, truncated).toString(16);
    } catch (Exception e) {
      throw new RuntimeException(e);
    }
  }

  private String getTtsCacheKey(String chatId, String text, int productId) {
    String voiceFingerprint = ttsServiceFactory == null
        ? "default"
        : ttsServiceFactory.getCacheFingerprint(productId);
    return getShortHash(text + "|sr=" + AudioFrameDuration.resolveOutboundSampleRate(chatId)
        + "|fd=" + AudioFrameDuration.resolveOutboundFrameDurationMs(chatId)
        + "|complexity=" + opusConfig.getComplexity()
        + "|voice=" + voiceFingerprint, 16);
  }

  private void enqueueTtsTask(BlockingQueue<TtsPlaybackTask> playbackTasks,
      TtsPrefetchWindow prefetchWindow, String chatId, String src, int productId,
      long generation) throws InterruptedException {
    TtsPrefetchWindow.Permit permit = prefetchWindow.acquire(
        () -> isTtsGenerationActive(chatId, generation));
    if (permit == null) {
      return;
    }

    BlockingQueue<byte[]> audioQueue = new LinkedBlockingQueue<>();
    AtomicBoolean cancelled = new AtomicBoolean();
    Thread synthesisThread = Thread.ofVirtual().unstarted(
        () -> asyncTTS(chatId, src, productId, generation, cancelled, audioQueue));
    TtsPlaybackTask task = TtsPlaybackTask.audio(src, audioQueue, cancelled, permit);
    boolean queued = false;
    try {
      if (!isTtsGenerationActive(chatId, generation)) {
        return;
      }
      playbackTasks.offer(task);
      queued = true;
      synthesisThread.start();
    } finally {
      if (!queued || synthesisThread.getState() == Thread.State.NEW) {
        playbackTasks.remove(task);
        task.cancelSynthesis();
        task.releasePrefetchSlot();
      }
    }
  }

  /**
   * 异步生成音频。实时帧写入当前句子的内存队列，完整结果成功后再发布到Redis缓存。
   */
  private void asyncTTS(String chatId, String src, int productId, long generation,
      AtomicBoolean cancelled, BlockingQueue<byte[]> audioQueue) {
    BooleanSupplier isActive = () -> !cancelled.get() && isTtsGenerationActive(chatId, generation);
    try {
      if (!isActive.getAsBoolean()) {
        return;
      }
      if (shouldSkipTts(src, skipToolPrefix) || !hasSpeakableContent(src)) {
        log.debug("跳过无效TTS文本: chatId={}, text={}", chatId, src);
        return;
      }
      String srcHash = getTtsCacheKey(chatId, src, productId);
      if (enqueueCachedAudio(srcHash, audioQueue, isActive)) {
        return;
      }

      ReentrantLock textLock = ttsCacheLocks.get(srcHash, ReentrantLock::new);
      while (!textLock.tryLock(100, TimeUnit.MILLISECONDS)) {
        if (!isActive.getAsBoolean()) {
          return;
        }
      }
      try {
        if (enqueueCachedAudio(srcHash, audioQueue, isActive)) {
          return;
        }
        if (!isActive.getAsBoolean()) {
          return;
        }

        List<byte[]> cacheFrames = new ArrayList<>();
        boolean success = ttsServiceFactory.streamTextAudio(chatId, src, productId, isActive,
            packet -> {
              if (!isActive.getAsBoolean() || packet == null || packet.length == 0) {
                return;
              }
              cacheFrames.add(packet);
              audioQueue.offer(packet);
            });
        if (!isActive.getAsBoolean()) {
          return;
        }
        if (!success || cacheFrames.isEmpty()) {
          log.warn("TTS结果为空，退化为文本输出: chatId={}, text={}", chatId, src);
          return;
        }

        List<byte[]> completeCache = new ArrayList<>(cacheFrames);
        completeCache.add(new byte[0]);
        bytesRedisTemplate.opsForList().leftPushAll(srcHash, completeCache);
        bytesRedisTemplate.expire(srcHash, ttsCacheExpireTime, TimeUnit.MILLISECONDS);
      } finally {
        textLock.unlock();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (Exception e) {
      if (isActive.getAsBoolean()) {
        log.error("异步TTS缓存失败: chatId={}, text={}, error={}", chatId, src, e.getMessage(), e);
      } else {
        log.debug("TTS任务已取消，chatId={}", chatId, e);
      }
    } finally {
      audioQueue.offer(new byte[0]);
    }
  }

  private boolean isTtsGenerationActive(String chatId, long generation) {
    Session session = XiaoZhiWebsocket.clients.get(chatId);
    return session != null && session.isOpen()
        && XiaoZhiWebsocket.isCurrentGeneration(chatId, generation)
        && !XiaoZhiWebsocket.isAbort.getOrDefault(chatId, false);
  }

  private boolean enqueueCachedAudio(String srcHash, BlockingQueue<byte[]> audioQueue,
      BooleanSupplier isActive) {
    if (!isActive.getAsBoolean()) {
      return true;
    }
    List<byte[]> cachedFrames = bytesRedisTemplate.opsForList().range(srcHash, 0, -1);
    if (cachedFrames == null || cachedFrames.isEmpty()) {
      return false;
    }

    boolean emitted = false;
    for (int i = cachedFrames.size() - 1; i >= 0; i--) {
      if (!isActive.getAsBoolean()) {
        return true;
      }
      byte[] frame = cachedFrames.get(i);
      if (frame == null || frame.length == 0) {
        continue;
      }
      audioQueue.offer(frame);
      emitted = true;
    }
    return emitted;
  }

  /**
   * 按句子入队顺序播放；每个句子的音频队列允许生产者边合成边写入。
   */
  private void streamRspResultHandler(String chatId, long generation,
      BlockingQueue<TtsPlaybackTask> playbackTasks) {
    try {
      if (!isTtsGenerationActive(chatId, generation)) {
        return;
      }
      redisStateTemplate.opsForHash().put(chatId + "_state", STREAM_RESULT_HANDLER_FLAG, true);
      while (isTtsGenerationActive(chatId, generation)) {
        TtsPlaybackTask task = playbackTasks.poll(100, TimeUnit.MILLISECONDS);
        if (task == null) {
          continue;
        }
        switch (task.type()) {
          case END -> {
            return;
          }
          case TEXT -> sendText(chatId, task.content(), generation);
          case BASE -> sendBase(chatId, task.content(), generation);
          case AUDIO -> {
            try {
              sendText(chatId, task.content(), generation);
              Session session = XiaoZhiWebsocket.clients.get(chatId);
              AudioUtils.asyncSendAudioQueue(chatId, session, task.audioQueue(), generation);
            } finally {
              task.cancelSynthesis();
              task.releasePrefetchSlot();
            }
          }
          default -> {
          }
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (Exception e) {
      log.error("结果处理线程出错", e);
    } finally {
      clearPendingPlaybackTasks(playbackTasks);
      if (XiaoZhiWebsocket.isCurrentGeneration(chatId, generation)
          || XiaoZhiWebsocket.currentGeneration(chatId) == 0L) {
        redisStateTemplate.opsForHash().put(chatId + "_state", STREAM_RESULT_HANDLER_FLAG, false);
      }
    }
  }

  private void clearPendingPlaybackTasks(BlockingQueue<TtsPlaybackTask> playbackTasks) {
    TtsPlaybackTask pendingTask;
    while ((pendingTask = playbackTasks.poll()) != null) {
      if (pendingTask.audioQueue() != null) {
        pendingTask.cancelSynthesis();
        pendingTask.releasePrefetchSlot();
      }
    }
  }

  private void clearAbandonedResponseQueue(String chatId, Queue<String> responseQueue,
      CompletableFuture<String> response) {
    Runnable clearQueue = () -> {
      if (responseQueue != null) {
        Router.queueMap.remove(chatId, responseQueue);
      } else if (XiaoZhiWebsocket.currentGeneration(chatId) == 0L) {
        Queue<String> queue = Router.queueMap.get(chatId);
        if (queue != null && XiaoZhiWebsocket.currentGeneration(chatId) == 0L) {
          Router.queueMap.remove(chatId, queue);
        }
      }
    };
    // The model may still be returning tool results or persisting history for this turn.
    if (response == null) {
      clearQueue.run();
    } else {
      response.whenComplete((result, error) -> clearQueue.run());
    }
  }

  /**
   * 流式返回的处理方法
   * 
   * @param chatId 对话ID
   * @param productId 产品ID
   * @param isManual 是否对讲机模式
   * @throws InterruptedException 由Thread.sleep抛出的异常
   */
  private void handlerStreamRsp(String chatId, int productId, boolean isManual,
      CompletableFuture<String> res, long generation) throws InterruptedException {
    if (!isTtsGenerationActive(chatId, generation)) {
      clearAbandonedResponseQueue(chatId, null, res);
      return;
    }
    clearRedisCache(chatId);
    if (!isTtsGenerationActive(chatId, generation)) {
      clearAbandonedResponseQueue(chatId, null, res);
      return;
    }
    String voiceContent = XiaoZhiWebsocket.voiceContent.get(chatId);
    Map<String, Object> emotionMessage = new HashMap<>();
    emotionMessage.put("chatId", chatId);
    var emotionRes = emotionToolAsync.run(voiceContent, emotionMessage);
    // 结果字符串构造器
    StringBuilder answerStrBuffer = new StringBuilder();
    boolean emotionFlag = false;
    this.sendTTSStart(chatId, generation);
    // 设置处理状态为true
    redisStateTemplate.opsForHash().put(chatId + "_state", STREAM_AUDIO_HANDLER_FLAG, true);
    BlockingQueue<TtsPlaybackTask> playbackTasks = new LinkedBlockingQueue<>();
    TtsPrefetchWindow prefetchWindow = new TtsPrefetchWindow();
    Thread playbackThread = Thread.ofVirtual().start(
        () -> streamRspResultHandler(chatId, generation, playbackTasks));
    Queue<String> responseQueue = null;
    try {
      while (true) {
        if (!isTtsGenerationActive(chatId, generation)) {
          break;
        }
        Queue<String> queue = Router.queueMap.get(chatId);
        if (!isTtsGenerationActive(chatId, generation)) {
          break;
        }
        if (queue != null) {
          responseQueue = queue;
        }
        if ((res == null || res.isDone()) && (queue == null || queue.isEmpty())) {
          break;
        }
        if (queue == null || queue.isEmpty()) {
          Thread.sleep(10);
          continue;
        }
        // 表情处理模块
        if (emotionRes != null && emotionRes.isDone() && !emotionFlag) {
          try {
            Map<String, String> emotionResult = emotionRes.get();
            if (emotionResult != null && !StringUtils.isEmpty(emotionResult.get("text"))) {
              JSONObject emotionObject = new JSONObject();
              emotionObject.put("type", "llm");
              emotionObject.put("text", emotionResult.get("emoji"));
              emotionObject.put("emotion", emotionResult.get("text"));
              playbackTasks.offer(TtsPlaybackTask.base(emotionObject.toJSONString()));
              emotionFlag = true;
            }
          } catch (Exception e) {
            log.error("处理表情响应出错：{}", e.getMessage());
          }
        }
        // SSE元素处理
        String element = queue.poll();
        if (element == null) {
          Thread.sleep(10);
          continue;
        }
        if (element.equals(SSE_DONE_FLAG)) {
          // 已经抵达最后一帧
          if (!answerStrBuffer.isEmpty()) {
            // 将之前累计的元素入队并交由转化线程处理，
            // 将构造器中缓存的部分交由虚拟线程处理
            String sentence = answerStrBuffer.toString();
            // 不允许处理空字符串
            if (StringUtils.isEmpty(sentence))
              break;
            if (StringUtils.isEmpty(SpeechText.removeEmoji(sentence)))
              break;
            enqueueTtsTask(playbackTasks, prefetchWindow, chatId, sentence, productId, generation);
            answerStrBuffer.setLength(0);
          }
          break;
        } else {
          // 判断是否存在标点，如果存在，则从将标点之前的已缓存元素构造字符串并入队，
          // 随后清空字符串构造器，将标点之后的部分存入构造器；如果不存在，则将整个元素
          // 加入构造器
          element = element.replace("\n", "");
          // 跳过工具前缀，直接发送文本但不进行TTS
          // trim后检查，如果匹配，跳过处理（原元素包含空格仍然需要发送原内容）
          if (shouldSkipTts(element.trim(), skipToolPrefix)) {
            playbackTasks.offer(TtsPlaybackTask.text(element));
            continue;
          }
          // 纯Emoji处理
          if (StringUtils.isEmpty(SpeechText.removeEmoji(element).trim())) {
            continue;
          }
          int pIdx = SpeechText.punctuationPosition(element);
          if (pIdx != -1) {
            String eBefore = element.substring(0, pIdx + 1);
            String eAfter = element.substring(pIdx + 1);
            answerStrBuffer.append(eBefore);
            String before = answerStrBuffer.toString();
            // 不允许向结果列表中写入空字符串
            if (StringUtils.isEmpty(before))
              continue;
            enqueueTtsTask(playbackTasks, prefetchWindow, chatId, before, productId, generation);
            answerStrBuffer.setLength(0);
            answerStrBuffer.append(eAfter);
          } else
            answerStrBuffer.append(element);
        }
      }
    } finally {
      playbackTasks.offer(TtsPlaybackTask.end());
      try {
        playbackThread.join();
      } finally {
        if (playbackThread.isAlive()) {
          clearPendingPlaybackTasks(playbackTasks);
          XiaoZhiWebsocket.cancelActivePlayback(chatId, generation);
          playbackTasks.offer(TtsPlaybackTask.end());
        }
        if (XiaoZhiWebsocket.isCurrentGeneration(chatId, generation)
            || XiaoZhiWebsocket.currentGeneration(chatId) == 0L) {
          redisStateTemplate.opsForHash().put(chatId + "_state", STREAM_AUDIO_HANDLER_FLAG, false);
        }
        if (XiaoZhiWebsocket.isCurrentGeneration(chatId, generation)) {
          this.clearAudioHandlers(chatId, generation);
        } else {
          clearAbandonedResponseQueue(chatId, responseQueue, res);
        }
      }
    }
  }

  private void handlerSyncRsp(String chatId, int productId, CompletableFuture<String> res,
      long generation)
      throws IOException, ExecutionException, InterruptedException {
    log.info("Sync Rsp");
    JSONObject emotionObject = new JSONObject();
    emotionObject.put("type", "llm");
    emotionObject.put("text", "😶");
    emotionObject.put("emotion", "neutral");

    sendBase(chatId, emotionObject.toJSONString(), generation);
    String answer = null;
    if (res != null) {
      answer = res.get();
    }
    if (!XiaoZhiWebsocket.isCurrentGeneration(chatId, generation)) {
      return;
    }
    if (StringUtils.isEmpty(answer)) {
      answer = "抱歉，我暂时无法理解您的问题。";
    }
    if (answer.length() > 500)
      answer = answer.substring(0, 500);
    if (!answer.isBlank()) {
      splitSentences(answer, chatId, productId, generation);
    }
    this.clearAudioHandlers(chatId, generation);
  }

  @Async("taskExecutor")
  public void dealWithAudio(List<byte[]> audioList, String chatId, int productId, boolean isManual,
      String... detect) {
    dealWithAudio(audioList, chatId, productId, isManual, 0L, detect);
  }

  @Async("taskExecutor")
  public void dealWithAudio(List<byte[]> audioList, String chatId, int productId, boolean isManual,
      long inputRound, String... detect) {
    if (audioList == null || chatId == null) {
      log.error("audioList或chatId为空，audioList: {}, chatId: {}", audioList, chatId);
      return;
    }
    List<byte[]> audioSnapshot = snapshotAudioList(audioList);
    if (detect.length == 0 && audioSnapshot.isEmpty()) {
      return;
    }
    long effectiveInputRound =
        inputRound > 0L ? inputRound : XiaoZhiWebsocket.beginInputRound(chatId);
    if (!XiaoZhiWebsocket.isCurrentInputRound(chatId, effectiveInputRound)) {
      log.debug("忽略过期音频处理结果: chatId={}, inputRound={}", chatId, effectiveInputRound);
      return;
    }
    if (!XiaoZhiWebsocket.tryClaimInputRound(chatId, effectiveInputRound)) {
      log.debug("忽略重复音频处理触发: chatId={}, inputRound={}", chatId, effectiveInputRound);
      return;
    }
    long generation = XiaoZhiWebsocket.nextGeneration(chatId, effectiveInputRound);
    if (generation == 0L) {
      return;
    }
    String text = "";
    try {
      text = ASRHandler(audioSnapshot, chatId, productId, detect);
    } catch (OpusException e) {
      log.error("Opus音频解码错误: {}", e.getMessage());
      return;
    } catch (Exception e) {
      log.error("ASR提取失败！错误：{}", e.getMessage());
      return;
    }
    if (!XiaoZhiWebsocket.isCurrentGeneration(chatId, generation)) {
      return;
    }
    // 如果ASR处理结果为空，通知用户并返回
    if (StringUtils.isEmpty(text)) {
      clearAudioList(audioList);
      this.sendForUnclearMsg(chatId, generation);
      this.clearAudioHandlers(chatId, generation);
      return;
    }
    // 如果音频太短，通知用户并返回
    if (text.equals(AUDIO_CONTENT_TOO_SHORT)) {
      trimAudioList(audioList, 10);
      this.sendForUnclearMsg(chatId, generation);
      this.clearAudioHandlers(chatId, generation);
      return;
    }
    sendSTT(chatId, text, generation);
    // Atomic update: compute combines get-and-put into single atomic operation
    final String finalText = text;
    XiaoZhiWebsocket.voiceContent.compute(chatId,
        (k, existing) -> existing == null ? finalText : existing + finalText);
    clearAudioList(audioList);
    // 到这里，voiceContent不可能为空
    if (showThinking)
      sendWhenThinking(chatId, generation);
    // 下面是TTS的部分
    String voiceContent = XiaoZhiWebsocket.voiceContent.get(chatId);
    CompletableFuture<String> res = null;
    // 首先获取router的结果
    if (router != null) {
      res = CompletableFuture.supplyAsync(
          () -> router.response(voiceContent, chatId, productId),
          routerExecutor);
    }
    boolean isStreamRsp = res != null && !res.isDone() ||
        Router.queueMap.containsKey(chatId) && Router.queueMap.get(chatId) != null;
    if (isStreamRsp) {
      try {
        this.handlerStreamRsp(chatId, productId, isManual, res, generation);
        return;
      } catch (InterruptedException e) {
        log.error("音频处理线程出错", e);
      }
    }
    // 非流式的处理方法
    try {
      handlerSyncRsp(chatId, productId, res, generation);
    } catch (Exception e) {
      log.error("音频处理出错", e);
    }
  }

  @PreDestroy
  public void shutdownExecutors() {
    List<StreamingAsrState> activeStates = new ArrayList<>(streamingAsrStates.values());
    streamingAsrStates.clear();
    activeStates.forEach(state -> state.session().cancel());
    streamingAsrExecutor.close();
    routerExecutor.close();
  }

  private List<byte[]> snapshotAudioList(List<byte[]> audioList) {
    synchronized (audioList) {
      return new ArrayList<>(audioList);
    }
  }

  private void clearAudioList(List<byte[]> audioList) {
    synchronized (audioList) {
      audioList.clear();
    }
  }

  private void trimAudioList(List<byte[]> audioList, int keepFrames) {
    synchronized (audioList) {
      int safeKeepFrames = Math.max(0, Math.min(keepFrames, audioList.size()));
      if (audioList.size() > safeKeepFrames) {
        audioList.subList(0, audioList.size() - safeKeepFrames).clear();
      }
    }
  }

  @Async("taskExecutor")
  public void dealDetect(String chatId, int productId, String text) throws IOException {
    if (chatId == null) {
      log.error("dealDetect参数错误: chatId is null");
      return;
    }

    if (!getDetectRandomConfig()) {
      dealWithAudio(new ArrayList<>(), chatId, productId, true, text);
      return;
    }

    Session session = XiaoZhiWebsocket.clients.get(chatId);
    if (session == null || !session.isOpen()) {
      log.error("WebSocket session不存在或已关闭: chatId={}", chatId);
      return;
    }

    long generation = XiaoZhiWebsocket.nextGeneration(chatId);
    sendTTSStart(chatId, generation);
    // 定义问候语列表
    List<String> greetings = Arrays.asList(
        "很高兴见到你",
        "你好啊",
        "我们又见面了",
        "最近可好?",
        "很高兴再次和你谈话",
        "在干嘛");

    // 生成随机索引
    Random random = new Random();

    String selectedGreeting = greetings.get(random.nextInt(greetings.size()));

    // 发送随机问候语
    if (ttsServiceFactory != null && selectedGreeting != null) {
      ttsServiceFactory.websocketAudioSync(selectedGreeting, session, chatId, productId,
          generation);
    }

    sendEndMsg(chatId, generation);
  }

  public void dealRegister(String chatId, int productId) throws IOException {
    if (chatId == null) {
      log.error("dealRegister参数错误: chatId is null");
      return;
    }

    RandomGenerator randomGenerator = new RandomGenerator("0123456789", 6);
    String code = randomGenerator.generate();
    String registerMsg = "请登录到控制面板添加设备，输入验证码" + code;

    Session session = XiaoZhiWebsocket.clients.get(chatId);
    if (session == null || !session.isOpen()) {
      log.error("WebSocket session不存在或已关闭: chatId={}", chatId);
      return;
    }

    String deviceId = XiaoZhiWebsocket.getDeviceId(session);
    if (redisUtil != null && deviceId != null && code != null) {
      redisUtil.set(code, deviceId, 60 * 5);
    }

    long generation = XiaoZhiWebsocket.nextGeneration(chatId);
    sendText(chatId, registerMsg, generation);
    sendTTSStart(chatId, generation);

    if (ttsServiceFactory != null) {
      ttsServiceFactory.websocketAudioSync(registerMsg, session, chatId, productId, generation);
    }

    sendEndMsg(chatId, generation);
  }

  // 分割句子
  private void splitSentences(String answer, String chatId, int productId, long generation)
      throws IOException {
    if (answer == null || chatId == null) {
      log.error("splitSentences参数错误: answer={}, chatId={}", answer, chatId);
      return;
    }

    String[] sentences = answer.split("(?<=[。？！；：])");
    for (String sentence : sentences) {
      if (!XiaoZhiWebsocket.isCurrentGeneration(chatId, generation)) {
        return;
      }
      if (sentence == null)
        continue;
      sentence = sentence.trim();
      Boolean isAborted = XiaoZhiWebsocket.isAbort.get(chatId);
      if (isAborted != null && isAborted) {
        return;
      }
      if (sentence.isEmpty())
        continue;
      JSONObject jsonObject = new JSONObject();
      jsonObject.put("type", "tts");
      jsonObject.put("state", "sentence_start");
      jsonObject.put("text", sentence);
      log.info(sentence);

      Session session = XiaoZhiWebsocket.clients.get(chatId);
      if (session != null && session.isOpen()) {
        sendBase(chatId, jsonObject.toJSONString(), generation);
        if (!shouldSkipTts(sentence, skipToolPrefix) && hasSpeakableContent(sentence)) {
          if (ttsServiceFactory != null) {
            ttsServiceFactory.websocketAudioSync(sentence, session, chatId, productId, generation);
          }
        }
      }
    }
  }

  private static boolean shouldSkipTts(String text, boolean globalSkipConfig) {
    if (!globalSkipConfig)
      return false;
    if (text == null)
      return false;
    return ToolPrefix.startsWithAnyPrefix(text);
  }

  private boolean hasSpeakableContent(String text) {
    if (text == null) {
      return false;
    }
    String normalized = SpeechText.removeEmoji(text).trim();
    if (normalized.isEmpty()) {
      return false;
    }
    for (int i = 0; i < normalized.length(); i++) {
      char ch = normalized.charAt(i);
      if (Character.isLetterOrDigit(ch)
          || Character.UnicodeScript.of(ch) == Character.UnicodeScript.HAN) {
        return true;
      }
    }
    return false;
  }

  static String resolveFinalVoiceAnswer(String finalAnswer, String pendingStreamText,
      boolean queuePlaybackDelivered) {
    if (!queuePlaybackDelivered) {
      return finalAnswer == null ? "" : finalAnswer;
    }
    return pendingStreamText == null ? "" : pendingStreamText;
  }

  private boolean getDetectRandomConfig() {
    try {
      if (adminConfigService != null) {
        List<AdminConfigEntity> configs = adminConfigService.findAllBySetKey("ai_detect_random");
        if (configs != null && !configs.isEmpty() && configs.get(0) != null) {
          String setValue = configs.get(0).getSetValue();
          if (setValue != null) {
            return Boolean.parseBoolean(setValue);
          }
        }
      }
    } catch (Exception e) {
      log.error("从数据库获取detectRandom配置失败", e);
    }
    // 数据库查不到时使用配置文件默认值
    return detectRandom;
  }

  private String getProductAsrProvider(int productId) {
    try {
      if (productAsrRepository != null) {
        List<ProductAsrEntity> productAsrList = productAsrRepository.findAllByProductId(productId);
        if (productAsrList != null && !productAsrList.isEmpty() && productAsrList.get(0) != null) {
          String asrName = productAsrList.get(0).getAsrName();
          if (asrName != null && !asrName.isEmpty()) {
            log.debug("产品 {} 使用数据库配置的ASR: {}", productId, asrName);
            return asrName;
          }
        }
      }
    } catch (Exception e) {
      log.error("从数据库获取产品ASR配置失败, productId: {}", productId, e);
    }
    // 数据库没有配置，返回null让AsrServiceFactory使用默认配置
    log.debug("产品 {} 没有数据库ASR配置，使用默认配置", productId);
    return null;
  }
}
