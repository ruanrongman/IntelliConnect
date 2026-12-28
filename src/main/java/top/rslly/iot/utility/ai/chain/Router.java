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
package top.rslly.iot.utility.ai.chain;


import com.zhipu.oapi.service.v4.model.ChatMessageRole;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.google.common.util.concurrent.Striped;
import jakarta.websocket.Session;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import top.rslly.iot.models.HistoryMessageEntity;
import top.rslly.iot.services.UserConfigServiceImpl;
import top.rslly.iot.services.agent.AgentMemoryServiceImpl;
import top.rslly.iot.services.agent.HistoryMessageEntityService;
import top.rslly.iot.services.agent.LlmTurnUsageService;
import top.rslly.iot.services.knowledgeGraphic.KnowledgeGraphicServiceImpl;
import top.rslly.iot.services.agent.ProductToolsBanServiceImpl;

import top.rslly.iot.services.wechat.WxUserServiceImpl;
import top.rslly.iot.utility.Cast;
import top.rslly.iot.utility.RedisUtil;
import top.rslly.iot.utility.ai.ConversationMemoryPolicy;
import top.rslly.iot.utility.ai.ConversationHistoryCodec;
import top.rslly.iot.utility.ai.GlobalMessageContext;
import top.rslly.iot.utility.ai.MemoryExtractionWindow;
import top.rslly.iot.utility.ai.llm.usage.LlmUsageContext;
import top.rslly.iot.utility.ai.llm.usage.LlmUsageAccumulator;
import top.rslly.iot.utility.ai.ModelMessage;
import top.rslly.iot.utility.ai.ModelMessageRole;
import top.rslly.iot.utility.ai.llm.FunctionResult;
import top.rslly.iot.utility.ai.llm.FunctionToolCallMessage;
import top.rslly.iot.utility.ai.llm.FunctionToolResultMessage;
import top.rslly.iot.utility.ai.mcp.McpAgent;
import top.rslly.iot.utility.ai.toolAgent.Agent;
import top.rslly.iot.utility.ai.tools.*;
import top.rslly.iot.utility.smartVoice.XiaoZhiWebsocket;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

@Component
@Slf4j
public class Router {
  private static final String YOUTH_PROTECTION_CONFIG_KEY = "youth-protection.enabled";
  private static final long MEMORY_TTL_SECONDS = 48 * 3600L;
  private final Striped<ReadWriteLock> conversationLocks = Striped.lazyWeakReadWriteLock(65536);

  @Autowired
  private ClassifierTool classifierTool;
  @Autowired
  private MusicTool musicTool;
  @Autowired
  private ControlTool controlTool;
  @Autowired
  private ChatTool chatTool;
  @Autowired
  private WeatherTool weatherTool;
  @Autowired
  private WxBoundProductTool wxBoundProductTool;
  @Autowired
  private RedisUtil redisUtil;
  @Autowired
  private Agent agent;
  @Autowired
  private WxUserServiceImpl wxUserService;
  @Autowired
  private WxProductActiveTool wxProductActiveTool;
  @Autowired
  private ScheduleTool scheduleTool;
  @Autowired
  private ProductRoleTool productRoleTool;
  @Autowired
  private McpAgent mcpAgent;
  @Autowired
  private MemoryTool memoryTool;
  @Autowired
  private ConversationMemoryPolicy conversationMemoryPolicy;
  @Autowired
  private GoodByeTool goodByeTool;
  @Autowired
  private ProductToolsBanServiceImpl productToolsBanService;
  @Autowired
  private LongMemoryTool longMemoryTool;
  @Autowired
  private KnowledgeGraphicTool knowledgeGraphicTool;
  @Autowired
  private KnowledgeGraphicServiceImpl knowledgeGraphicService;

  @Autowired
  private UserConfigServiceImpl userConfigService;
  @Autowired
  private FunctionCallingRouterTool functionCallingRouterTool;
  @Autowired
  private HistoryMessageEntityService historyMessageEntityService;
  @Autowired
  private AgentMemoryServiceImpl agentMemoryService;
  @Autowired
  private LlmTurnUsageService llmTurnUsageService;
  @Value("${ai.branch-prediction.enabled:true}")
  private boolean branchPredictionEnabled;
  @Value("${ai.router.mode:prompt}")
  private String routerMode;
  @Value("${ai.memory.extraction-interval-turns:3}")
  private int extractionIntervalTurns;
  private static final String MEMORY_EXTRACTION_KEY_PREFIX = "memoryExtract";
  public static final Map<String, Queue<String>> queueMap = new ConcurrentHashMap<>();

  public enum TurnStage {
    THINKING,
    TOOL,
    COMPOSING
  }

  public enum CompactionStatus {
    COMPACTED,
    NO_OLDER_TURNS,
    BUSY,
    FAILED
  }

  public record CompactionResult(CompactionStatus status, int memoryId, String summary,
      long contextTokens, long contextWindowTokens) {
    public CompactionResult(CompactionStatus status) {
      this(status, 0, null, 0, 0);
    }
  }

