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
package top.rslly.iot.utility.ai.tools;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.quartz.CronExpression;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import top.rslly.iot.models.TimeScheduleEntity;
import top.rslly.iot.models.ScheduleTaskMode;
import top.rslly.iot.services.agent.TimeScheduleService.ScheduleRecipients;
import top.rslly.iot.services.agent.TimeScheduleServiceImpl;
import top.rslly.iot.services.rodak.RodakConversation;
import top.rslly.iot.services.rodak.RodakInboxService;
import top.rslly.iot.utility.QuartzCronDateUtils;
import top.rslly.iot.utility.QuartzManager;
import top.rslly.iot.utility.ai.IcAiException;
import top.rslly.iot.utility.ai.GlobalMessageContext;
import top.rslly.iot.utility.ai.LlmDiyUtility;
import top.rslly.iot.utility.ai.ModelMessage;
import top.rslly.iot.utility.ai.ModelMessageRole;
import top.rslly.iot.utility.ai.llm.LLM;
import top.rslly.iot.utility.ai.promptTemplate.StringUtils;
import top.rslly.iot.utility.ai.prompts.ScheduleToolPrompt;
import top.rslly.iot.utility.ai.toolAgent.AgentEventSourceListener;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.smartVoice.rodak.RodakVoiceRuntime;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

@Component
@Data
@Slf4j
public class ScheduleTool implements BaseTool<String> {
  @Autowired
  private ScheduleToolPrompt scheduleToolPrompt;
  @Autowired
  private LlmDiyUtility llmDiyUtility;
  @Value("${ai.scheduleTool-llm}")
  private String llmName;
  @Value("${ai.scheduleTool-llm-speed:true}")
  private boolean speedUp;
  private String name = "scheduleTool";
  private String description = """
      Set, query or cancel reminder, command execution or to-do schedules.
      Args: User's schedule management needs.(str)
      """;
  @Autowired
  private TimeScheduleServiceImpl timeScheduleService;
  @Autowired
  private ObjectProvider<RodakVoiceRuntime> rodakVoice;
  @Autowired
  private RodakInboxService rodakInbox;
  // 添加锁和条件变量映射
  private final Map<String, Lock> lockMap = new ConcurrentHashMap<>();
  private final Map<String, Condition> conditionMap = new ConcurrentHashMap<>();
  private final Map<String, String> dataMap = new ConcurrentHashMap<>();

  @Override
  public String run(String question) {
    return null;
  }

  @Override
  public String run(String question, Map<String, Object> globalMessage) {
    int productId = (int) globalMessage.get("productId");
    String openid = (String) globalMessage.get("openId");
    String chatId = (String) globalMessage.get("chatId");
    String appid = (String) globalMessage.get("microappid");
    var runtime = chatId == null ? null : rodakVoice.getIfAvailable();
    var device = runtime == null ? null : runtime.deviceForTurn(chatId);
    if (device != null) {
      if (device.productId() != productId
          || !rodakInbox.isRecipient(device.id(), productId, device.version())) {
        return "当前设备无法接收定时任务通知。";
      }
      appid = RodakConversation.scheduleAppId(device.version());
      openid = device.id();
    }
    Map<String, Queue<String>> queueMap =
        (Map<String, Queue<String>>) globalMessage.get("queueMap");
    var queue = queueMap.get(chatId);
    List<ModelMessage> messages = new ArrayList<>();
    boolean mcpIsTool = false;
    if (globalMessage.containsKey("mcpIsTool"))
      mcpIsTool = (boolean) globalMessage.get("mcpIsTool");

    // 只有在speedUp模式下才初始化锁和条件变量
    if (speedUp && !mcpIsTool) {
      lockMap.putIfAbsent(chatId, new ReentrantLock());
      conditionMap.putIfAbsent(chatId, lockMap.get(chatId).newCondition());
    }
    if (!mcpIsTool)
      GlobalMessageContext.reportToolStart(globalMessage);
    if (queue != null && !mcpIsTool) {
      queue.add(ToolPrefix.getToolCallPrefix(name));
    }

    ModelMessage systemMessage =
        new ModelMessage(ModelMessageRole.SYSTEM.value(),
            scheduleToolPrompt.getScheduleTool(appid, openid, productId));
    ModelMessage userMessage = new ModelMessage(ModelMessageRole.USER.value(), question);
    messages.add(systemMessage);
    messages.add(userMessage);

    String answer;
    try {
      var finalObj = callLLMForThought(question, messages, chatId, mcpIsTool, productId,
          GlobalMessageContext.reasoningQueue(globalMessage));
      answer = finalObj == null ? "小主人抱歉哦，服务器现在繁忙。"
          : processTasks(finalObj.getJSONObject("action"), openid, appid, chatId, productId);
    } catch (Exception e) {
      log.info("定时任务处理失败: {}", e.getMessage());
      answer = "定时任务处理失败，请检查任务名称和时间。一次性任务至少需要提前20秒设置。";
    } finally {
      cleanupResources(chatId);
    }
    if (queue != null && !mcpIsTool) {
      queue.add(answer);
      queue.add("[DONE]");
    }
    return answer;
  }

