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

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.google.common.util.concurrent.Striped;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import top.rslly.iot.config.WebSocketConfig;
import top.rslly.iot.services.SafetyServiceImpl;
import top.rslly.iot.services.agent.OtaXiaozhiServiceImpl;
import top.rslly.iot.services.thingsModel.ProductServiceImpl;
import top.rslly.iot.utility.ai.chain.Router;
import top.rslly.iot.utility.ai.voice.AudioFrameDuration;
import top.rslly.iot.utility.ai.voice.SlieroVadListener;
import top.rslly.iot.utility.ai.voice.TTS.Text2audio;
import top.rslly.iot.utility.ai.voice.TTS.TtsServiceFactory;
import top.rslly.iot.utility.ai.voice.concentus.OpusDecoder;

import jakarta.annotation.PreDestroy;
import jakarta.websocket.*;
import jakarta.websocket.server.PathParam;
import jakarta.websocket.server.ServerEndpoint;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Lock;

@ServerEndpoint(value = "/xiaozhi/v1/{chatId}", configurator = WebSocketConfig.class)
@Component
@Slf4j
public class XiaoZhiWebsocket {
  public static final Map<String, Session> clients = new ConcurrentHashMap<>();
  public static final Map<String, String> voiceContent = new ConcurrentHashMap<>();
  private static final Map<String, ByteArrayOutputStream> pcmVadBuffer = new ConcurrentHashMap<>();
  private static final Map<String, OpusDecoder> opusDecoderMap = new ConcurrentHashMap<>();
  private static final Map<String, OpusDecoder> vadOpusDecoderMap = new ConcurrentHashMap<>();
  private static final Map<String, Integer> inboundFrameDurationMap = new ConcurrentHashMap<>();
  private static final Map<String, Integer> inboundSampleRateMap = new ConcurrentHashMap<>();
  private static final Map<String, Integer> outboundFrameDurationMap = new ConcurrentHashMap<>();
  private static final Map<String, Integer> outboundSampleRateMap = new ConcurrentHashMap<>();
  public static final Map<String, Boolean> isAbort = new ConcurrentHashMap<>();
  public static final Map<String, Boolean> haveVoice = new ConcurrentHashMap<>();
  private static final ConcurrentHashMap<String, SendContext> sendContexts =
      new ConcurrentHashMap<>();
  private static final Striped<Lock> sessionLocks = Striped.lock(64);
  private static final AtomicLong roundSequence = new AtomicLong();
  private static final ExecutorService sendExecutor = Executors.newVirtualThreadPerTaskExecutor();

  public enum OutboundMessageType {
    TEXT,
    CONTROL,
    BINARY,
    CLOSE
  }

  public static final class OutboundMessage {
    private final OutboundMessageType type;
    private final String text;
    private final byte[] binary;
    private final long generation;
    private final boolean priority;
    private final Session targetSession;

    private OutboundMessage(OutboundMessageType type, String text, byte[] binary, long generation,
        boolean priority, Session targetSession) {
      this.type = type;
      this.text = text;
      this.binary = binary;
      this.generation = generation;
      this.priority = priority;
      this.targetSession = targetSession;
    }

    public static OutboundMessage text(String text, long generation) {
      return new OutboundMessage(OutboundMessageType.TEXT, text, null, generation, false, null);
    }

    public static OutboundMessage priorityText(String text, long generation) {
      return new OutboundMessage(OutboundMessageType.TEXT, text, null, generation, true, null);
    }

    private static OutboundMessage controlText(Session session, String text) {
      return new OutboundMessage(OutboundMessageType.CONTROL, text, null, 0L, false, session);
    }

    public static OutboundMessage binary(byte[] binary, long generation) {
      return new OutboundMessage(OutboundMessageType.BINARY, null, binary, generation, false, null);
    }

    public static OutboundMessage close(long generation) {
      return new OutboundMessage(OutboundMessageType.CLOSE, null, null, generation, false, null);
    }
  }

  public static final class SendContext {
    private final LinkedBlockingDeque<OutboundMessage> queue = new LinkedBlockingDeque<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean workerStarted = new AtomicBoolean(false);
    private final AtomicLong generation = new AtomicLong(roundSequence.incrementAndGet());
    private final AtomicLong stopGeneration = new AtomicLong(-1L);
    private final AtomicLong inputRound = new AtomicLong(0L);
    private final AtomicLong claimedInputRound = new AtomicLong(-1L);
  }

  /**
   * Track active playback session for each chatId to prevent audio overlap
   */
  public static class PlaybackSession {
    public final Thread playbackThread;
    public final BlockingQueue<byte[]> audioQueue;
    public final AtomicBoolean isCancelled;
    public final long generation;

    public PlaybackSession(Thread playbackThread, BlockingQueue<byte[]> audioQueue,
        long generation) {
      this.playbackThread = playbackThread;
      this.audioQueue = audioQueue;
      this.isCancelled = new AtomicBoolean(false);
      this.generation = generation;
    }
  }

  public static final Map<String, PlaybackSession> activePlayback = new ConcurrentHashMap<>();
  private static volatile SafetyServiceImpl safetyService;
  private static volatile TtsServiceFactory ttsServiceFactory;
  private static volatile ProductServiceImpl productService;
  private static volatile XiaoZhiUtil xiaoZhiUtil;
  private static volatile OtaXiaozhiServiceImpl otaXiaozhiService;
  public static final AtomicBoolean isSystemShuttingDown = new AtomicBoolean(false);
  // 改为静态Map，为每个会话维护独立的VAD监听器实例
  private static final Map<String, SlieroVadListener> vadListenerMap = new ConcurrentHashMap<>();
  // 记录最近一次有效交互时间，用于空闲超时判断
  private static final Map<String, Long> lastInteractionTimeMap = new ConcurrentHashMap<>();
  private final List<byte[]> audioList = Collections.synchronizedList(new ArrayList<>());
  private final Deque<byte[]> asrPreRoll = new ArrayDeque<>();
  private String chatId;
  private int productId;
  private boolean isManual = true;
  private boolean isRealTime = false;
  private long activeInputRound = 0L;

