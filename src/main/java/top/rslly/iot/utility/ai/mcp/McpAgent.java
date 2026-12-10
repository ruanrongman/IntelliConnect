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
package top.rslly.iot.utility.ai.mcp;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.core.env.Environment;
import java.util.concurrent.CancellationException;
import top.rslly.iot.utility.ai.AgentTaskContext;
import top.rslly.iot.models.AdminConfigEntity;
import top.rslly.iot.models.ProductSkillsEntity;
import top.rslly.iot.services.AdminConfigServiceImpl;
import top.rslly.iot.services.McpEndpointConfigService;
import top.rslly.iot.services.UserConfigServiceImpl;
import top.rslly.iot.services.agent.McpServerServiceImpl;
import top.rslly.iot.services.agent.ProductSkillsServiceImpl;
import top.rslly.iot.utility.ai.GlobalMessageContext;
import top.rslly.iot.utility.ai.LlmDiyUtility;
import top.rslly.iot.utility.ai.ModelMessage;
import top.rslly.iot.utility.ai.ModelMessageRole;
import top.rslly.iot.utility.ai.llm.LLM;
import top.rslly.iot.utility.ai.llm.LlmJsonResponseParser;
import top.rslly.iot.utility.ai.llm.FunctionResult;
import top.rslly.iot.utility.ai.llm.FunctionStreamHandler;
import top.rslly.iot.utility.ai.llm.FunctionToolCallMessage;
import top.rslly.iot.utility.ai.llm.FunctionToolResultMessage;
import top.rslly.iot.utility.ai.llm.FunctionToolSpec;
import top.rslly.iot.utility.ai.llm.usage.LlmUsageContext;
import top.rslly.iot.utility.ai.prompts.AgentTaskContextPrompt;
import top.rslly.iot.utility.ai.prompts.ReactPrompt;
import top.rslly.iot.utility.ai.sandbox.SandboxResult;
import top.rslly.iot.utility.ai.sandbox.SandboxService;
import top.rslly.iot.utility.ai.toolAgent.AgentEventSourceListener;
import top.rslly.iot.utility.ai.tools.BashTool;
import top.rslly.iot.utility.ai.tools.BaseTool;
import top.rslly.iot.utility.ai.tools.EditTool;
import top.rslly.iot.utility.ai.tools.GrepTool;
import top.rslly.iot.utility.ai.tools.ImageTool;
import top.rslly.iot.utility.ai.tools.JsExecuteTool;
import top.rslly.iot.utility.ai.tools.MarkdownToPdfTool;
import top.rslly.iot.utility.ai.tools.ToolPrefix;
import top.rslly.iot.utility.ai.tools.WorkspaceTool;
import top.rslly.iot.utility.smartVoice.XiaoZhiWebsocket;

import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

@Component
@Slf4j
@Data
public class McpAgent implements BaseTool<String> {
  private static final String EPOCH_LIMIT_CONFIG_KEY = "mcp.agent.epoch_limit";
  private static final int MAX_EPOCH_LIMIT = 100;

  @Value("${ai.mcp.agent-llm}")
  private String llmName;

  @Value("${ai.mcp.agent-epoch-limit:8}")
  private int epochLimit;
  @Value("${ai.mcp.agent-speedUp:true}")
  private boolean speedUp;
  @Value("${ai.agent.showThinking:true}")
  private boolean showThinking;
  @Value("${ai.mcp.agent-include-thought:false}")
  private boolean includeThought;
  private String name = "mcpAgent";

  @Autowired
  private ReactPrompt reactPrompt;
  @Autowired
  private AgentTaskContextPrompt agentTaskContextPrompt;
  @Autowired
  private McpServerServiceImpl mcpServerService;
  @Autowired
  private McpWebsocket mcpWebsocket;
  @Autowired
  private LlmDiyUtility llmDiyUtility;
  @Autowired
  private ProductSkillsServiceImpl productSkillsService;
  @Autowired
  private JsExecuteTool jsExecuteTool;
  @Autowired
  private SandboxService sandboxService;
  @Autowired
  private BashTool bashTool;
  @Autowired
  private EditTool editTool;
  @Autowired
  private GrepTool grepTool;
  @Autowired
  private ImageTool imageTool;
  @Autowired
  private WorkspaceTool workspaceTool;
  @Autowired
  private MarkdownToPdfTool markdownToPdfTool;
  @Autowired
  private AdminConfigServiceImpl adminConfigService;
  @Autowired
  private UserConfigServiceImpl userConfigService;
  @Autowired
  private Environment environment;
  @Autowired
  private McpEndpointConfigService mcpEndpointConfigService;
  @Value("${ai.router.mode:prompt}")
  private String routerMode;
  @Value("${ai.mcp.agent-mode:prompt}")
  private String mcpAgentMode;
  @Value("${ai.mcp.agent-function-timeout-seconds:660}")
  private long functionTimeoutSeconds;

  // 添加锁和条件变量映射（与ChatTool保持一致）
  private final Map<String, Lock> lockMap = new ConcurrentHashMap<>();
  private final Map<String, Condition> conditionMap = new ConcurrentHashMap<>();
  private final Map<String, String> dataMap = new ConcurrentHashMap<>();
  private final Map<String, FunctionResult> functionDataMap = new ConcurrentHashMap<>();

  private static final List<String> COMFORT_PHRASES = Arrays.asList(
      "嗯～",
      "哦～",
      "好～",
      "行～",
      "来啦～",
      "稍等～",
      "马上～",
      "正在～",
      "处理中～",
      "查询中～",
      "思考中～",
      "嗯哼～",
      "好的～",
      "收到～",
      "了解～");

  private String getRandomComfortPhrase() {
    return COMFORT_PHRASES.get(ThreadLocalRandom.current().nextInt(COMFORT_PHRASES.size()));
  }

  public String getDescription(int productId, String chatId) {
    var mcpServerEntities = mcpServerService.findAllByProductId(productId);
    var mcpWebSocketRunning = mcpWebsocket.isRunning(McpWebsocket.DEVICE_SERVER_NAME, chatId);
    var mcpEndpointRunning = hasRunningEndpoint(productId);
    var productSkillsEntities = productSkillsService.findAllByProductId(productId);
    if (mcpServerEntities.isEmpty() && productSkillsEntities.isEmpty() && !mcpWebSocketRunning
        && !mcpEndpointRunning) {
      return WorkspaceTool.ROUTING_DESCRIPTION;
    }
    StringBuilder toolDescriptions = new StringBuilder();
    for (var mcpServerEntity : mcpServerEntities) {
      toolDescriptions.append(mcpServerEntity.getDescription()).append("|");
    }
    for (var productSkillsEntity : productSkillsEntities) {
      toolDescriptions.append(productSkillsEntity.getName()).append("|");
    }
    toolDescriptions.append(mcpWebsocket.getIntention(McpWebsocket.DEVICE_SERVER_NAME, chatId));
    appendEndpointIntentions(toolDescriptions, productId);
    return WorkspaceTool.ROUTING_DESCRIPTION + " | " + toolDescriptions;
  }