  public CompactionResult compactConversation(int productId, String chatId) {
    Lock write = conversationLocks.get(chatId).writeLock();
    if (!write.tryLock()) {
      return new CompactionResult(CompactionStatus.BUSY);
    }
    try {
      long revision = currentMemoryRevision(chatId);
      ConversationMemoryPolicy policy = conversationMemoryPolicy.resolveForProduct(productId);
      List<ModelMessage> memory = loadConversationMemory(chatId, policy);
      List<ModelMessage> prefix = policy.olderTurns(memory);
      if (prefix.isEmpty()) {
        return new CompactionResult(CompactionStatus.NO_OLDER_TURNS);
      }

      Map<String, Object> context = new HashMap<>();
      GlobalMessageContext.putChatIds(context, chatId, chatId);
      context.put(GlobalMessageContext.PRODUCT_ID, productId);
      context.put(GlobalMessageContext.MEMORY_REVISION, revision);
      var savedMemory =
          memoryTool.compact(ConversationHistoryCodec.visibleMessages(prefix), context);
      if (savedMemory == null || currentMemoryRevision(chatId) != revision + 1) {
        return new CompactionResult(CompactionStatus.FAILED);
      }
      policy.retainRecentTurns(memory);
      if (!redisUtil.set("memory" + chatId, memory, MEMORY_TTL_SECONDS)) {
        return new CompactionResult(CompactionStatus.FAILED);
      }
      long contextTokens = policy.estimateTokens(memory)
          + policy.estimateTextTokens(savedMemory.getContent());
      return new CompactionResult(CompactionStatus.COMPACTED, savedMemory.getId(),
          savedMemory.getContent(), contextTokens, policy.contextWindowTokens());
    } catch (RuntimeException e) {
      log.warn("manual conversation compaction failed, chatId={}", chatId, e);
      return new CompactionResult(CompactionStatus.FAILED);
    } finally {
      write.unlock();
    }
  }

  // chatId in WeChat module need to use openid
  public String response(String content, String chatId, int productId, String... dataArgs) {
    return response(content, content, chatId, productId, dataArgs);
  }

  public String response(String content, String historyContent, String chatId, int productId,
      String... dataArgs) {
    return response(content, historyContent, chatId, chatId, productId, dataArgs);
  }

  public String response(String content, String historyContent, String streamChatId,
      String conversationChatId, int productId, String... dataArgs) {
    return responseInternal(content, historyContent, streamChatId, conversationChatId, productId,
        null, null, null, dataArgs);
  }

  public String responseWithProgress(String content, String historyContent, String streamChatId,
      String conversationChatId, int productId, Consumer<TurnStage> progress) {
    return responseWithSpeech(content, historyContent, streamChatId, conversationChatId, productId,
        progress, null);
  }

  public String responseWithSpeech(String content, String historyContent, String streamChatId,
      String conversationChatId, int productId, Consumer<TurnStage> progress,
      Consumer<String> speechText) {
    return responseInternal(content, historyContent, streamChatId, conversationChatId, productId,
        null, progress, speechText);
  }

  public String responseDebugStream(String content, String historyContent, String streamChatId,
      String conversationChatId, int productId, Queue<String> reasoningQueue) {
    return responseInternal(content, historyContent, streamChatId, conversationChatId, productId,
        reasoningQueue, null, null);
  }

  private String responseInternal(String content, String historyContent, String streamChatId,
      String conversationChatId, int productId, Queue<String> reasoningQueue,
      Consumer<TurnStage> progress, Consumer<String> speechText, String... dataArgs) {
    // Use the same app-scoped id as the history written by the WeChat path below.
    String usageChatId = dataArgs.length > 0 && !"false".equals(dataArgs[0])
        ? dataArgs[0] + conversationChatId
        : conversationChatId;
    LlmUsageAccumulator turnUsage = new LlmUsageAccumulator();
    Lock read = conversationLocks.get(usageChatId).readLock();
    read.lock();
    // Every channel owns a turn accumulator here; an outer SSE accumulator still receives calls.
    try (LlmUsageContext.Scope ignored =
        LlmUsageContext.open(productId, usageChatId, turnUsage)) {
      return respondWithUsageScope(content, historyContent, streamChatId, conversationChatId,
          productId, reasoningQueue, progress, speechText, dataArgs);
    } finally {
      read.unlock();
      // Persist before returning, including calls spent before a failed/disconnected reply.
      // Background work finishing after this snapshot remains diagnostic logging only.
      if (!turnUsage.isEmpty()) {
        llmTurnUsageService.record(productId, usageChatId, turnUsage.requestId(),
            turnUsage.summary());
      }
    }
  }