  // 使用静态变量存储配置
  private static long TIMEOUT_NORMAL = 60; // 默认60秒
  private static long TIMEOUT_REALTIME = 120; // 默认120秒

  // 通过静态setter注入配置
  @Value("${ai.vad.timeout:60}")
  public void setTimeoutNormal(long timeout) {
    XiaoZhiWebsocket.TIMEOUT_NORMAL = timeout;
  }

  @Value("${ai.vad.timeoutRealtime:120}")
  public void setTimeoutRealtime(long timeout) {
    XiaoZhiWebsocket.TIMEOUT_REALTIME = timeout;
  }

  @Autowired
  public void setTtsServiceFactory(TtsServiceFactory ttsServiceFactory) {
    if (XiaoZhiWebsocket.ttsServiceFactory == null) {
      XiaoZhiWebsocket.ttsServiceFactory = ttsServiceFactory;
    }
  }

  @Autowired
  public void setOtaXiaozhiService(OtaXiaozhiServiceImpl otaXiaozhiService) {
    if (XiaoZhiWebsocket.otaXiaozhiService == null) {
      XiaoZhiWebsocket.otaXiaozhiService = otaXiaozhiService;
    }
  }

  @Autowired
  public void setXiaoZhiUtil(XiaoZhiUtil xiaoZhiUtil) {
    if (XiaoZhiWebsocket.xiaoZhiUtil == null) {
      XiaoZhiWebsocket.xiaoZhiUtil = xiaoZhiUtil;
    }
  }

  @Autowired
  public void setSafetyService(SafetyServiceImpl safetyService) {
    if (XiaoZhiWebsocket.safetyService == null) {
      XiaoZhiWebsocket.safetyService = safetyService;
    }
  }

  @Autowired
  public void setProductService(ProductServiceImpl productService) {
    if (XiaoZhiWebsocket.productService == null) {
      XiaoZhiWebsocket.productService = productService;
    }
  }

  private static SendContext getActiveSendContext(String chatId) {
    SendContext context = chatId == null ? null : sendContexts.get(chatId);
    return context != null && !context.closed.get() ? context : null;
  }

  public static void initSendContext(String chatId) {
    if (chatId == null) {
      return;
    }
    SendContext context = new SendContext();
    SendContext previous = sendContexts.put(chatId, context);
    if (previous != null) {
      previous.closed.set(true);
      previous.queue.clear();
    }
    startSendWorker(chatId, context);
  }

  public static void closeSendContext(String chatId) {
    if (chatId == null) {
      return;
    }
    SendContext context = sendContexts.remove(chatId);
    if (context != null) {
      context.closed.set(true);
      context.queue.clear();
    }
  }

  public static long currentGeneration(String chatId) {
    SendContext context = getActiveSendContext(chatId);
    return context == null ? 0L : context.generation.get();
  }

  public static long nextGeneration(String chatId) {
    return nextGeneration(chatId, 0L);
  }

  public static long nextGeneration(String chatId, long inputRound) {
    if (chatId == null) {
      return 0L;
    }
    Lock lock = sessionLocks.get(chatId);
    lock.lock();
    try {
      SendContext context = getActiveSendContext(chatId);
      if (context == null || inputRound > 0L && context.inputRound.get() != inputRound) {
        return 0L;
      }
      return advanceGeneration(chatId, context);
    } finally {
      lock.unlock();
    }
  }

  private static long advanceGeneration(String chatId, SendContext context) {
    long generation = roundSequence.incrementAndGet();
    context.generation.set(generation);
    context.queue.removeIf(message -> message.type != OutboundMessageType.CONTROL
        && message.generation != generation);
    cancelActivePlayback(chatId);
    return generation;
  }

  public static boolean isCurrentGeneration(String chatId, long generation) {
    return generation > 0L && generation == currentGeneration(chatId);
  }

  public static long beginInputRound(String chatId) {
    SendContext context = getActiveSendContext(chatId);
    return context == null ? 0L
        : context.inputRound.updateAndGet(previous -> roundSequence.incrementAndGet());
  }

  public static boolean isCurrentInputRound(String chatId, long inputRound) {
    if (chatId == null || inputRound <= 0L) {
      return false;
    }
    SendContext context = getActiveSendContext(chatId);
    return context != null && context.inputRound.get() == inputRound;
  }

  public static boolean tryClaimInputRound(String chatId, long inputRound) {
    if (chatId == null || inputRound <= 0L) {
      return false;
    }
    SendContext context = getActiveSendContext(chatId);
    if (context == null || context.inputRound.get() != inputRound) {
      return false;
    }
    while (true) {
      long claimedRound = context.claimedInputRound.get();
      if (claimedRound >= inputRound) {
        return false;
      }
      if (context.claimedInputRound.compareAndSet(claimedRound, inputRound)) {
        return true;
      }
    }
  }

  public static void enqueueText(String chatId, String message) {
    enqueueText(chatId, message, currentGeneration(chatId));
  }