  public void initClients(int productId, Map<String, McpSyncClient> clientMap)
      throws IllegalArgumentException {
    // 解析配置
    var mcpServerEntities = mcpServerService.findAllByProductId(productId);
    for (var mcpServerEntity : mcpServerEntities) {
      String key = mcpServerEntity.getDescription();
      String url = mcpServerEntity.getUrl();
      String sseEndpoint = mcpServerEntity.getSseEndpoint();
      try {
        // 创建 transport 和 client
        McpClientTransport transport = HttpClientSseClientTransport
            .builder(url)
            .sseEndpoint(sseEndpoint)
            .build();
        McpSyncClient client = McpClient.sync(transport)
            .requestTimeout(Duration.ofSeconds(10))
            .capabilities(McpSchema.ClientCapabilities.builder()
                .roots(true)
                .sampling()
                .build())
            .build();
        client.initialize();
        client.ping();
        clientMap.put(client.getServerInfo().name(), client);
        log.info("Initialized MCP server [{}] at {}", key, url);
      } catch (Exception e) {
        log.error("Failed to initialize MCP server [{}] at {}", key, url);
      }
    }
    if (clientMap.isEmpty()) {
      throw new IllegalArgumentException("No MCP server found for productId: " + productId);
    }
  }

  private boolean isQueueRemoved(String chatId, Map<String, Queue<String>> queueMap) {
    if (queueMap == null) {
      return false;
    }
    boolean removed = !queueMap.containsKey(chatId);
    if (removed) {
      log.info("检测到队列被移除，Agent 中断执行，chatId: {}", chatId);
    }
    return removed;
  }

  @Override
  public String run(String question) {
    return null;
  }

  @Override
  public String run(String question, Map<String, Object> globalMessage) {
    Map<String, McpSyncClient> clientMap = new LinkedHashMap<>();
    String chatId = (String) globalMessage.get("chatId");
    int productId = (int) globalMessage.get("productId");
    Map<String, Queue<String>> queues = (Map<String, Queue<String>>) globalMessage.get("queueMap");
    AgentTaskContext context = new AgentTaskContext(
        AgentTaskContext.Settings.resolve("mcp.agent", productId, userConfigService, environment),
        question, GlobalMessageContext.conversationHistory(globalMessage),
        () -> llmDiyUtility.getDiyLlm(productId, llmName, "10"),
        () -> isQueueRemoved(chatId, queues),
        event -> {
          Queue<String> queue = queues == null ? null : queues.get(chatId);
          if (queue != null)
            queue.add(event);
        }, functionTimeoutSeconds, agentTaskContextPrompt);
    try (LlmUsageContext.Scope ignored = LlmUsageContext.isolateContext()) {
      return runTask(question, globalMessage, clientMap, context);
    } catch (CancellationException e) {
      return "操作已取消";
    } catch (RuntimeException e) {
      log.error("MCP Agent task failed, chatId={}", chatId, e);
      String failure = e instanceof IllegalArgumentException ? e.getMessage()
          : "模型工具调用中断，任务未能完成。已执行的操作不会自动重试。";
      Queue<String> queue = queues == null ? null : queues.get(chatId);
      if (queue != null) {
        queue.add(failure);
        if (!Boolean.TRUE.equals(globalMessage.get("mcpIsTool")))
          queue.add("[DONE]");
      }
      return failure;
    } finally {
      cleanupResources(clientMap, chatId);
    }
  }