  private String respondWithUsageScope(String content, String historyContent,
      String streamChatId, String conversationChatId, int productId,
      Queue<String> reasoningQueue, Consumer<TurnStage> progress, Consumer<String> speechText,
      String... dataArgs) {
    List<ModelMessage> memory;
    String answer;
    String toolResult = "";
    Map<String, Object> globalMessage = new HashMap<>();
    globalMessage.put(GlobalMessageContext.PRODUCT_ID, productId);
    globalMessage.put(GlobalMessageContext.YOUTH_PROTECTION_ENABLED,
        isYouthProtectionEnabled(productId));
    GlobalMessageContext.putChatIds(globalMessage, streamChatId, conversationChatId);
    globalMessage.put(GlobalMessageContext.QUEUE_MAP, queueMap);
    if (reasoningQueue != null) {
      globalMessage.put(GlobalMessageContext.REASONING_QUEUE, reasoningQueue);
    }
    if (speechText != null) {
      globalMessage.put(GlobalMessageContext.SPEECH_TEXT, speechText);
    }
    if (progress != null) {
      globalMessage.put(GlobalMessageContext.ON_TOOL_START,
          (Runnable) () -> progress.accept(TurnStage.TOOL));
    }
    // 从 WebSocket session 获取客户端 IP
    Session session = XiaoZhiWebsocket.clients
        .get(streamChatId);
    if (session != null) {
      String clientIp = XiaoZhiWebsocket.getClientIp(session);
      if (clientIp != null && !clientIp.equals("unknown")) {
        globalMessage.put("clientIp", clientIp);
      }
    }
    Queue<String> queue = createResponseQueue();
    queueMap.put(streamChatId, queue);
    if (dataArgs.length > 0 && !dataArgs[0].equals("false")) {
      globalMessage.put("openId", conversationChatId);
      globalMessage.put("microappid", dataArgs[0]);
      streamChatId = dataArgs[0] + streamChatId;
      conversationChatId = dataArgs[0] + conversationChatId;
      queueMap.put(streamChatId, queue);
      GlobalMessageContext.putChatIds(globalMessage, streamChatId, conversationChatId);
    }
    ConversationMemoryPolicy memoryPolicy = conversationMemoryPolicy.resolveForProduct(productId);
    LlmUsageContext.setContextWindowTokens(memoryPolicy.contextWindowTokens());
    memory = loadConversationMemory(conversationChatId, memoryPolicy);
    boolean initializeMemorySummary =
        agentMemoryService.findAllByChatId(conversationChatId).isEmpty();
    globalMessage.put(GlobalMessageContext.MEMORY_REVISION,
        currentMemoryRevision(conversationChatId));
    globalMessage.put(GlobalMessageContext.MEMORY, memory);
    AtomicBoolean promptBudgetChecked = new AtomicBoolean();
    AtomicLong predictionInputTokens = new AtomicLong(-1L);
    String budgetChatId = conversationChatId;
    globalMessage.put(GlobalMessageContext.PROMPT_BUDGET,
        (LongConsumer) inputTokens -> {
          boolean compacted = compactConversationMemory(budgetChatId, globalMessage, memory,
              memoryPolicy, initializeMemorySummary, inputTokens);
          if (!compacted && initializeMemorySummary) {
            initializeConversationSummary(budgetChatId, globalMessage, memory, memoryPolicy);
          }
          promptBudgetChecked.set(true);
        });
    if (historyMessageEntityService.youthProtectForTimeOut(productId, conversationChatId)) {
      return "小朋友，是时候休息一下啰。";
    }
    HistoryTurn historyTurn = new HistoryTurn(conversationChatId, historyContent);
    if (isFunctionRouterMode()) {
      // Summarize prior turns before routing: a routed tool result is already the final answer.
      maintainConversationMemory(content, conversationChatId, productId, globalMessage, memory);
      RouteExecutionResult routeExecutionResult =
          resolveFunctionRoute(content, globalMessage, productId, streamChatId, historyTurn,
              progress, dataArgs);
      answer = routeExecutionResult.answer();
      toolResult = routeExecutionResult.toolResult();
    } else {
      final AtomicReference<String> predictionResult = new AtomicReference<>(null);
      final CountDownLatch predictionLatch = new CountDownLatch(1);
      final Queue<String> predictionQueue = new ConcurrentLinkedQueue<>();
      final AtomicBoolean predictionCancelled = new AtomicBoolean(false);
      Thread predictionThread = null;

      if (branchPredictionEnabled) {
        final String predictionContent = content;
        final Map<String, Object> predictionGlobalMessage = new HashMap<>(globalMessage);
        predictionGlobalMessage.remove(GlobalMessageContext.ON_TOOL_START);
        predictionGlobalMessage.remove(GlobalMessageContext.SPEECH_TEXT);
        // Compact a private snapshot before speculative work. Apply its budget to the live
        // history on the router thread, so the classifier never reads a concurrently edited list.
        List<ModelMessage> predictionMemory = new ArrayList<>(memory);
        predictionGlobalMessage.put(GlobalMessageContext.MEMORY, predictionMemory);
        predictionGlobalMessage.put(GlobalMessageContext.PROMPT_BUDGET,
            (LongConsumer) inputTokens -> {
              if (memoryPolicy.shouldSummarize(predictionMemory, inputTokens)) {
                memoryPolicy.retainRecentTurns(predictionMemory);
              }
              predictionInputTokens.set(inputTokens);
            });
        final Map<String, Queue<String>> predictionQueueMap = new ConcurrentHashMap<>();
        final String predictionChatId = streamChatId + "_prediction";
        predictionQueueMap.put(predictionChatId, predictionQueue);
        predictionGlobalMessage.put(GlobalMessageContext.QUEUE_MAP, predictionQueueMap);
        predictionGlobalMessage.put(GlobalMessageContext.CHAT_ID, predictionChatId);

        predictionThread = Thread.ofVirtual().start(LlmUsageContext.wrap(() -> {
          try {
            if (predictionCancelled.get()) {
              return;
            }
            String result = chatTool.run(predictionContent, predictionGlobalMessage);
            if (!predictionCancelled.get()) {
              predictionResult.set(result);
            }
            log.debug("[BranchPrediction] completed, chatId={}", predictionChatId);
          } catch (Exception e) {
            log.warn("[BranchPrediction] failed, chatId={}", predictionChatId, e);
          } finally {
            predictionLatch.countDown();
          }
        }));
      }
      reportStage(progress, TurnStage.THINKING);
      var resultMap = classifierTool.run(content, globalMessage);
      String args;
      Object argsObject = resultMap.get("args");
      if (argsObject != null) {
        args = argsObject.toString();
      } else {
        args = "";
      }
      args = mergeRouterArgs(content, args);
      List<String> banTools = productToolsBanService.getProductToolsBanList(productId);
      if (resultMap.containsKey("value") && !args.equals("")) {
        List<String> value = Cast.castList(resultMap.get("value"), String.class);
        if (!value.isEmpty()) {
          if (banTools.contains(value.get(0))) {
            value.set(0, "5");
          }
          reportRouteStage(progress, value.get(0), dataArgs);
          switch (value.get(0)) {
            case "1" -> {
              predictionCancelled.set(true);
              predictionQueue.clear();
              toolResult = weatherTool.run(args, globalMessage);
              answer = ToolPrefix.WEATHER.getPrefix() + toolResult;
            }
            case "2" -> {
              predictionCancelled.set(true);
              predictionQueue.clear();
              toolResult = controlTool.run(args, globalMessage);
              answer = ToolPrefix.CONTROL.getPrefix() + toolResult;
            }
            case "3" -> {
              predictionCancelled.set(true);
              predictionQueue.clear();
              var musicMap = musicTool.run(args, globalMessage);
              toolResult = musicMap.get("answer");
              answer = ToolPrefix.MUSIC.getPrefix() + toolResult + musicMap.get("url");
            }
            case "4" -> {
              predictionCancelled.set(true);
              predictionQueue.clear();
              toolResult = agent.run(args, globalMessage);
              answer = ToolPrefix.AGENT.getPrefix() + toolResult;
            }
            case "5" -> {
              answer = resolvePredictedChatAnswer(content, globalMessage, predictionThread,
                  predictionResult, predictionCancelled, predictionLatch, queue, predictionQueue,
                  streamChatId);
            }
            case "6" -> {
              predictionCancelled.set(true);
              predictionQueue.clear();
              toolResult = wxBoundProductTool.run(args, globalMessage);
              answer = ToolPrefix.WX_BOUND_PRODUCT.getPrefix() + toolResult;
            }
            case "7" -> {
              predictionCancelled.set(true);
              predictionQueue.clear();
              toolResult = wxProductActiveTool.run(args, globalMessage);
              answer = ToolPrefix.WX_PRODUCT_ACTIVE.getPrefix() + toolResult;
            }
            case "8" -> {
              predictionCancelled.set(true);
              predictionQueue.clear();
              if (dataArgs.length > 0 && dataArgs[0].equals("false"))
                toolResult = "定时任务禁止递归调用!!!";
              else {
                toolResult = scheduleTool.run(args, globalMessage);
              }
              answer = ToolPrefix.SCHEDULE.getPrefix() + toolResult;
            }
            case "9" -> {
              predictionCancelled.set(true);
              predictionQueue.clear();
              toolResult = productRoleTool.run(args, globalMessage);
              answer = ToolPrefix.PRODUCT_ROLE.getPrefix() + toolResult;
            }
            case "10" -> {
              predictionCancelled.set(true);
              predictionQueue.clear();
              toolResult = mcpAgent.run(args, globalMessage);
              answer = ToolPrefix.MCP_AGENT.getPrefix() + toolResult;
            }
            case "11" -> {
              predictionCancelled.set(true);
              predictionQueue.clear();
              toolResult = goodByeTool.run(args, globalMessage);
              answer = ToolPrefix.GOODBYE.getPrefix() + toolResult;
            }
            default -> {
              answer = resolvePredictedChatAnswer(content, globalMessage, predictionThread,
                  predictionResult, predictionCancelled, predictionLatch, queue, predictionQueue,
                  streamChatId);
            }
          }
        } else {
          reportStage(progress, TurnStage.COMPOSING);
          answer = resolvePredictedChatAnswer(content, globalMessage, predictionThread,
              predictionResult, predictionCancelled, predictionLatch, queue, predictionQueue,
              streamChatId);
        }
      } else {
        reportStage(progress, TurnStage.COMPOSING);
        answer = resolvePredictedChatAnswer(content, globalMessage, predictionThread,
            predictionResult, predictionCancelled, predictionLatch, queue, predictionQueue,
            streamChatId);
      }
    }
    if (!promptBudgetChecked.get() && predictionInputTokens.get() >= 0) {
      ((LongConsumer) globalMessage.get(GlobalMessageContext.PROMPT_BUDGET))
          .accept(predictionInputTokens.get());
    }
    ModelMessage userContent = new ModelMessage(ChatMessageRole.USER.value(), historyContent,
        historyTurn.requestId);
    ModelMessage chatMessage = new ModelMessage(ChatMessageRole.ASSISTANT.value(), answer,
        historyTurn.requestId);
    memory.add(userContent);
    memory.addAll(historyTurn.protocolMessages);
    memory.add(chatMessage);
    historyTurn.finish(answer);
    if (memory.size() > 6 && answer != null
        && answer.startsWith(ToolPrefix.GOODBYE.getPrefix())) {
      // The conversation ends here, so extract the turns still waiting for a full batch.
      extractConversationFacts(content, conversationChatId, productId, globalMessage,
          ConversationHistoryCodec.visibleMessages(memory), true);
    }
    if (!isFunctionRouterMode()) {
      maintainConversationMemory(content, conversationChatId, productId, globalMessage, memory);
    }
    if (!promptBudgetChecked.get()) {
      // Legacy classifiers / speculative chat may not expose a full request budget.
      boolean compacted =
          compactConversationMemory(conversationChatId, globalMessage, memory, memoryPolicy,
              initializeMemorySummary, memoryPolicy.estimateTokens(memory));
      if (!compacted && initializeMemorySummary) {
        initializeConversationSummary(conversationChatId, globalMessage, memory, memoryPolicy);
      }
    }
    try {
      redisUtil.set("memory" + conversationChatId, memory, MEMORY_TTL_SECONDS);
    } catch (Exception e) {
      log.warn("save conversation memory failed, chatId={}", conversationChatId, e);
    }
    return answer;
  }