  public static void enqueueText(String chatId, String message, long generation) {
    if (message == null) {
      return;
    }
    enqueue(chatId, OutboundMessage.text(message, generation));
  }

  static void enqueueControlText(String chatId, Session session, String message)
      throws IOException {
    SendContext context = sendContexts.get(chatId);
    if (context == null || context.closed.get() || session == null || clients.get(chatId) != session
        || !session.isOpen()) {
      throw new IOException("XiaoZhi WebSocket connection is closed");
    }
    context.queue.offerLast(OutboundMessage.controlText(session, message));
    startSendWorker(chatId, context);
  }

  public static String buildTtsSentenceStartMessage(String text) {
    JSONObject jsonObject = new JSONObject();
    jsonObject.put("type", "tts");
    jsonObject.put("state", "sentence_start");
    jsonObject.put("text", text);
    return jsonObject.toJSONString();
  }

  public static String buildSttMessage(String text) {
    JSONObject jsonObject = new JSONObject();
    jsonObject.put("type", "stt");
    jsonObject.put("text", text);
    return jsonObject.toJSONString();
  }

  public static void enqueueBinary(String chatId, ByteBuffer data, long generation) {
    if (data == null) {
      return;
    }
    ByteBuffer duplicate = data.duplicate();
    byte[] bytes = new byte[duplicate.remaining()];
    duplicate.get(bytes);
    enqueue(chatId, OutboundMessage.binary(bytes, generation));
  }

  public static void enqueueClose(String chatId, long generation) {
    enqueue(chatId, OutboundMessage.close(generation));
  }

  public static void enqueueTtsStop(String chatId) {
    enqueueTtsStop(chatId, currentGeneration(chatId));
  }

  public static void enqueueTtsStop(String chatId, long generation) {
    enqueueTtsStop(chatId, generation, false);
  }

  private static void enqueueTtsStop(String chatId, long generation, boolean interrupted) {
    SendContext context = getActiveSendContext(chatId);
    if (context == null || context.generation.get() != generation) {
      return;
    }
    if (context.stopGeneration.getAndAccumulate(generation, Math::max) >= generation) {
      return;
    }
    // Registration closes immediately and legacy clients expect stop ahead of queued prompt text.
    boolean legacyPrompt = chatId.startsWith("register") && context.queue.stream()
        .noneMatch(message -> message.type == OutboundMessageType.BINARY);
    String stop = "{\"type\":\"tts\",\"state\":\"stop\"}";
    enqueue(chatId, interrupted || legacyPrompt ? OutboundMessage.priorityText(stop, generation)
        : OutboundMessage.text(stop, generation));
  }

  public static void setOutboundFrameDurationMs(String chatId, int frameDurationMs) {
    if (chatId != null) {
      outboundFrameDurationMap.put(chatId, frameDurationMs);
    }
  }

  public static Integer getOutboundFrameDurationMs(String chatId) {
    return chatId == null ? null : outboundFrameDurationMap.get(chatId);
  }

  public static void setOutboundSampleRate(String chatId, int sampleRate) {
    if (chatId != null) {
      outboundSampleRateMap.put(chatId, sampleRate);
    }
  }

  public static Integer getOutboundSampleRate(String chatId) {
    return chatId == null ? null : outboundSampleRateMap.get(chatId);
  }

  public static void setInboundAudioParams(String chatId, int sampleRate, int frameDurationMs) {
    if (chatId != null) {
      inboundSampleRateMap.put(chatId, sampleRate);
      inboundFrameDurationMap.put(chatId, frameDurationMs);
      opusDecoderMap.remove(chatId);
      vadOpusDecoderMap.remove(chatId);
      pcmVadBuffer.remove(chatId);
    }
  }

  public static Integer getInboundSampleRate(String chatId) {
    return chatId == null ? null : inboundSampleRateMap.get(chatId);
  }

  public static Integer getInboundFrameDurationMs(String chatId) {
    return chatId == null ? null : inboundFrameDurationMap.get(chatId);
  }

  public static long abortCurrentOutput(String chatId) {
    if (chatId == null) {
      return 0L;
    }
    Lock lock = sessionLocks.get(chatId);
    lock.lock();
    try {
      SendContext context = getActiveSendContext(chatId);
      if (context == null) {
        return 0L;
      }
      isAbort.put(chatId, true);
      haveVoice.put(chatId, false);
      long generation = advanceGeneration(chatId, context);
      enqueueTtsStop(chatId, generation, true);
      return generation;
    } finally {
      lock.unlock();
    }
  }

  public static void finishAudioOutput(String chatId, long generation) {
    if (chatId == null) {
      return;
    }
    Lock lock = sessionLocks.get(chatId);
    lock.lock();
    try {
      if (!isCurrentGeneration(chatId, generation)) {
        return;
      }
      haveVoice.put(chatId, false);
      isAbort.put(chatId, false);
      Router.queueMap.remove(chatId);
      enqueueTtsStop(chatId, generation);
      voiceContent.put(chatId, "");
    } finally {
      lock.unlock();
    }
  }

  private static void enqueue(String chatId, OutboundMessage message) {
    if (chatId == null || message == null) {
      return;
    }
    Session session = clients.get(chatId);
    if (session == null || !session.isOpen()) {
      return;
    }
    SendContext context = getActiveSendContext(chatId);
    if (context == null || context.generation.get() != message.generation) {
      return;
    }
    if (message.priority) {
      context.queue.offerFirst(message);
    } else {
      context.queue.offerLast(message);
    }
    startSendWorker(chatId, context);
  }