  private String runTask(String question, Map<String, Object> globalMessage,
      Map<String, McpSyncClient> clientMap, AgentTaskContext taskContext) {
    String chatId = (String) globalMessage.get("chatId");
    int productId = (int) globalMessage.get("productId");
    boolean mcpIsTool = false;
    if (globalMessage.containsKey("mcpIsTool"))
      mcpIsTool = (boolean) globalMessage.get("mcpIsTool");
    if (!mcpServerService.findAllByProductId(productId).isEmpty()) {
      try {
        initClients(productId, clientMap);
      } catch (Exception e) {
        return "连接mcp服务器失败";
      }
    }

    if (isFunctionMcpAgentMode()) {
      String functionResult =
          runFunctionCalling(question, globalMessage, clientMap, mcpIsTool, taskContext);
      if (functionResult != null) {
        return functionResult;
      }
      // ReAct keeps time and memory in its own system prompt.
      taskContext.setRuntimeContext("");
      log.info("MCP Agent function calling unavailable, fallback to ReAct prompt mode");
    }

    // 仅在 speedUp 模式下初始化同步资源
    if (speedUp) {
      lockMap.computeIfAbsent(chatId, k -> new ReentrantLock());
      conditionMap.computeIfAbsent(chatId, k -> lockMap.get(k).newCondition());
    }

    // 构建 system prompt，包括所有服务器的工具描述
    String system;
    int currentEpochLimit = getEpochLimitConfig(productId);
    boolean includeThoughtEnabled = getIncludeThoughtConfig();
    try {
      String toolDescriptions = combineToolDescriptions(clientMap);
      if (mcpWebsocket.isRunning(McpWebsocket.DEVICE_SERVER_NAME, chatId)) {
        toolDescriptions +=
            mcpWebsocket.combineToolDescription(McpWebsocket.DEVICE_SERVER_NAME, chatId);
      }
      toolDescriptions += combineEndpointToolDescriptions(productId);
      if (!productSkillsService.findAllByProductId(productId).isEmpty()) {
        toolDescriptions += productSkillsService.combineToolDescription(productId);
      }
      toolDescriptions += sandboxToolDescription();
      toolDescriptions += markdownPdfToolDescription(productId);
      toolDescriptions += workspaceToolDescription();
      system = taskContext.unlimited()
          ? reactPrompt.getReact(toolDescriptions, question, productId, 1, currentEpochLimit,
              includeThoughtEnabled, true)
          : reactPrompt.getReact(toolDescriptions, question, productId, 1, currentEpochLimit,
              includeThoughtEnabled);
    } catch (Exception e) {
      return "获取工具描述失败";
    }
    Map<String, Queue<String>> queueMap =
        (Map<String, Queue<String>>) globalMessage.get("queueMap");
    var queue = queueMap == null ? null : queueMap.get(chatId);
    if (queue != null) {
      queue.add(ToolPrefix.MCP_AGENT.getPrefix());
      if (!isFunctionRouterMode()) {
        queue.add(getRandomComfortPhrase());
      }
    }
    // log.info("system: {}", system);

    List<ModelMessage> messages = new ArrayList<>();
    String toolResult = "";

    log.info("mcp agent epoch limit{}", currentEpochLimit);
    long iteration = 0;
    while (taskContext.unlimited() || iteration < currentEpochLimit) {
      if (isQueueRemoved(chatId, queueMap)) {
        cleanupResources(clientMap, chatId);
        return "操作已取消";
      }
      messages = taskContext.prepare(ReactPrompt.withCurrentStep(system, iteration + 1), List.of());

      var obj =
          callLLMForThought(question, messages, queueMap, chatId, productId, includeThoughtEnabled,
              GlobalMessageContext.reasoningQueue(globalMessage));
      if (obj == null) {
        cleanupResources(clientMap, chatId);
        return "小主人抱歉哦，服务器现在繁忙。";
      }
      String thought;
      String answer;
      try {
        thought = obj.getString("thought");
        answer = obj.getJSONObject("action").getString("answer");
      } catch (Exception e) {
        log.error("解析LLM响应失败: {}", e.getMessage());
        cleanupResources(clientMap, chatId);
        return "解析LLM响应失败";
      }

      try {
        var action = obj.getJSONObject("action");
        String fullName = action.getString("name");
        String args = action.getString("args");

        // 格式: serverKey:toolName
        if (!fullName.contains(":") && !fullName.equals("finish")) {
          toolResult = "Error calling tool, must use format 'serverKey:toolName'";
          taskContext.append(new ModelMessage(ModelMessageRole.ASSISTANT.value(),
              buildThoughtLine(thought) + "\nAction: " + fullName),
              new ModelMessage(ModelMessageRole.USER.value(), "Observation: " + toolResult),
              toolResult);
          if (queue != null) {
            queue.add("调用工具出现小错误");
          }
          log.warn("Invalid tool name format: {}", fullName); // 添加日志记录
          iteration++;
          continue; // 继续下一轮迭代或根据需要跳出
        }
        String[] parts = fullName.split(":", 2);
        if (parts.length != 2 || parts[0].equalsIgnoreCase("finish")) {
          // 释放mcp客户端
          cleanupResources(clientMap, chatId);
          // finish or invalid format
          String content = JSON.parseObject(args).getString("content");
          if (queue != null) {
            queue.add(content);
            if (!mcpIsTool)
              queue.add("[DONE]");
          }
          return content;
        }
        String serverKey = parts[0];
        String toolName = parts[1];
        GlobalMessageContext.reportToolStart(globalMessage);
        // 调用指定服务器的工具
        try {
          if (serverKey.equals(McpWebsocket.DEVICE_SERVER_NAME)) {
            toolResult = mcpWebsocket.sendToolCall(McpWebsocket.DEVICE_SERVER_NAME, chatId,
                toolName, args, XiaoZhiWebsocket.clients.get(chatId), productId);
          } else if (McpWebsocket.isEndpointServerName(serverKey)) {
            int endpointIndex = McpWebsocket.parseEndpointIndexFromServerName(serverKey);
            String endpointChatId = McpWebsocket.getEndpointChatId(productId, endpointIndex);
            toolResult = mcpWebsocket.sendToolCall(serverKey, endpointChatId, toolName, args,
                McpWebsocketEndpoint.clients.get(endpointChatId), productId);
          } else if (serverKey.equals("skills")) {
            if (toolName.equals(MarkdownToPdfTool.NAME)) {
              toolResult = markdownToPdfTool.run(args, globalMessage);
            } else if (toolName.equals(workspaceTool.getName())) {
              toolResult = workspaceTool.run(args, globalMessage);
            } else if (toolName.equals(jsExecuteTool.getName())) {
              toolResult = jsExecuteTool.run(args, globalMessage);
            } else if (sandboxService.isAvailable() && toolName.equals(bashTool.getName())) {
              toolResult = bashTool.run(args, globalMessage);
            } else if (sandboxService.isAvailable() && toolName.equals(editTool.getName())) {
              toolResult = editTool.run(args, globalMessage);
            } else if (sandboxService.isAvailable() && toolName.equals(grepTool.getName())) {
              toolResult = grepTool.run(args, globalMessage);
            } else if (sandboxService.isAvailable() && toolName.equals(imageTool.getName())) {
              toolResult = imageTool.run(args, globalMessage);
            } else {
              List<ProductSkillsEntity> skillsEntity =
                  productSkillsService.findAllByProductIdAndName(productId, toolName);
              if (skillsEntity.isEmpty()) {
                toolResult = "Failed to invoke skill: unknown skill \"" + toolName + "\"";
              } else {
                toolResult = invokeSkill(skillsEntity.get(0), globalMessage);
              }
            }
          } else {
            McpSyncClient client = clientMap.get(serverKey);
            if (client == null) {
              throw new IllegalArgumentException("Unknown server key: " + serverKey);
            }
            McpSchema.CallToolResult result = client.callTool(
                new McpSchema.CallToolRequest(toolName, args));
            toolResult = result.content().get(0).toString();
          }
        } catch (Exception e) {
          log.error("Error during tool call{}", e.getMessage());
          toolResult = "Error calling tool, please try again";
        }
        // 更新对话
        taskContext.append(new ModelMessage(ModelMessageRole.ASSISTANT.value(),
            String.format("%s\nAction: %s(%s)", buildThoughtLine(thought), fullName, args)),
            new ModelMessage(ModelMessageRole.USER.value(), "Observation: " + toolResult),
            toolResult);
        if (queue != null) {
          queue.add(ToolPrefix.getToolCallPrefix(fullName));
        }
        log.info("Thought: {}", thought);
        log.info("Observation ({}): {}", fullName, toolResult);

      } catch (Exception e) {
        log.error("Error during tool call{}", e.getMessage());
        if (answer == null)
          answer = "mcp服务器调用发生严重错误，请检查mcp服务器";
        if (queue != null) {
          queue.add(answer);
          if (!mcpIsTool)
            queue.add("[DONE]");
        }
        cleanupResources(clientMap, chatId);
        return answer;
      }
      iteration++;
    }
    taskContext.prepare(system, List.of());
    // 释放mcp客户端
    cleanupResources(clientMap, chatId);
    // 超出迭代轮次，调用模型进行总结
    String summaryPrompt = "请根据以上对话历史和最终观察结果，总结回答最初的问题: " + question;
    messages.clear();
    messages.add(new ModelMessage(ModelMessageRole.SYSTEM.value(), summaryPrompt));
    messages.add(new ModelMessage(ModelMessageRole.USER.value(),
        String.join("\n\n", taskContext.observations())));

    LLM summaryLlm = llmDiyUtility.getDiyLlm(productId, llmName, "10");
    try {
      toolResult = summaryLlm.commonChat(summaryPrompt, messages, false);
      try {
        var temp = toolResult.replace("```json", "").replace("```JSON", "").replace("```", "");
        JSONObject jsonResponse = JSON.parseObject(temp);
        if (jsonResponse == null)
          throw new Exception("json parse error");
        try {
          toolResult =
              jsonResponse.getJSONObject("action").getJSONObject("args").getString("content");
        } catch (Exception ignore) {
          toolResult = jsonResponse.getJSONObject("action").getJSONObject("args").toString();
        }
      } catch (Exception e) {
        log.error("Error during summary generation: ", e);
      }
    } catch (Exception e) {
      log.error("Error generating summary after max iterations: ", e);
      toolResult = "经过多次尝试仍未找到完整答案，请重新提问或提供更多细节。";
    }
    if (toolResult == null) {
      toolResult = "经过多次尝试仍未找到完整答案，请重新提问或提供更多细节。";
    }
    if (queue != null) {
      queue.add(toolResult);
      if (!mcpIsTool)
        queue.add("[DONE]");
    }
    return toolResult;
  }