  private void maintainConversationMemory(String content, String conversationChatId, int productId,
      Map<String, Object> globalMessage, List<ModelMessage> memory) {
    if (memory.isEmpty()) {
      return;
    }
    // Auxiliary models only need the original user text and the visible final answers.
    List<ModelMessage> visibleMemory = ConversationHistoryCodec.visibleMessages(memory);
    if (memory.size() > 6) {
      extractConversationFacts(content, conversationChatId, productId, globalMessage,
          visibleMemory, false);
    }
    if ("true".equals(
        userConfigService.getConfigValue(productId, "knowledge_graph.forget.toggle"))) {
      knowledgeGraphicService.clearNode(productId);
    }
  }

  private boolean compactConversationMemory(String chatId, Map<String, Object> globalMessage,
      List<ModelMessage> memory, ConversationMemoryPolicy policy, boolean initializeSummary,
      long inputTokens) {
    List<ModelMessage> prefix = policy.compactionPrefix(memory, inputTokens);
    if (prefix.isEmpty()) {
      return false;
    }
    if (initializeSummary) {
      markMemorySummaryInProgress(chatId);
    }
    Map<String, Object> summaryMessage = new HashMap<>(globalMessage);
    summaryMessage.remove(GlobalMessageContext.REASONING_QUEUE);
    summaryMessage.remove(GlobalMessageContext.SPEECH_TEXT);
    summaryMessage.remove(GlobalMessageContext.PROMPT_BUDGET);
    List<ModelMessage> snapshot = ConversationHistoryCodec.visibleMessages(prefix);
    summaryMessage.put(GlobalMessageContext.MEMORY, snapshot);
    memoryTool.run(snapshot, summaryMessage);
    policy.retainRecentTurns(memory);
    return true;
  }