  /**
   * 调用LLM获取thought，支持流式和非流式
   */
  private JSONObject callLLMForThought(String question, List<ModelMessage> messages,
      String chatId, Boolean mcpIsTool, int productId,
      Queue<String> reasoningQueue) {
    LLM llm = llmDiyUtility.getDiyLlm(productId, llmName, "8");
    if (speedUp && !mcpIsTool) {
      // 使用流式调用，实时获取thought内容
      dataMap.remove(chatId);

      try {
        // 模型可能在校验公众号绑定前就生成成功回复，执行完任务后再统一发送。
        llm.streamJsonChat(question, messages, true,
            new AgentEventSourceListener(Map.of(), chatId, this, "answer", false,
                reasoningQueue));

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
          return JSON.parseObject(data.replace("```json", "")
              .replace("```JSON", "").replace("```", ""));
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
   * 清理资源（锁、条件变量等）
   */
  private void cleanupResources(String chatId) {
    dataMap.remove(chatId);
    conditionMap.remove(chatId);
    lockMap.remove(chatId);
  }

  private String processTasks(JSONObject action, String openid, String appid, String chatId,
      int productId) throws IcAiException, ParseException {
    JSONArray tasks = action.getJSONArray("taskParameters");
    String answer = action.getString("answer");
    if (StringUtils.isEmpty(answer)) {
      throw new IcAiException("missing schedule answer");
    }
    boolean direct = StringUtils.isNotEmpty(appid) && StringUtils.isNotEmpty(openid);
    ScheduleRecipients recipients = null;
    for (int i = 0; i < tasks.size(); i++) {
      var task = tasks.getJSONObject(i);
      if (!"200".equals(task.getString("code"))) {
        throw new IcAiException("llm response error");
      }
      String type = task.getString("taskType");
      if ("query".equals(type)) {
        continue;
      }
      if (!"set".equals(type) && !"cancel".equals(type)) {
        throw new IcAiException("invalid schedule task type");
      }
      if (recipients == null) {
        recipients = direct ? new ScheduleRecipients(appid, List.of(openid), ResultCode.SUCCESS)
            : timeScheduleService.getWxScheduleRecipients(productId);
        if (recipients.status() != ResultCode.SUCCESS) {
          return recipients.status().getMessage();
        }
      }
      if ("cancel".equals(type)) {
        boolean cancelled = false;
        for (String recipient : recipients.openids()) {
          cancelled |= timeScheduleService.cancelSchedule(recipients.appid(), recipient,
              task.getString("task_name"), direct ? null : productId);
        }
        if (!cancelled) {
          return "没有找到可取消的同名定时任务。";
        }
        continue;
      }
      for (String recipient : recipients.openids()) {
        createScheduleTask(task, recipient, recipients.appid(), chatId, productId);
      }
    }
    return answer;
  }

  private void createScheduleTask(JSONObject jsonObject, String openid, String appid,
      String chatId, int productId) throws IcAiException, ParseException {
    String groupName = appid + ":" + openid;
    SimpleDateFormat formatter = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
    String repeat = jsonObject.getString("repeat");
    String taskName = jsonObject.getString("task_name");
    String exec = jsonObject.getString("exec");
    String execCommand = jsonObject.getString("exec_command");
    String cron;
    String timeStr = jsonObject.getString("time");
    if ("true".equals(repeat)) {
      cron = jsonObject.getString("cron");
    } else {
      var time = formatter.parse(timeStr);
      if (time.before(new java.util.Date()))
        throw new IcAiException("time is before now");
      if (time.getTime() - new java.util.Date().getTime() < 20 * 1000)
        throw new IcAiException("time is too near");
      cron = QuartzCronDateUtils.getCron(time);
    }
    Boolean legacyExec = "true".equals(exec) ? Boolean.TRUE
        : "false".equals(exec) ? Boolean.FALSE : null;
    var mode = ScheduleTaskMode.resolve(jsonObject.getString("taskMode"), legacyExec);
    if (mode == null || taskName == null || taskName.isBlank() || taskName.length() > 255
        || mode == ScheduleTaskMode.EXECUTE && (execCommand == null || execCommand.isBlank())) {
      throw new IcAiException("invalid schedule task");
    }
    if (!isValidCronExpression(cron)) {
      throw new IcAiException("cron error");
    }
    // String uuid = UUID.randomUUID().toString();
    if (timeScheduleService.findAllByAppidAndOpenidAndTaskName(appid, openid, taskName)
        .isEmpty()) {
      TimeScheduleEntity timeScheduleEntity = new TimeScheduleEntity();
      timeScheduleEntity.setOpenid(openid);
      timeScheduleEntity.setTaskName(taskName);
      timeScheduleEntity.setCron(cron);
      timeScheduleEntity.setAppid(appid);
      timeScheduleEntity.setProductId(productId);
      timeScheduleEntity.setExec(mode.value());
      if (mode != ScheduleTaskMode.EXECUTE) {
        execCommand = "";
      }
      if (execCommand.length() > 254) {
        execCommand = execCommand.substring(0, 254);
      }
      timeScheduleEntity.setExecCommand(execCommand);
      if (RodakConversation.isNativeTodo(timeScheduleEntity)) {
        if (!timeScheduleService.createRodakTodo(timeScheduleEntity)) {
          throw new IcAiException("unable to create Rodak todo");
        }
        return;
      }
      timeScheduleService.insert(timeScheduleEntity);
      String jobChatId = RodakConversation.isRodakSchedule(appid)
          ? RodakConversation.scheduleChatId(appid, openid, productId)
          : chatId;
      QuartzManager.addJob(taskName, groupName, taskName, groupName, RemindJob.class, cron,
          openid, appid, mode.value(), jobChatId, productId, execCommand);
    } else
      throw new IcAiException("task name is duplicate");
    log.info("obj:{}", jsonObject);
    log.info("time cron{}", cron);
  }

  private boolean isValidCronExpression(String cron) {
    try {
      return CronExpression.isValidExpression(cron);
    } catch (Exception e) {
      return false;
    }
  }
}