  /**
   * 调用LLM获取thought，支持流式和非流式
   */
  private JSONObject callLLMForThought(String question, List<ModelMessage> messages,
      Map<String, Queue<String>> queueMap, String chatId, int productId,
      boolean includeThoughtEnabled, Queue<String> reasoningQueue) {
    LLM llm = llmDiyUtility.getDiyLlm(productId, llmName, "10", true);
    if (speedUp) {
      // 使用流式调用，实时获取thought内容
      dataMap.remove(chatId);

      try {
        llm.streamJsonChat(question, messages, true,
            new AgentEventSourceListener(queueMap, chatId, this, "thought",
                showThinking && includeThoughtEnabled, reasoningQueue));

        Lock chatLock = lockMap.get(chatId);
        Condition chatCondition = conditionMap.get(chatId);

        chatLock.lock();
        try {
          // 等待流式响应完成
          while (dataMap.get(chatId) == null) {
            chatCondition.await();
          }
        } catch (InterruptedException e) {
          log.error("等待LLM响应时被中断: {}", e.getMessage());
          Thread.currentThread().interrupt();
          return null;
        } finally {
          chatLock.unlock();
        }

        String data = dataMap.get(chatId);
        if (data == null || data.isEmpty()) {
          log.error("LLM返回空数据");
          return null;
        }

        try {
          return LlmJsonResponseParser.parse(data);
        } catch (Exception e) {
          log.error("解析LLM响应JSON失败: {}, data: {}", e.getMessage(), data);
          return null;
        }
      } catch (Exception e) {
        log.error("流式调用LLM失败: {}", e.getMessage());
        return null;
      }
    } else {
      // 非流式调用
      try {
        return llm.jsonChat(question, messages, true);
      } catch (Exception e) {
        log.error("调用LLM失败: {}", e.getMessage());
        return null;
      }
    }
  }

  /**
   * 清理资源（MCP客户端、锁、条件变量等）
   */
  private void cleanupResources(Map<String, McpSyncClient> clientMap, String chatId) {
    // 释放mcp客户端
    for (var client : clientMap.values()) {
      try {
        client.close();
      } catch (Exception e) {
        log.error("关闭MCP客户端失败: {}", e.getMessage());
      }
    }
    clientMap.clear();

    // 清理锁和条件变量
    dataMap.remove(chatId);
    functionDataMap.remove(chatId);
    conditionMap.remove(chatId);
    lockMap.remove(chatId);
  }

  /**
   * 汇总所有服务器的工具描述，名称前添加 serverKey 前缀
   */
  private String combineToolDescriptions(Map<String, McpSyncClient> clientMap) {
    StringBuilder sb = new StringBuilder();
    for (var entry : clientMap.entrySet()) {
      String key = entry.getKey();
      McpSchema.ListToolsResult tools = entry.getValue().listTools();
      for (McpSchema.Tool tool : tools.tools()) {
        sb.append("Tool: ").append(key).append(":").append(tool.name()).append("\n");
        sb.append("  Description: ").append(tool.description()).append("\n");
        sb.append("  Input Schema: ").append(tool.inputSchema()).append("\n");
        sb.append("\n");
      }
    }
    return sb.toString();
  }

  private String buildThoughtLine(String thought) {
    if (thought == null || thought.isBlank()) {
      return "";
    }
    return "\nThought: " + thought;
  }

  private boolean getIncludeThoughtConfig() {
    try {
      List<AdminConfigEntity> configs =
          adminConfigService.findAllBySetKey("ai_mcp_agent_include_thought");
      if (!configs.isEmpty() && configs.get(0).getSetValue() != null) {
        return Boolean.parseBoolean(configs.get(0).getSetValue());
      }
    } catch (Exception e) {
      log.error("从数据库获取MCP Agent thought配置失败", e);
    }
    return includeThought;
  }

  private int getEpochLimitConfig(int productId) {
    try {
      String value = userConfigService.getConfigValue(productId, EPOCH_LIMIT_CONFIG_KEY);
      if (value == null || value.isBlank()) {
        return epochLimit;
      }
      int configuredEpochLimit = Integer.parseInt(value.trim());
      if (configuredEpochLimit < 1) {
        return epochLimit;
      }
      return Math.min(MAX_EPOCH_LIMIT, configuredEpochLimit);
    } catch (NumberFormatException e) {
      log.warn("Invalid MCP Agent epoch limit config: productId={}, key={}", productId,
          EPOCH_LIMIT_CONFIG_KEY, e);
      return epochLimit;
    } catch (Exception e) {
      log.error("从用户配置获取MCP Agent epochLimit失败", e);
      return epochLimit;
    }
  }

  private boolean isFunctionRouterMode() {
    return "function".equalsIgnoreCase(routerMode);
  }

  private boolean isFunctionMcpAgentMode() {
    return "function".equalsIgnoreCase(mcpAgentMode);
  }