  private void initializeConversationSummary(String chatId, Map<String, Object> globalMessage,
      List<ModelMessage> memory, ConversationMemoryPolicy policy) {
    if (memory.isEmpty() || !markMemorySummaryInProgress(chatId)) {
      return;
    }
    List<ModelMessage> snapshot =
        policy.copyMessages(ConversationHistoryCodec.visibleMessages(memory));
    Map<String, Object> summaryMessage = new HashMap<>(globalMessage);
    summaryMessage.remove(GlobalMessageContext.REASONING_QUEUE);
    summaryMessage.remove(GlobalMessageContext.SPEECH_TEXT);
    summaryMessage.remove(GlobalMessageContext.PROMPT_BUDGET);
    summaryMessage.put(GlobalMessageContext.MEMORY, snapshot);
    memoryTool.run(snapshot, summaryMessage);
  }

  /**
   * Runs the long-term memory and chat knowledge graph extractors over turns they have not read
   * yet, once {@code extractionIntervalTurns} such turns exist (or on {@code flush}).
   */
  private void extractConversationFacts(String content, String conversationChatId, int productId,
      Map<String, Object> globalMessage, List<ModelMessage> visibleMemory, boolean flush) {
    String watermarkKey = MEMORY_EXTRACTION_KEY_PREFIX + conversationChatId;
    MemoryExtractionWindow.Batch batch;
    try {
      Object watermark = redisUtil.get(watermarkKey);
      batch = MemoryExtractionWindow.next(visibleMemory,
          watermark == null ? null : watermark.toString(), extractionIntervalTurns, flush);
      if (batch == null) {
        return;
      }
      redisUtil.set(watermarkKey, batch.watermark(), 48 * 3600);
    } catch (Exception e) {
      log.warn("memory extraction window failed, chatId={}", conversationChatId, e);
      return;
    }
    Map<String, Object> sideEffectMessage = new HashMap<>(globalMessage);
    sideEffectMessage.remove(GlobalMessageContext.REASONING_QUEUE);
    sideEffectMessage.remove(GlobalMessageContext.SPEECH_TEXT);
    sideEffectMessage.remove(GlobalMessageContext.ON_TOOL_START);
    sideEffectMessage.remove(GlobalMessageContext.PROMPT_BUDGET);
    sideEffectMessage.put(GlobalMessageContext.MEMORY, batch.messages());
    longMemoryTool.run(content, sideEffectMessage);
    if ("true".equals(userConfigService.getConfigValue(productId, "knowledge_graph.toggle"))) {
      // The current question is extracted with its answer in a later batch.
      knowledgeGraphicTool.run("", new HashMap<>(sideEffectMessage));
    }
  }