  private static void startSendWorker(String chatId, SendContext context) {
    if (context.workerStarted.compareAndSet(false, true)) {
      sendExecutor.execute(() -> drainSendQueue(chatId, context));
    }
  }

  private static void drainSendQueue(String chatId, SendContext context) {
    Session sendingSession = null;
    try {
      while (true) {
        if (context.closed.get()) {
          context.queue.clear();
          return;
        }
        Session session = clients.get(chatId);
        if (session == null || !session.isOpen()) {
          context.queue.clear();
          return;
        }
        OutboundMessage message =
            context.queue.pollFirst(200, java.util.concurrent.TimeUnit.MILLISECONDS);
        if (message == null) {
          if (context.closed.get()) {
            context.queue.clear();
            return;
          }
          continue;
        }
        if (context.closed.get() || sendContexts.get(chatId) != context) {
          return;
        }
        session = clients.get(chatId);
        if (session == null || !session.isOpen()) {
          return;
        }
        if (message.type == OutboundMessageType.CONTROL) {
          session = message.targetSession;
          if (context.closed.get() || clients.get(chatId) != session || !session.isOpen()) {
            continue;
          }
        } else if (message.generation != context.generation.get()) {
          continue;
        }
        sendingSession = session;
        switch (message.type) {
          case TEXT, CONTROL -> session.getBasicRemote().sendText(message.text);
          case BINARY -> session.getBasicRemote().sendBinary(ByteBuffer.wrap(message.binary));
          case CLOSE -> session.close();
          default -> {
          }
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (IOException | IllegalStateException e) {
      context.queue.clear();
      if (context.closed.get() || sendContexts.get(chatId) != context
          || clients.get(chatId) != sendingSession) {
        log.debug("已断开的WebSocket发送结束，chatId={}", chatId);
      } else if (sendingSession != null && sendingSession.isOpen()) {
        log.warn("WebSocket发送失败，chatId={}, error={}", chatId, e.getMessage());
        try {
          sendingSession.close();
        } catch (IOException closeError) {
          log.debug("关闭异常会话失败，chatId={}, error={}", chatId, closeError.getMessage());
        }
      }
    } finally {
      context.workerStarted.set(false);
      if (!context.closed.get() && !context.queue.isEmpty()) {
        startSendWorker(chatId, context);
      }
    }
  }


  /**
   * socket start
   */
  @OnOpen
  public void onOpen(@PathParam("chatId") String chatId, Session session) {
    // 系统正在关闭时，拒绝新连接
    if (isSystemShuttingDown.get()) {
      try {
        session.getBasicRemote().sendText(
            "{\"type\":\"system\",\"state\":\"shutdown\",\"message\":\"系统正在维护，暂时无法建立连接。\"}");
        session.close();
      } catch (IOException ignored) {
      }
      return;
    }
    if (chatId == null) {
      try {
        session.getBasicRemote().sendText("chatId为null");
        session.close();
        return;
      } catch (IOException e) {
        log.info("发送失败");
        return;
      }
    }
    if (chatId.equals("register")) {
      this.chatId = "register" + UUID.randomUUID();
      log.info("注册成功{}", this.chatId);
      try {
        clients.put(this.chatId, session);
        initSendContext(this.chatId);
        isAbort.put(this.chatId, false);
        haveVoice.put(this.chatId, false);
        refreshInteractionTime(this.chatId);
        // 为该会话创建独立的VAD监听器实例
        SlieroVadListener listener = new SlieroVadListener();
        listener.init();
        if (!listener.isReady()) {
          listener.destroy();
          session.getBasicRemote().sendText("VAD初始化失败");
          session.close();
          cleanupCurrentSession(session);
          return;
        }
        vadListenerMap.put(this.chatId, listener);
        opusDecoderMap.put(this.chatId,
            new OpusDecoder(AudioFrameDuration.resolveInboundSampleRate(this.chatId), 1));
        vadOpusDecoderMap.put(this.chatId, new OpusDecoder(AudioFrameDuration.VAD_SAMPLE_RATE, 1));
        return;
      } catch (Exception e) {
        cleanupCurrentSession(session);
        log.info("发送失败");
        return;
      }
    }
    String deviceId = getDeviceId(session);
    String token = getHeader(session);
    if (deviceId == null) {
      try {
        session.getBasicRemote().sendText("deviceId为null");
        session.close();
        return;
      } catch (IOException e) {
        log.info("发送失败");
        return;
      }
    }
    this.chatId = "chatProduct" + chatId + deviceId;
    this.productId = Integer.parseInt(chatId);
    boolean deviceCredential =
        token != null && (token.startsWith("ic_dt_") || token.startsWith("Bearer ic_dt_"));
    boolean authorized = false;
    try {
      authorized = deviceCredential
          ? otaXiaozhiService != null
              && otaXiaozhiService.authorizeDevice(token, deviceId, productId)
          : token != null && safetyService != null
              && safetyService.controlAuthorizeProduct(token, productId);
    } catch (RuntimeException e) {
      log.warn("设备连接认证失败，类型 {}", e.getClass().getSimpleName());
    }
    if (!authorized) {
      try {
        session.getBasicRemote().sendText("没有权限");
      } catch (IOException ignored) {
      }
      try {
        session.close();
      } catch (IOException ignored) {
      }
      return;
    }
    if (productService != null && productService.findAllById(productId).isEmpty()) {
      try {
        session.getBasicRemote().sendText("产品不存在");
        session.close();
        return;
      } catch (IOException e) {
        log.info("发送失败");
        return;
      }
    }
    Session oldSession = null;
    Lock sessionLock = sessionLocks.get(this.chatId);
    sessionLock.lock();
    try {
      if (!session.isOpen()) {
        return;
      }
      oldSession = clients.get(this.chatId);
      if (oldSession != null && oldSession != session) {
        cleanupSessionResources(this.chatId);
      }
      clients.put(this.chatId, session);
      initSendContext(this.chatId);
      isAbort.put(this.chatId, false);
      haveVoice.put(this.chatId, false);
      refreshInteractionTime(this.chatId);
      // 为该会话创建独立的VAD监听器实例
      SlieroVadListener listener = new SlieroVadListener();
      listener.init();
      if (!listener.isReady()) {
        listener.destroy();
        throw new IllegalStateException("VAD初始化失败");
      }
      vadListenerMap.put(this.chatId, listener);
      opusDecoderMap.put(this.chatId,
          new OpusDecoder(AudioFrameDuration.resolveInboundSampleRate(this.chatId), 1));
      vadOpusDecoderMap.put(this.chatId, new OpusDecoder(AudioFrameDuration.VAD_SAMPLE_RATE, 1));
      if (otaXiaozhiService != null && !otaXiaozhiService.findAllByDeviceId(deviceId).isEmpty()) {
        otaXiaozhiService.updateStatus(deviceId, "connected");
      }
    } catch (Exception e) {
      log.error("初始化VAD会话失败, chatId={}", this.chatId, e);
      try {
        session.getBasicRemote().sendText("VAD初始化失败");
        session.close();
      } catch (IOException ex) {
        log.error("关闭初始化失败会话失败, chatId={}", this.chatId, ex);
      }
      cleanupCurrentSession(session);
      return;
    } finally {
      sessionLock.unlock();
      if (oldSession != null && oldSession != session) {
        if (xiaoZhiUtil != null) {
          xiaoZhiUtil.destroyMcp(this.chatId, oldSession);
        }
        closeSession(oldSession, "Replaced by new xiaozhi connection");
        log.info("xiaozhi reconnect replaced old session, chatId={}", this.chatId);
      }
    }
  }

  /**
   * socket stop
   */
  @OnClose
  public void onClose(Session session) {
    if (cleanupCurrentSession(session)) {
      log.info("WebSocket关闭，chatId={}", chatId);
    }
  }

  /**
   * socket message
   */
  @OnMessage
  public void onMessage(String message, Session source) {
    if (chatId == null) {
      return;
    }
    log.debug("message{}", message);
    try {
      refreshInteractionTime(chatId);
      // OpusDecoder decoder = new OpusDecoder(16000, 1);
      var json = JSON.parseObject(message);
      String type = json.getString("type");
      if (type.equals("hello")) {
        Session session = clients.get(chatId);
        if (xiaoZhiUtil != null && session != null) {
          String token = getHeader(session);
          xiaoZhiUtil.dealHello(chatId, json, token, source);
        }
      } else if (type.equals("mcp")) {
        if (xiaoZhiUtil != null) {
          xiaoZhiUtil.dealMcp(chatId, json, source);
        }
      } else if (type.equals("abort")) {
        abortCurrentOutput(chatId);
      } else if (type.equals("listen")) {
        String state = json.getString("state");
        switch (state) {
          case "detect" -> {
            String text = json.getString("text");
            if (xiaoZhiUtil != null) {
              xiaoZhiUtil.dealDetect(chatId, productId, text);
            }
            isAbort.put(chatId, false);
          }
          case "start" -> {
            if (this.chatId.startsWith("register")) {
              if (xiaoZhiUtil != null) {
                xiaoZhiUtil.dealRegister(chatId, productId);
              }
              isAbort.put(chatId, false);
              Session session = clients.get(chatId);
              if (session != null && session.isOpen()) {
                session.close();
              }
            }
            String mode = json.getString("mode");
            if (mode.equals("auto")) {
              isManual = false;
              isRealTime = false;
            } else if (mode.equals("manual")) {
              isManual = true;
              isRealTime = false;
            } else if (mode.equals("realtime")) {
              isManual = false;
              isRealTime = true;
            }
            log.info("listen start");
            isAbort.put(chatId, false);
            voiceContent.remove(chatId);
            clearAudioFrames();
            clearAsrPreRoll();
            if (xiaoZhiUtil != null) {
              xiaoZhiUtil.cancelStreamingAsr(chatId);
            }
            if (isManual) {
              activeInputRound = beginInputRound(chatId);
              if (xiaoZhiUtil != null) {
                xiaoZhiUtil.beginStreamingAsr(chatId, productId, activeInputRound);
              }
            } else {
              activeInputRound = 0L;
            }
            refreshInteractionTime(chatId);
          }
          case "stop" -> {
            if (xiaoZhiUtil != null) {
              finishInputAudio();
            }
          }
        }
      }
    } catch (Exception e) {
      log.error("json error{}", e.getMessage());
    }

  }

  @OnMessage
  public void onBinaryMessage(byte[] message) {
    audioList.add(message);
    boolean hasStreamingAsr = xiaoZhiUtil != null
        && xiaoZhiUtil.hasStreamingAsr(chatId, activeInputRound);
    if (isManual && !hasStreamingAsr) {
      return;
    }
    try {
      long currentTime = System.currentTimeMillis();
      byte[] bytes = message.clone();
      OpusDecoder vadDecoder = vadOpusDecoderMap.get(chatId);
      if (vadDecoder == null) {
        vadDecoder = new OpusDecoder(AudioFrameDuration.VAD_SAMPLE_RATE, 1);
        vadOpusDecoderMap.put(chatId, vadDecoder);
      }
      int vadFrameSize = AudioFrameDuration.resolveVadFrameSizeSamples(chatId);
      byte[] vadDataPacket = new byte[vadFrameSize * 2];
      int vadPcmFrame = vadDecoder.decode(bytes, 0, bytes.length,
          vadDataPacket, 0, vadFrameSize, false);
      byte[] streamingPcm = Arrays.copyOf(vadDataPacket, vadPcmFrame * 2);

      if (isManual) {
        xiaoZhiUtil.sendStreamingPcm(chatId, activeInputRound, streamingPcm);
        return;
      }
      if (hasStreamingAsr) {
        xiaoZhiUtil.sendStreamingPcm(chatId, activeInputRound, streamingPcm);
      } else {
        bufferAsrPreRoll(streamingPcm);
      }

      ByteArrayOutputStream buffer =
          pcmVadBuffer.computeIfAbsent(chatId, key -> new ByteArrayOutputStream());
      buffer.write(streamingPcm);
      byte[] bufferArray = buffer.toByteArray();
      int bufferLength = bufferArray.length;
      int processed = 0;
      boolean interactionDetected = Boolean.TRUE.equals(haveVoice.get(chatId));

      while (processed + 512 * 2 <= bufferLength) {
        byte[] chunk = Arrays.copyOfRange(bufferArray, processed, processed + 512 * 2);
        SlieroVadListener listener = vadListenerMap.get(chatId);
        if (listener == null) {
          log.warn("未找到chatId对应的VAD监听器: {}", chatId);
          pcmVadBuffer.remove(chatId);
          return;
        }
        var map = listener.listen(chunk);
        if (map != null && map.containsKey("start")) {
          log.debug("检测到语音开始: {}", map);
          haveVoice.put(chatId, true);
          activeInputRound = beginInputRound(chatId);
          interactionDetected = true;
          if (xiaoZhiUtil != null
              && xiaoZhiUtil.beginStreamingAsr(chatId, productId, activeInputRound)) {
            flushAsrPreRoll(activeInputRound);
          } else {
            clearAsrPreRoll();
          }
          if (isRealTime) {
            abortCurrentOutput(chatId);
          }
          cancelActivePlayback(chatId);
          int keepFrames = Math.min(10, audioList.size());
          trimAudioFrames(keepFrames);
        }
        if (map != null && map.containsKey("end")) {
          log.info("检测到语音结束: {}", map);
          interactionDetected = true;
          if (isRealTime) {
            isAbort.put(chatId, false);
          }
          refreshInteractionTime(chatId);
          if (xiaoZhiUtil != null) {
            finishInputAudio();
          }
          clearAsrPreRoll();
          pcmVadBuffer.remove(chatId);
          return;
        }
        processed += 512 * 2;
      }

      if (interactionDetected) {
        refreshInteractionTime(chatId);
      } else if (hasExceededIdleTimeout(chatId, currentTime, isRealTime)) {
        closeSessionForIdleTimeout(currentTime);
        return;
      }

      buffer.reset();
      if (processed < bufferLength) {
        buffer.write(bufferArray, processed, bufferLength - processed);
      }
      if (audioList.size() > 15000) {
        log.warn("audioList过大，chatId: {}, 当前大小: {}, 清理旧数据", chatId, audioList.size());
        trimAudioFrames(Math.min(100, audioList.size()));
      }
      if (buffer.size() > 1024 * 1024) {
        log.warn("pcmVadBuffer过大，chatId: {}, 当前大小: {}bytes, 重置缓冲区", chatId, buffer.size());
        buffer.reset();
      }
    } catch (Exception e) {
      log.error("音频转换失败, chatId: {}, 错误: {}", chatId, e.getMessage(), e);
      pcmVadBuffer.remove(chatId);
      clearAsrPreRoll();
      if (xiaoZhiUtil != null) {
        xiaoZhiUtil.cancelStreamingAsr(chatId);
      }
    }
  }

  @OnError
  public void onError(Session session, Throwable error) {
    if (cleanupCurrentSession(session)) {
      if (error instanceof IOException) {
        log.warn("WebSocket连接异常关闭，chatId={}, error={}", chatId, error.toString());
      } else {
        log.error("WebSocket连接异常，chatId={}", chatId, error);
      }
    }
  }

  private boolean cleanupCurrentSession(Session closedSession) {
    if (chatId == null) {
      return false;
    }
    Session sessionToRemove = closedSession != null ? closedSession : clients.get(chatId);
    if (sessionToRemove == null) {
      return false;
    }
    Lock sessionLock = sessionLocks.get(chatId);
    sessionLock.lock();
    try {
      boolean removed = clients.remove(chatId, sessionToRemove);
      if (removed) {
        cleanupSessionResources(chatId);
      }
      if (xiaoZhiUtil != null) {
        try {
          xiaoZhiUtil.destroyMcp(chatId, sessionToRemove);
        } catch (RuntimeException e) {
          log.warn("清理MCP会话失败，chatId={}", chatId, e);
        }
      }
      if (removed) {
        String deviceId = (String) sessionToRemove.getUserProperties().get("Device-Id");
        try {
          if (otaXiaozhiService != null && StrUtil.isNotBlank(deviceId)
              && !otaXiaozhiService.findAllByDeviceId(deviceId).isEmpty()) {
            otaXiaozhiService.updateStatus(deviceId, "disconnected");
          }
        } catch (RuntimeException e) {
          log.warn("更新设备断开状态失败，chatId={}", chatId, e);
        }
      }
      return removed;
    } finally {
      sessionLock.unlock();
    }
  }

  private static void cleanupSessionResources(String chatId) {
    if (chatId == null) {
      return;
    }
    closeSendContext(chatId);
    cancelActivePlayback(chatId);
    SlieroVadListener listener = vadListenerMap.remove(chatId);
    isAbort.remove(chatId);
    haveVoice.remove(chatId);
    pcmVadBuffer.remove(chatId);
    opusDecoderMap.remove(chatId);
    vadOpusDecoderMap.remove(chatId);
    inboundFrameDurationMap.remove(chatId);
    inboundSampleRateMap.remove(chatId);
    outboundFrameDurationMap.remove(chatId);
    outboundSampleRateMap.remove(chatId);
    voiceContent.remove(chatId);
    lastInteractionTimeMap.remove(chatId);
    if (listener != null) {
      try {
        listener.destroy();
      } catch (RuntimeException e) {
        log.warn("释放VAD资源失败，chatId={}", chatId, e);
      }
    }
    if (xiaoZhiUtil != null) {
      try {
        xiaoZhiUtil.cancelStreamingAsr(chatId);
      } catch (RuntimeException e) {
        log.warn("取消ASR会话失败，chatId={}", chatId, e);
      }
    }
  }

  @org.springframework.transaction.event.TransactionalEventListener
  public void onDeviceUnbound(OtaXiaozhiServiceImpl.DeviceUnbound event) {
    String targetKey = "chatProduct" + event.productId() + event.deviceId();
    Session session = clients.get(targetKey);
    if (session != null && event.deviceId().equalsIgnoreCase(getDeviceId(session))) {
      closeSession(session, "Device unbound");
      return;
    }
    for (var entry : clients.entrySet()) {
      if (entry.getKey().equalsIgnoreCase(targetKey)
          && event.deviceId().equalsIgnoreCase(getDeviceId(entry.getValue()))) {
        closeSession(entry.getValue(), "Device unbound");
      }
    }
  }

  private void closeSession(Session session, String reason) {
    if (session == null || !session.isOpen()) {
      return;
    }
    try {
      session.close(new CloseReason(CloseReason.CloseCodes.NORMAL_CLOSURE, reason));
    } catch (IOException e) {
      log.error("关闭旧 xiaozhi 会话失败: {}", e.getMessage());
    }
  }

  @PreDestroy
  public void gracefulShutdown() {
    log.info("系统正在优雅关闭，准备关闭所有 xiaozhi WebSocket 连接…");


    // 标记系统正在关闭，后续 onOpen 会拒绝连接
    isSystemShuttingDown.set(true);

    // 先 snapshot 避免并发修改
    List<Map.Entry<String, Session>> snapshot = new ArrayList<>(clients.entrySet());


    for (Map.Entry<String, Session> e : snapshot) {
      String id = e.getKey();
      Session sess = e.getValue();
      if (xiaoZhiUtil != null) {
        xiaoZhiUtil.destroyMcp(id, sess);
      }
      if (sess != null && sess.isOpen()) {
        try {
          sess.getBasicRemote().sendText(
              "{\"type\":\"system\",\"state\":\"shutdown\",\"message\":\"系统正在维护，将自动断开，请稍后重新连接。\"}");
          sess.close();
        } catch (Exception ex) {
          log.error("关闭 WebSocket 失败 chatId={}, error={}", id, ex.getMessage());
        }
      }
    }


    clients.clear();
    sendContexts.clear();
    new ArrayList<>(voiceContent.keySet()).forEach(voiceContent::remove);
    pcmVadBuffer.clear();
    opusDecoderMap.clear();
    vadOpusDecoderMap.clear();
    inboundFrameDurationMap.clear();
    inboundSampleRateMap.clear();
    outboundFrameDurationMap.clear();
    outboundSampleRateMap.clear();
    isAbort.clear();
    haveVoice.clear();
    lastInteractionTimeMap.clear();
    // 清理所有VAD监听器实例
    for (Map.Entry<String, SlieroVadListener> entry : vadListenerMap.entrySet()) {
      try {
        entry.getValue().destroy();
      } catch (Exception ex) {
        log.error("销毁VAD监听器失败 chatId={}, error={}", entry.getKey(), ex.getMessage());
      }
    }
    vadListenerMap.clear();
    activePlayback.clear();
    SlieroVadListener.destroySharedResources();
    if (otaXiaozhiService != null) {
      otaXiaozhiService.cleanStatus();
    }

    log.info("所有 xiaozhi WebSocket 会话已优雅关闭完成。");
  }

  private static String getHeader(Session session) {
    final String header = (String) session.getUserProperties().get("Authorization");
    if (StrUtil.isBlank(header)) {
      log.error("获取header失败，不安全的链接，即将关闭");
      try {
        session.close();
      } catch (IOException e) {
        e.printStackTrace();
      }
    }
    return header;
  }

  public static String getDeviceId(Session session) {
    String deviceId = (String) session.getUserProperties().get("Device-Id");
    if (StrUtil.isBlank(deviceId)) {
      log.error("获取deviceId失败，不安全的链接，即将关闭");
      return null;
    }
    return deviceId;
  }

  /**
   * 获取客户端IP地址
   */
  public static String getClientIp(Session session) {
    String ip = (String) session.getUserProperties().get("Client-Ip");
    return ip != null ? ip : "unknown";
  }

  static boolean hasExceededIdleTimeout(String chatId, long currentTime, boolean isRealTime) {
    Long lastInteractionTime = lastInteractionTimeMap.computeIfAbsent(chatId, k -> currentTime);
    return hasExceededIdleTimeout(lastInteractionTime, currentTime, isRealTime);
  }

  static boolean hasExceededIdleTimeout(long lastInteractionTime, long currentTime,
      boolean isRealTime) {
    long timeoutThreshold = getIdleTimeoutMillis(isRealTime);
    return (currentTime - lastInteractionTime) > timeoutThreshold;
  }

  static long getIdleTimeoutMillis(boolean isRealTime) {
    long timeoutSeconds = isRealTime ? TIMEOUT_REALTIME : TIMEOUT_NORMAL;
    return timeoutSeconds * 1000L;
  }

  private static void refreshInteractionTime(String chatId) {
    if (chatId != null) {
      lastInteractionTimeMap.put(chatId, System.currentTimeMillis());
    }
  }

  private void trimAudioFrames(int keepFrames) {
    synchronized (audioList) {
      int safeKeepFrames = Math.max(0, Math.min(keepFrames, audioList.size()));
      if (audioList.size() > safeKeepFrames) {
        audioList.subList(0, audioList.size() - safeKeepFrames).clear();
      }
    }
  }

  private void clearAudioFrames() {
    synchronized (audioList) {
      audioList.clear();
    }
  }

  private List<byte[]> drainAudioFrames() {
    synchronized (audioList) {
      List<byte[]> snapshot = new ArrayList<>(audioList);
      audioList.clear();
      return snapshot;
    }
  }

  private void finishInputAudio() {
    List<byte[]> audioSnapshot = drainAudioFrames();
    if (!xiaoZhiUtil.finishStreamingAsr(audioSnapshot, chatId, productId, isManual,
        activeInputRound)) {
      xiaoZhiUtil.dealWithAudio(audioSnapshot, chatId, productId, isManual, activeInputRound);
    }
  }

  private void bufferAsrPreRoll(byte[] pcmData) {
    if (pcmData == null || pcmData.length == 0) {
      return;
    }
    asrPreRoll.addLast(pcmData);
    while (asrPreRoll.size() > 10) {
      asrPreRoll.removeFirst();
    }
  }

  private void flushAsrPreRoll(long inputRound) {
    while (!asrPreRoll.isEmpty()) {
      byte[] pcmData = asrPreRoll.removeFirst();
      if (!xiaoZhiUtil.sendStreamingPcm(chatId, inputRound, pcmData)) {
        asrPreRoll.clear();
        return;
      }
    }
  }

  private void clearAsrPreRoll() {
    asrPreRoll.clear();
  }

  private void closeSessionForIdleTimeout(long currentTime) throws IOException {
    Long lastInteractionTime = lastInteractionTimeMap.get(chatId);
    long idleMillis = lastInteractionTime == null ? 0L : currentTime - lastInteractionTime;
    log.info("会话空闲超时，chatId: {}, 空闲时长: {}ms", chatId, idleMillis);

    audioList.clear();
    pcmVadBuffer.remove(chatId);
    clearAsrPreRoll();
    if (xiaoZhiUtil != null) {
      xiaoZhiUtil.cancelStreamingAsr(chatId);
    }

    Session session = XiaoZhiWebsocket.clients.get(chatId);
    if (session != null && session.isOpen()) {
      long generation = nextGeneration(chatId);
      enqueueText(chatId, """
          {
            "type": "tts",
            "state": "start"
          }""", generation);
      if (ttsServiceFactory != null) {
        ttsServiceFactory.websocketAudioSync("时间过得真快，没什么事我先退下了", session, chatId,
            productId, generation);
      }
      enqueueTtsStop(chatId, generation);
      enqueueClose(chatId, generation);
    }
    isAbort.put(chatId, false);
    cancelActivePlayback(chatId);
  }

  public static PlaybackSession registerPlayback(String chatId, Session session,
      BlockingQueue<byte[]> audioQueue, long generation) {
    if (chatId == null || session == null) {
      return null;
    }
    Lock lock = sessionLocks.get(chatId);
    lock.lock();
    try {
      if (clients.get(chatId) != session || !session.isOpen()
          || !isCurrentGeneration(chatId, generation)) {
        return null;
      }
      cancelActivePlayback(chatId);
      PlaybackSession playback =
          new PlaybackSession(Thread.currentThread(), audioQueue, generation);
      activePlayback.put(chatId, playback);
      return playback;
    } finally {
      lock.unlock();
    }
  }

  /**
   * Signal playback cancellation without interrupting its caller or overlapping the next output.
   */
  public static void cancelActivePlayback(String chatId) {
    cancelPlayback(chatId, activePlayback.remove(chatId));
  }

  public static void cancelActivePlayback(String chatId, long generation) {
    PlaybackSession session = activePlayback.get(chatId);
    if (session != null && session.generation == generation
        && activePlayback.remove(chatId, session)) {
      cancelPlayback(chatId, session);
    }
  }

  private static void cancelPlayback(String chatId, PlaybackSession session) {
    if (session != null) {
      log.debug("Cancelling active playback for chatId: {}", chatId);
      session.isCancelled.set(true);
      if (session.audioQueue != null) {
        session.audioQueue.clear();
        session.audioQueue.offer(new byte[0]);
      }
      // Wait a short time for the thread to exit on its own
      // 40ms is enough because playback checks every ~20ms, not noticeable to users
      // Don't interrupt - it would break the caller thread causing connection close
      if (session.playbackThread != null && session.playbackThread != Thread.currentThread()
          && session.playbackThread.isAlive()) {
        try {
          session.playbackThread.join(40);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        }
      }
    }
  }

  public static void send(String chatId, String msg) {
    enqueueText(chatId, msg);
  }
}