  private String runFunctionCalling(String question, Map<String, Object> globalMessage,
      Map<String, McpSyncClient> clientMap, boolean mcpIsTool, AgentTaskContext taskContext) {
    String chatId = (String) globalMessage.get("chatId");
    int productId = (int) globalMessage.get("productId");
    Map<String, Queue<String>> queueMap =
        (Map<String, Queue<String>>) globalMessage.get("queueMap");
    Queue<String> queue = queueMap == null ? null : queueMap.get(chatId);
    LLM llm = llmDiyUtility.getDiyLlm(productId, llmName, "10", true);
    if (!llm.supportsFunctionCalling()) {
      return null;
    }
    if (queue != null) {
      queue.add(ToolPrefix.MCP_AGENT.getPrefix());
    }

    FunctionToolRegistry registry = buildMcpFunctionToolRegistry(productId, chatId, clientMap);
    if (registry.toolSpecs().isEmpty()) {
      cleanupResources(clientMap, chatId);
      return "产品下面没有任何可调用的mcp工具或者skills";
    }
    int currentEpochLimit = getEpochLimitConfig(productId);
    String system = reactPrompt.getFunctionCalling(question, productId);
    taskContext.setRuntimeContext(reactPrompt.getFunctionCallingRuntimeContext(productId));
    List<ModelMessage> messages;
    String finalAnswer = null;
    for (long iteration = 0; taskContext.unlimited()
        || iteration < currentEpochLimit; iteration++) {
      if (isQueueRemoved(chatId, queueMap)) {
        return "操作已取消";
      }
      messages = taskContext.prepare(system, registry.toolSpecs());
      List<String> toolObservations = taskContext.observations();
      FunctionResult result =
          callFunctionLlm(question, messages, registry.toolSpecs(), queueMap, chatId, llm,
              GlobalMessageContext.reasoningQueue(globalMessage),
              GlobalMessageContext.speechText(globalMessage));
      if (result == null || result.isUnsupported() || result.isError()) {
        if (iteration == 0 && result != null && result.isUnsupported()) {
          return null;
        }
        throw new IllegalStateException("MCP Agent model call failed after task execution started");
      }
      if (result.isDirectReply()) {
        String directReply = result.getReply();
        if (shouldSuppressDirectReply(directReply, toolObservations)) {
          taskContext.append(new ModelMessage(ModelMessageRole.ASSISTANT.value(), directReply),
              new ModelMessage(ModelMessageRole.USER.value(),
                  "这只是进度提示，不是最终回答。请继续调用合适的工具，或在确实不需要工具时给出完整答案。"),
              null);
          continue;
        }
        cleanupResources(clientMap, chatId);
        if (queue != null) {
          if (!speedUp) {
            queue.add(directReply);
          }
          if (!mcpIsTool) {
            queue.add("[DONE]");
          }
        }
        return directReply;
      }
      if (!result.isToolCall()) {
        throw new IllegalStateException(
            "Unexpected MCP Agent function result: " + result.getType());
      }
      McpFunctionRef functionRef = registry.refMap().get(result.getFunctionName());
      if (functionRef == null) {
        throw new IllegalStateException("Unknown MCP function call: " + result.getFunctionName());
      }
      String assistantText = extractAssistantText(result.getArguments());
      String arguments = normalizeToolArguments(result.getArguments());
      String toolCallArguments = normalizeToolCallArguments(result.getArguments());
      GlobalMessageContext.reportToolStart(globalMessage);
      if (queue != null) {
        queue.add(ToolPrefix.getToolCallPrefix(functionRef.fullName()));
      }
      String observation = callMcpFunction(functionRef, arguments, globalMessage, clientMap);
      taskContext.append(new ModelMessage(ModelMessageRole.ASSISTANT.value(),
          new FunctionToolCallMessage(result.getToolCallId(), result.getFunctionName(),
              toolCallArguments, assistantText, result.getReasoningContent())),
          new ModelMessage(ModelMessageRole.TOOL.value(),
              new FunctionToolResultMessage(result.getToolCallId(), observation)),
          observation);
      finalAnswer = observation;
    }

    taskContext.prepare(system, registry.toolSpecs());
    cleanupResources(clientMap, chatId);
    String summary = summarizeFunctionConversation(question, productId, taskContext.observations(),
        finalAnswer);
    if (queue != null) {
      queue.add(summary);
      if (!mcpIsTool) {
        queue.add("[DONE]");
      }
    }
    return summary;
  }


  private FunctionResult callFunctionLlm(String question, List<ModelMessage> messages,
      List<FunctionToolSpec> toolSpecs, Map<String, Queue<String>> queueMap, String chatId,
      LLM llm, Queue<String> reasoningQueue, Consumer<String> speechText) {
    if (!speedUp) {
      return llm.functionChat(question, messages, toolSpecs, true);
    }
    lockMap.computeIfAbsent(chatId, k -> new ReentrantLock());
    conditionMap.computeIfAbsent(chatId, k -> lockMap.get(k).newCondition());
    functionDataMap.remove(chatId);
    Lock lock = lockMap.get(chatId);
    Condition condition = conditionMap.get(chatId);
    StringBuilder replyBuffer = new StringBuilder();

    llm.streamFunctionChat(question, messages, toolSpecs, true, new FunctionStreamHandler() {
      @Override
      public void onTextDelta(String text) {
        if (text == null || text.isEmpty()) {
          return;
        }
        replyBuffer.append(text);
        if (speechText != null) {
          speechText.accept(text);
        }
        Queue<String> queue = queueMap == null ? null : queueMap.get(chatId);
        if (queue != null) {
          if (reasoningQueue != null) {
            queue.add(text);
          } else if (!text.isBlank()) {
            queue.add(text.replace("\n", "").replace("\r", ""));
          }
        }
      }

      @Override
      public void onReasoningDelta(String reasoning) {
        if (reasoningQueue != null && reasoning != null && !reasoning.isEmpty()) {
          reasoningQueue.add(reasoning);
        }
      }


      @Override
      public void onDirectReplyComplete(String reply) {
        finish(FunctionResult.directReply(reply == null || reply.isBlank()
            ? replyBuffer.toString()
            : reply));
      }

      @Override
      public void onToolCall(String toolCallId, String functionName, String arguments,
          String reasoningContent) {
        FunctionResult result = FunctionResult.toolCall(toolCallId, functionName, arguments,
            reasoningContent);
        if (!replyBuffer.isEmpty()) {
          result = FunctionResult.toolCall(toolCallId, functionName,
              mergeAssistantText(arguments, replyBuffer.toString()), reasoningContent);
        }
        finish(result);
      }

      @Override
      public void onFailure(Throwable throwable) {
        log.error("MCP Agent function calling stream failed, chatId={}", chatId, throwable);
        if (!replyBuffer.isEmpty()) {
          finish(FunctionResult.directReply(replyBuffer.toString()));
          return;
        }
        finish(FunctionResult.error("function calling stream failed"));
      }

      @Override
      public void onUnsupported() {
        finish(FunctionResult.unsupported());
      }

      private void finish(FunctionResult result) {
        lock.lock();
        try {
          if (!functionDataMap.containsKey(chatId)) {
            functionDataMap.put(chatId, result);
            condition.signalAll();
          }
        } finally {
          lock.unlock();
        }
      }
    });

    lock.lock();
    try {
      while (!functionDataMap.containsKey(chatId)) {
        if (!condition.await(functionTimeoutSeconds, TimeUnit.SECONDS)) {
          functionDataMap.put(chatId, FunctionResult.error("function calling timeout"));
          break;
        }
      }
      return functionDataMap.get(chatId);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return FunctionResult.error("function calling interrupted");
    } finally {
      lock.unlock();
      functionDataMap.remove(chatId);
    }
  }