  private boolean isYouthProtectionEnabled(int productId) {
    try {
      return "true".equalsIgnoreCase(
          userConfigService.getConfigValue(productId, YOUTH_PROTECTION_CONFIG_KEY));
    } catch (Exception e) {
      log.warn("读取青少年模式配置失败，提示词按关闭处理，productId={}", productId, e);
      return false;
    }
  }

  static Queue<String> createResponseQueue() {
    return new LinkedBlockingQueue<>();
  }

  private boolean isFunctionRouterMode() {
    return "function".equalsIgnoreCase(routerMode);
  }

  private RouteExecutionResult resolveFunctionRoute(String content,
      Map<String, Object> globalMessage,
      int productId, String chatId, HistoryTurn historyTurn,
      Consumer<TurnStage> progress, String... dataArgs) {
    reportStage(progress, TurnStage.THINKING);
    FunctionResult result = functionCallingRouterTool.run(content, globalMessage);
    if (result.isToolCall()) {
      Optional<FunctionRouterRoute> route =
          FunctionRouterRoute.fromFunctionName(result.getFunctionName());
      if (route.isPresent()) {
        FunctionRouterRoute matchedRoute = route.get();
        reportRouteStage(progress, matchedRoute.getTaskId(), dataArgs);
        if (matchedRoute == FunctionRouterRoute.SCHEDULE
            && dataArgs.length > 0 && "false".equals(dataArgs[0])) {
          return executeToolRoute(matchedRoute.getTaskId(), content, result.getArguments(),
              globalMessage, dataArgs);
        }
        historyTurn.startToolCall(result);
        RouteExecutionResult execution;
        try {
          execution = executeToolRoute(matchedRoute.getTaskId(), content, result.getArguments(),
              globalMessage, dataArgs);
        } catch (Exception e) {
          // Never fall back or retry once a possibly side-effecting route has been entered.
          log.error("Function route execution failed, requestId={}, function={}",
              historyTurn.requestId, result.getFunctionName(), e);
          String error = ConversationHistoryCodec.encode(Map.of("error", Map.of(
              "type", e.getClass().getName(), "message", Objects.toString(e.getMessage(), ""))));
          execution = new RouteExecutionResult("工具执行失败：" + Objects.toString(e.getMessage(),
              e.getClass().getSimpleName()), error);
        }
        historyTurn.finishToolCall(result.getToolCallId(), execution.toolResult());
        return execution;
      }
      log.error("Unknown function router target {}, fallback to legacy router, chatId={}",
          result.getFunctionName(), chatId);
    } else if (result.isDirectReply()) {
      return new RouteExecutionResult(result.getReply(), result.getReply());
    } else if (result.isUnsupported()) {
      log.error("Function router unsupported for current LLM, fallback to legacy router, chatId={}",
          chatId);
    } else {
      log.warn("Function router failed, fallback to legacy router, chatId={}", chatId);
    }

    reportStage(progress, TurnStage.THINKING);
    var resultMap = classifierTool.run(content, globalMessage);
    String args = resultMap.get("args") == null ? "" : resultMap.get("args").toString();
    List<String> value = Cast.castList(resultMap.get("value"), String.class);
    if (value == null || value.isEmpty()) {
      reportStage(progress, TurnStage.COMPOSING);
      String directReply = chatTool.run(mergeRouterArgs(content, args), globalMessage);
      return new RouteExecutionResult(directReply, directReply);
    }
    reportRouteStage(progress, value.get(0), dataArgs);
    return executeToolRoute(value.get(0), content, args, globalMessage, dataArgs);
  }