  private FunctionToolRegistry buildMcpFunctionToolRegistry(int productId, String chatId,
      Map<String, McpSyncClient> clientMap) {
    List<FunctionToolSpec> toolSpecs = new ArrayList<>();
    Map<String, McpFunctionRef> refMap = new LinkedHashMap<>();
    Set<String> usedNames = new HashSet<>();
    for (var entry : clientMap.entrySet()) {
      String serverKey = entry.getKey();
      McpSchema.ListToolsResult tools = entry.getValue().listTools();
      for (McpSchema.Tool tool : tools.tools()) {
        addMcpFunctionTool(toolSpecs, refMap, usedNames, serverKey, tool.name(),
            tool.description(), normalizeSchema(tool.inputSchema()));
      }
    }
    addWebsocketFunctionTools(toolSpecs, refMap, usedNames, McpWebsocket.DEVICE_SERVER_NAME,
        chatId);
    for (int endpointIndex = 1; endpointIndex <= mcpEndpointConfigService
        .getEndpointCount(); endpointIndex++) {
      addWebsocketFunctionTools(toolSpecs, refMap, usedNames,
          McpWebsocket.getEndpointServerName(endpointIndex),
          McpWebsocket.getEndpointChatId(productId, endpointIndex));
    }
    for (ProductSkillsEntity skill : productSkillsService.findAllByProductId(productId)) {
      addMcpFunctionTool(toolSpecs, refMap, usedNames, "skills", skill.getName(),
          skill.getDescription(), FunctionToolSpec.defaultStringArgsSchema());
    }
    addMcpFunctionTool(toolSpecs, refMap, usedNames, "skills", jsExecuteTool.getName(),
        jsExecuteTool.getDescription(), FunctionToolSpec.defaultStringArgsSchema());
    addMcpFunctionTool(toolSpecs, refMap, usedNames, "skills", workspaceTool.getName(),
        workspaceTool.getDescription(), FunctionToolSpec.defaultStringArgsSchema());
    if (sandboxService.isAvailable()) {
      // 沙箱工具挂在 skills 伪服务下, 供模型执行技能包内容
      addMcpFunctionTool(toolSpecs, refMap, usedNames, "skills", bashTool.getName(),
          bashTool.getDescription(), FunctionToolSpec.defaultStringArgsSchema());
      addMcpFunctionTool(toolSpecs, refMap, usedNames, "skills", editTool.getName(),
          editTool.getDescription(), FunctionToolSpec.defaultStringArgsSchema());
      addMcpFunctionTool(toolSpecs, refMap, usedNames, "skills", grepTool.getName(),
          grepTool.getDescription(), FunctionToolSpec.defaultStringArgsSchema());
      addMcpFunctionTool(toolSpecs, refMap, usedNames, "skills", imageTool.getName(),
          imageTool.getDescription(), FunctionToolSpec.defaultStringArgsSchema());
      if (markdownToPdfTool.isAvailable(productId)) {
        addMcpFunctionTool(toolSpecs, refMap, usedNames, "skills", markdownToPdfTool.getName(),
            markdownToPdfTool.getDescription(), FunctionToolSpec.defaultStringArgsSchema());
      }
    }
    return new FunctionToolRegistry(toolSpecs, refMap);
  }

  private void addWebsocketFunctionTools(List<FunctionToolSpec> toolSpecs,
      Map<String, McpFunctionRef> refMap, Set<String> usedNames, String serverName,
      String chatId) {
    for (Map<String, Object> tool : mcpWebsocket.getToolDescriptions(serverName, chatId)) {
      String toolName = Objects.toString(tool.get("name"), "");
      if (toolName.isBlank()) {
        continue;
      }
      addMcpFunctionTool(toolSpecs, refMap, usedNames, serverName, toolName,
          Objects.toString(tool.get("description"), ""),
          normalizeSchema(tool.get("inputSchema")));
    }
  }

  private void addMcpFunctionTool(List<FunctionToolSpec> toolSpecs,
      Map<String, McpFunctionRef> refMap, Set<String> usedNames, String serverKey,
      String toolName, String description, Map<String, Object> parameters) {
    String functionName = toFunctionName(serverKey, toolName, usedNames);
    McpFunctionRef functionRef = new McpFunctionRef(serverKey, toolName);
    refMap.put(functionName, functionRef);
    toolSpecs.add(new FunctionToolSpec(functionName,
        (description == null || description.isBlank() ? functionRef.fullName() : description),
        parameters == null || parameters.isEmpty()
            ? FunctionToolSpec.defaultStringArgsSchema()
            : parameters));
  }

  private Map<String, Object> normalizeSchema(Object inputSchema) {
    if (inputSchema instanceof McpSchema.JsonSchema jsonSchema) {
      Map<String, Object> schema = new LinkedHashMap<>();
      schema.put("type", jsonSchema.type() == null ? "object" : jsonSchema.type());
      schema.put("properties",
          jsonSchema.properties() == null ? Map.of() : jsonSchema.properties());
      if (jsonSchema.required() != null) {
        schema.put("required", jsonSchema.required());
      }
      if (jsonSchema.additionalProperties() != null) {
        schema.put("additionalProperties", jsonSchema.additionalProperties());
      }
      return schema;
    }
    if (inputSchema instanceof Map<?, ?> inputMap) {
      Map<String, Object> schema = new LinkedHashMap<>();
      inputMap.forEach((key, value) -> {
        if (key != null) {
          schema.put(String.valueOf(key), value);
        }
      });
      return schema;
    }
    if (inputSchema instanceof String schemaText && !schemaText.isBlank()) {
      try {
        JSONObject jsonObject = JSON.parseObject(schemaText);
        if (jsonObject != null && !jsonObject.isEmpty()) {
          Map<String, Object> schema = new LinkedHashMap<>();
          jsonObject.forEach(schema::put);
          return schema;
        }
      } catch (Exception ignored) {
        // Some websocket clients send display-only schema strings.
      }
    }
    return FunctionToolSpec.defaultStringArgsSchema();
  }

  private String toFunctionName(String serverKey, String toolName, Set<String> usedNames) {
    String raw = "mcp_" + serverKey + "_" + toolName;
    String normalized = raw.replaceAll("[^a-zA-Z0-9_]", "_");
    if (normalized.isBlank() || !Character.isLetter(normalized.charAt(0))) {
      normalized = "mcp_" + normalized;
    }
    if (normalized.length() > 58) {
      normalized = normalized.substring(0, 58);
    }
    String candidate = normalized;
    if (usedNames.contains(candidate)) {
      candidate = normalized + "_" + shortHash(serverKey + ":" + toolName);
    }
    int suffix = 1;
    while (usedNames.contains(candidate)) {
      candidate = normalized + "_" + shortHash(serverKey + ":" + toolName) + "_" + suffix++;
    }
    usedNames.add(candidate);
    return candidate;
  }

  private String shortHash(String value) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
      StringBuilder builder = new StringBuilder();
      for (int i = 0; i < 3; i++) {
        builder.append(String.format("%02x", bytes[i]));
      }
      return builder.toString();
    } catch (Exception e) {
      return Integer.toHexString(value.hashCode()).replace("-", "");
    }
  }

  private String normalizeToolArguments(String arguments) {
    if (arguments == null || arguments.isBlank()) {
      return "{}";
    }
    try {
      JSONObject object = JSON.parseObject(arguments);
      object.remove("_assistant_text");
      String args = object.getString("args");
      if (args != null && object.size() == 1) {
        return args;
      }
      return object.toJSONString();
    } catch (Exception ignored) {
      return arguments;
    }
  }

  private String normalizeToolCallArguments(String arguments) {
    if (arguments == null || arguments.isBlank()) {
      return "{}";
    }
    try {
      JSONObject object = JSON.parseObject(arguments);
      object.remove("_assistant_text");
      return object.toJSONString();
    } catch (Exception ignored) {
      JSONObject object = new JSONObject();
      object.put("args", arguments);
      return object.toJSONString();
    }
  }

  private String extractAssistantText(String arguments) {
    if (arguments == null || arguments.isBlank()) {
      return "";
    }
    try {
      JSONObject object = JSON.parseObject(arguments);
      return Objects.toString(object.getString("_assistant_text"), "");
    } catch (Exception ignored) {
      return "";
    }
  }

  private String mergeAssistantText(String arguments, String assistantText) {
    try {
      JSONObject object = arguments == null || arguments.isBlank()
          ? new JSONObject()
          : JSON.parseObject(arguments);
      object.put("_assistant_text", assistantText);
      return object.toJSONString();
    } catch (Exception e) {
      JSONObject object = new JSONObject();
      object.put("args", arguments == null ? "" : arguments);
      object.put("_assistant_text", assistantText);
      return object.toJSONString();
    }
  }

  private String callMcpFunction(McpFunctionRef functionRef, String args,
      Map<String, Object> globalMessage, Map<String, McpSyncClient> clientMap) {
    String chatId = (String) globalMessage.get("chatId");
    int productId = (int) globalMessage.get("productId");
    String serverKey = functionRef.serverKey();
    String toolName = functionRef.toolName();
    try {
      if (serverKey.equals(McpWebsocket.DEVICE_SERVER_NAME)) {
        return mcpWebsocket.sendToolCall(McpWebsocket.DEVICE_SERVER_NAME, chatId,
            toolName, args, XiaoZhiWebsocket.clients.get(chatId), productId);
      } else if (McpWebsocket.isEndpointServerName(serverKey)) {
        int endpointIndex = McpWebsocket.parseEndpointIndexFromServerName(serverKey);
        String endpointChatId = McpWebsocket.getEndpointChatId(productId, endpointIndex);
        return mcpWebsocket.sendToolCall(serverKey, endpointChatId, toolName, args,
            McpWebsocketEndpoint.clients.get(endpointChatId), productId);
      } else if (serverKey.equals("skills")) {
        if (toolName.equals(MarkdownToPdfTool.NAME)) {
          return markdownToPdfTool.run(args, globalMessage);
        }
        if (toolName.equals(workspaceTool.getName())) {
          return workspaceTool.run(args, globalMessage);
        }
        if (toolName.equals(jsExecuteTool.getName())) {
          return jsExecuteTool.run(args, globalMessage);
        }
        if (sandboxService.isAvailable() && toolName.equals(bashTool.getName())) {
          return bashTool.run(args, globalMessage);
        }
        if (sandboxService.isAvailable() && toolName.equals(editTool.getName())) {
          return editTool.run(args, globalMessage);
        }
        if (sandboxService.isAvailable() && toolName.equals(grepTool.getName())) {
          return grepTool.run(args, globalMessage);
        }
        if (sandboxService.isAvailable() && toolName.equals(imageTool.getName())) {
          return imageTool.run(args, globalMessage);
        }
        List<ProductSkillsEntity> skillsEntity =
            productSkillsService.findAllByProductIdAndName(productId, toolName);
        if (skillsEntity.isEmpty()) {
          return "Failed to invoke skill: unknown skill \"" + toolName + "\"";
        }
        return invokeSkill(skillsEntity.get(0), globalMessage);
      }
      McpSyncClient client = clientMap.get(serverKey);
      if (client == null) {
        return "Unknown server key: " + serverKey;
      }
      McpSchema.CallToolResult result =
          client.callTool(new McpSchema.CallToolRequest(toolName, args));
      return result.content().isEmpty() ? "" : result.content().get(0).toString();
    } catch (Exception e) {
      log.error("MCP function tool call failed: {}", functionRef.fullName(), e);
      return "Error calling tool, please try again";
    }
  }

  private String summarizeFunctionConversation(String question, int productId,
      List<String> toolObservations, String fallback) {
    String observations = joinToolObservations(toolObservations);
    if (observations.isBlank()) {
      return fallback == null || fallback.isBlank()
          ? "工具调用次数已达上限，但未获得有效工具结果，请缩小问题范围或提供更多细节后重试。"
          : fallback;
    }
    String summaryPrompt = """
        请根据以下工具返回结果，回答用户最初的问题。
        不要复述工具调用名称、函数名、参数或调用日志。
        如果工具结果不足以回答，请明确说明信息不足。

        用户问题：
        %s

        工具结果：
        %s
        """.formatted(question, observations);
    List<ModelMessage> summaryMessages = new ArrayList<>();
    summaryMessages.add(new ModelMessage(ModelMessageRole.SYSTEM.value(),
        "你是一个负责总结工具结果的助手，只能基于工具返回结果回答。"));
    summaryMessages.add(new ModelMessage(ModelMessageRole.USER.value(), summaryPrompt));
    try {
      return llmDiyUtility.getDiyLlm(productId, llmName, "10")
          .commonChat(summaryPrompt, summaryMessages, false);
    } catch (Exception e) {
      log.error("MCP Agent function calling summary failed", e);
      return fallback == null || fallback.isBlank()
          ? "工具调用次数已达上限，且总结工具结果失败，请重新提问或提供更多细节。"
          : fallback;
    }
  }

  private void addToolObservation(List<String> toolObservations, String observation) {
    if (toolObservations == null || observation == null || observation.isBlank()
        || hasFunctionCallTrace(observation)) {
      return;
    }
    toolObservations.add("工具返回结果 " + (toolObservations.size() + 1) + ":\n" + observation);
  }

  private String joinToolObservations(List<String> toolObservations) {
    if (toolObservations == null || toolObservations.isEmpty()) {
      return "";
    }
    return toolObservations.stream()
        .filter(Objects::nonNull)
        .filter(observation -> !observation.isBlank())
        .filter(observation -> !hasFunctionCallTrace(observation))
        .reduce((left, right) -> left + "\n\n" + right)
        .orElse("");
  }

  private boolean shouldSuppressDirectReply(String reply, List<String> toolObservations) {
    if (hasFunctionCallTrace(reply)) {
      return true;
    }
    return (toolObservations == null || toolObservations.isEmpty())
        && isProgressOnlyReply(reply);
  }

  private boolean isProgressOnlyReply(String content) {
    String text = content == null ? "" : content.strip().toLowerCase(Locale.ROOT);
    if (text.isBlank()) {
      return true;
    }
    return text.contains("function call");
  }

  private boolean hasFunctionCallTrace(String content) {
    String text = content == null ? "" : content.strip().toLowerCase(Locale.ROOT);
    return text.contains("called function ") && text.contains(" with arguments:");
  }

  private boolean hasRunningEndpoint(int productId) {
    for (int endpointIndex = 1; endpointIndex <= mcpEndpointConfigService
        .getEndpointCount(); endpointIndex++) {
      String serverName = McpWebsocket.getEndpointServerName(endpointIndex);
      String endpointChatId = McpWebsocket.getEndpointChatId(productId, endpointIndex);
      if (mcpWebsocket.isRunning(serverName, endpointChatId)) {
        return true;
      }
    }
    return false;
  }

  private void appendEndpointIntentions(StringBuilder builder, int productId) {
    for (int endpointIndex = 1; endpointIndex <= mcpEndpointConfigService
        .getEndpointCount(); endpointIndex++) {
      String serverName = McpWebsocket.getEndpointServerName(endpointIndex);
      String endpointChatId = McpWebsocket.getEndpointChatId(productId, endpointIndex);
      if (mcpWebsocket.isRunning(serverName, endpointChatId)) {
        builder.append(mcpWebsocket.getIntention(serverName, endpointChatId));
      }
    }
  }

  private String combineEndpointToolDescriptions(int productId) {
    StringBuilder builder = new StringBuilder();
    for (int endpointIndex = 1; endpointIndex <= mcpEndpointConfigService
        .getEndpointCount(); endpointIndex++) {
      String serverName = McpWebsocket.getEndpointServerName(endpointIndex);
      String endpointChatId = McpWebsocket.getEndpointChatId(productId, endpointIndex);
      if (mcpWebsocket.isRunning(serverName, endpointChatId)) {
        builder.append(mcpWebsocket.combineToolDescription(serverName, endpointChatId));
      }
    }
    return builder.toString();
  }

  /** Persistent workspace tools remain available even when the sandbox is disabled. */
  private String workspaceToolDescription() {
    return "Tool: skills:" + workspaceTool.getName() + "\n  Description: "
        + workspaceTool.getDescription() + "\n  Input Schema: args:string\n\n";
  }

  private String markdownPdfToolDescription(int productId) {
    if (!sandboxService.isAvailable() || !markdownToPdfTool.isAvailable(productId)) {
      return "";
    }
    return "Tool: skills:" + markdownToPdfTool.getName() + "\n  Description: "
        + markdownToPdfTool.getDescription() + "\n  Input Schema: args:string\n\n";
  }

  /** 沙箱可用时, 在 ReAct 描述中追加沙箱工具(挂在 skills 伪服务下). */
  private String sandboxToolDescription() {
    if (!sandboxService.isAvailable()) {
      return "";
    }
    StringBuilder builder = new StringBuilder();
    builder.append("Tool: ").append("skills").append(":").append(bashTool.getName()).append("\n");
    builder.append("  Description: ").append(bashTool.getDescription()).append("\n");
    builder.append("  Input Schema: ").append("args:string").append("\n");
    builder.append("\n");
    builder.append("Tool: ").append("skills").append(":").append(editTool.getName()).append("\n");
    builder.append("  Description: ").append(editTool.getDescription()).append("\n");
    builder.append("  Input Schema: ").append("args:string").append("\n");
    builder.append("\n");
    builder.append("Tool: skills:").append(grepTool.getName()).append("\n");
    builder.append("  Description: ").append(grepTool.getDescription()).append("\n");
    builder.append("  Input Schema: args:string\n\n");
    builder.append("Tool: skills:").append(imageTool.getName()).append("\n");
    builder.append("  Description: ").append(imageTool.getDescription()).append("\n");
    builder.append("  Input Schema: args:string\n\n");
    return builder.toString();
  }

  /**
   * 触发技能: md 技能直接返回内容; zip 技能懒加载解压进当前会话沙箱后返回执行指引.
   *
   * <p>
   * 覆盖文字调试 / 微信聊天 / 语音定时任务三条链路(均经 Router 进入 McpAgent), chatId 隔离各自的沙箱实例。
   */
  private String invokeSkill(ProductSkillsEntity skill, Map<String, Object> globalMessage) {
    String filePath = skill.getFilePath();
    try {
      if (filePath == null || !filePath.endsWith(".zip")) {
        return productSkillsService.readSkillMarkdown(filePath);
      }
      // 每个 Skill 解压到独立子目录, 避免不同 ZIP 内的同名文件互相覆盖
      String skillDirName = sanitizeSkillDirName(skill.getName());
      if (skillDirName == null) {
        // 中文名清洗后为空时退回 zip 文件名(去扩展名), 保证解压不被跳过
        String base = filePath.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1);
        int dot = base.lastIndexOf('.');
        skillDirName = sanitizeSkillDirName(dot > 0 ? base.substring(0, dot) : base);
      }
      if (skillDirName == null) {
        return "Error: skill \"" + skill.getName()
            + "\" has an invalid name, only letters, digits, '-', '_' and '.' are allowed "
            + "for zip skills";
      }
      String chatId = SandboxService.resolveChatId(globalMessage);
      if (!sandboxService.isAvailable()) {
        return "Error: zip skill packages require the sandbox. "
            + "Enable the sandbox service (ai.sandbox.enabled) to use this skill.";
      }
      String skillDir = SandboxService.WORKSPACE_DIR + "/skills/" + skillDirName;
      SandboxResult listing = sandboxService.prepareSkill(chatId, filePath, skillDir,
          () -> productSkillsService.readSkillFileBytes(filePath));
      if (!listing.ok()) {
        return "Error: failed to prepare skill \"" + skill.getName()
            + "\" in the sandbox: " + listing.summary();
      }
      return "Skill \"" + skill.getName() + "\" extracted into the sandbox at "
          + skillDir + ". Use the bashTool to run shell commands and "
          + "editTool to read/edit files, grepTool to search code, and imageTool to visually inspect images inside the sandbox working directory "
          + SandboxService.WORKSPACE_DIR + ".\nDirectory layout:\n" + listing.summary()
          + "\nSkill instructions (SKILL.md):\n" + productSkillsService.readSkillMarkdown(filePath);
    } catch (IOException e) {
      log.error("invokeSkill failed: {}", e.getMessage());
      return "Error: failed to read skill \"" + skill.getName() + "\": " + e.getMessage();
    }
  }

  /**
   * 清洗技能名为可安全用作沙箱内解压子目录名的形式: 保留 Unicode 字母/数字(含中文)及 '-'/'_'/'.', 去除引号/斜杠/控制字符等会破坏 shell
   * 单引号拼接或造成路径穿越的字符; 清洗后为空或为 "."/".." 时返回 null.
   */
  private String sanitizeSkillDirName(String name) {
    if (name == null) {
      return null;
    }
    StringBuilder sb = new StringBuilder();
    name.codePoints().forEach(cp -> {
      if (Character.isLetterOrDigit(cp) || cp == '-' || cp == '_' || cp == '.') {
        sb.appendCodePoint(cp);
      }
    });
    String cleaned = sb.toString().trim();
    if (cleaned.isEmpty() || cleaned.equals(".") || cleaned.equals("..")) {
      return null;
    }
    return cleaned;
  }

  private record FunctionToolRegistry(List<FunctionToolSpec> toolSpecs,
      Map<String, McpFunctionRef> refMap) {}

  private record McpFunctionRef(String serverKey, String toolName) {
    private String fullName() {
      return serverKey + ":" + toolName;
    }
  }
}