  private static void reportRouteStage(Consumer<TurnStage> progress, String routeId,
      String... dataArgs) {
    if (progress == null)
      return;
    switch (routeId) {
      case "1", "2", "3", "6", "7", "9", "11" -> progress.accept(TurnStage.TOOL);
      case "4", "10" -> progress.accept(TurnStage.THINKING);
      case "8" -> {
        if (dataArgs.length == 0 || !"false".equals(dataArgs[0]))
          progress.accept(TurnStage.TOOL);
      }
      default -> progress.accept(TurnStage.COMPOSING);
    }
  }

  private static void reportStage(Consumer<TurnStage> progress, TurnStage stage) {
    if (progress != null)
      progress.accept(stage);
  }

  private RouteExecutionResult executeToolRoute(String routeId, String content, String args,
      Map<String, Object> globalMessage, String... dataArgs) {
    String routeArgs = mergeRouterArgs(content, args);
    String answer;
    String toolResult;
    switch (routeId) {
      case "1" -> {
        toolResult = weatherTool.run(routeArgs, globalMessage);
        answer = ToolPrefix.WEATHER.getPrefix() + toolResult;
      }
      case "2" -> {
        toolResult = controlTool.run(routeArgs, globalMessage);
        answer = ToolPrefix.CONTROL.getPrefix() + toolResult;
      }
      case "3" -> {
        var musicMap = musicTool.run(routeArgs, globalMessage);
        toolResult = musicMap.get("answer");
        answer = ToolPrefix.MUSIC.getPrefix() + toolResult + musicMap.get("url");
      }
      case "4" -> {
        toolResult = agent.run(routeArgs, globalMessage);
        answer = ToolPrefix.AGENT.getPrefix() + toolResult;
      }
      case "6" -> {
        toolResult = wxBoundProductTool.run(routeArgs, globalMessage);
        answer = ToolPrefix.WX_BOUND_PRODUCT.getPrefix() + toolResult;
      }
      case "7" -> {
        toolResult = wxProductActiveTool.run(routeArgs, globalMessage);
        answer = ToolPrefix.WX_PRODUCT_ACTIVE.getPrefix() + toolResult;
      }
      case "8" -> {
        if (dataArgs.length > 0 && dataArgs[0].equals("false")) {
          toolResult = "定时任务禁止递归调用!!!";
        } else {
          toolResult = scheduleTool.run(routeArgs, globalMessage);
        }
        answer = ToolPrefix.SCHEDULE.getPrefix() + toolResult;
      }
      case "9" -> {
        toolResult = productRoleTool.run(routeArgs, globalMessage);
        answer = ToolPrefix.PRODUCT_ROLE.getPrefix() + toolResult;
      }
      case "10" -> {
        toolResult = mcpAgent.run(routeArgs, globalMessage);
        answer = ToolPrefix.MCP_AGENT.getPrefix() + toolResult;
      }
      case "11" -> {
        toolResult = goodByeTool.run(routeArgs, globalMessage);
        answer = ToolPrefix.GOODBYE.getPrefix() + toolResult;
      }
      default -> {
        answer = chatTool.run(routeArgs, globalMessage);
        toolResult = answer;
      }
    }
    return new RouteExecutionResult(answer, toolResult);
  }

  private String resolvePredictedChatAnswer(
      String content,
      Map<String, Object> globalMessage,
      Thread predictionThread,
      AtomicReference<String> predictionResult,
      AtomicBoolean predictionCancelled,
      CountDownLatch predictionLatch,
      Queue<String> mainQueue,
      Queue<String> predictionQueue,
      String chatId) {

    if (!branchPredictionEnabled || predictionThread == null) {
      return chatTool.run(content, globalMessage);
    }

    if (predictionThread.isAlive() || predictionResult.get() != null) {
      log.debug("[BranchPrediction] HIT, chatId={}", chatId);
      Consumer<String> speechText = GlobalMessageContext.speechText(globalMessage);

      Thread.ofVirtual().start(() -> {
        try {
          while (predictionThread.isAlive() || !predictionQueue.isEmpty()) {
            if (predictionCancelled.get()) {
              predictionQueue.clear();
              break;
            }
            String token = predictionQueue.poll();
            if (token != null) {
              mainQueue.offer(token);
              if (speechText != null && !"[DONE]".equals(token)) {
                speechText.accept(token);
              }
            } else {
              Thread.yield();
            }
          }
        } catch (Exception e) {
          predictionQueue.clear();
          Thread.currentThread().interrupt();
        }
      });

      try {
        predictionLatch.await(100, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        log.warn("[BranchPrediction] interrupted, chatId={}", chatId);
      }

      String result = predictionResult.get();
      if (result != null) {
        return result;
      }

      log.warn("[BranchPrediction] null result, chatId={}", chatId);
      predictionCancelled.set(true);
      predictionQueue.clear();
      return "";
    }

    log.debug("[BranchPrediction] MISS, chatId={}", chatId);
    predictionCancelled.set(true);
    predictionQueue.clear();
    return chatTool.run(content, globalMessage);
  }

  private record RouteExecutionResult(String answer, String toolResult) {}

  private List<ModelMessage> loadConversationMemory(String chatId) {
    return loadConversationMemory(chatId, conversationMemoryPolicy);
  }

  private List<ModelMessage> loadConversationMemory(String chatId,
      ConversationMemoryPolicy memoryPolicy) {
    List<ModelMessage> memory = new ArrayList<>();
    Object memoryCache = redisUtil.get("memory" + chatId);
    if (memoryCache != null) {
      try {
        memory.addAll(ConversationHistoryCodec.restoreCache(memoryCache));
      } catch (Exception e) {
        log.warn("load cached memory failed, chatId={}", chatId, e);
      }
    }
    if (!memory.isEmpty()) {
      return memory;
    }
    try {
      List<HistoryMessageEntity> recentHistory =
          historyMessageEntityService.findRecentByChatId(
              chatId, memoryPolicy.retainedMessageCount());
      memory.addAll(ConversationHistoryCodec.restore(recentHistory));
      if (!memory.isEmpty()) {
        log.debug("restored {} memory messages from history, chatId={}", memory.size(), chatId);
      }
    } catch (Exception e) {
      log.warn("restore memory from history failed, chatId={}", chatId, e);
    }
    return memory;
  }

  private long currentMemoryRevision(String chatId) {
    Object revision = redisUtil.get(GlobalMessageContext.memoryRevisionKey(chatId));
    if (revision == null) {
      return 0L;
    }
    try {
      return revision instanceof Number number
          ? number.longValue()
          : Long.parseLong(revision.toString());
    } catch (NumberFormatException e) {
      log.warn("invalid memory revision, chatId={}, revision={}", chatId, revision);
      return 0L;
    }
  }

  private boolean markMemorySummaryInProgress(String chatId) {
    return redisUtil.tryLock(
        GlobalMessageContext.memoryBootstrapKey(chatId), UUID.randomUUID().toString(), 300);
  }

  /** Per-request event writer. Persistence failures never cause execution retries. */
  private final class HistoryTurn {
    private final String chatId;
    private final String requestId = UUID.randomUUID().toString();
    private final String userContent;
    private final List<ModelMessage> protocolMessages = new ArrayList<>();
    private int sequence;
    private long lastTime;

    private HistoryTurn(String chatId, String userContent) {
      this.chatId = chatId;
      this.userContent = userContent;
      // Lets the caller store this turn's token usage under the same request id as the history.
      LlmUsageContext.setRequestId(requestId);
    }

    private void startToolCall(FunctionResult result) {
      FunctionToolCallMessage call = new FunctionToolCallMessage(result.getToolCallId(),
          result.getFunctionName(), result.getArguments(), result.getReply(),
          result.getReasoningContent());
      append("user", userContent);
      append(ConversationHistoryCodec.TOOL_CALL_TYPE, ConversationHistoryCodec.encode(call));
      protocolMessages.add(new ModelMessage(ModelMessageRole.ASSISTANT.value(), call, requestId));
    }

    private void finishToolCall(String toolCallId, String result) {
      FunctionToolResultMessage toolResult = new FunctionToolResultMessage(toolCallId, result);
      append(ConversationHistoryCodec.TOOL_RESULT_TYPE,
          ConversationHistoryCodec.encode(toolResult));
      protocolMessages.add(new ModelMessage(ModelMessageRole.TOOL.value(), toolResult, requestId));
    }

    private void finish(String answer) {
      if (!protocolMessages.isEmpty()) {
        append("assistant", answer);
      } else {
        try {
          historyMessageEntityService.recordHistoryMessage(chatId, requestId, userContent, answer);
        } catch (Exception e) {
          log.warn("record history failed, chatId={}, requestId={}", chatId, requestId, e);
        }
      }
    }

    private void append(String messageType, String content) {
      sequence++;
      lastTime = Math.max(System.currentTimeMillis(), lastTime + 1);
      try {
        historyMessageEntityService.recordHistoryEvent(chatId, requestId, sequence, messageType,
            content, lastTime);
      } catch (Exception e) {
        log.warn("record history event failed, chatId={}, requestId={}, sequence={}, type={}",
            chatId, requestId, sequence, messageType, e);
      }
    }
  }

  private String mergeRouterArgs(String content, String rawArguments) {
    String routedArgs = extractRoutedArgs(rawArguments);
    String originalContent = content == null ? "" : content.trim();
    if (routedArgs.isBlank()) {
      return originalContent;
    }
    if (originalContent.isBlank()) {
      return routedArgs;
    }
    if (routedArgs.equals(originalContent)) {
      return originalContent;
    }
    return "用户原始输入:\n" + originalContent + "\n上下文补充:\n" + routedArgs;
  }

  private String extractRoutedArgs(String rawArguments) {
    if (rawArguments == null || rawArguments.isBlank()) {
      return "";
    }
    String trimmed = rawArguments.trim();
    if (trimmed.startsWith("{")) {
      try {
        JSONObject obj = JSON.parseObject(trimmed);
        if (obj != null) {
          String args = obj.getString("args");
          if (args != null) {
            return args.trim();
          }
        }
      } catch (Exception e) {
        log.debug("failed to parse function router arguments as JSON: {}", trimmed, e);
      }
    }
    return trimmed;
  }
}
