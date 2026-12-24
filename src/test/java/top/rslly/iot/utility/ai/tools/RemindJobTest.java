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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.alibaba.fastjson.JSON;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.quartz.JobBuilder;
import org.quartz.JobExecutionContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.models.TimeScheduleEntity;
import top.rslly.iot.services.agent.TimeScheduleServiceImpl;
import top.rslly.iot.services.rodak.RodakConversation;
import top.rslly.iot.services.rodak.RodakInboxService;
import top.rslly.iot.services.rodak.RodakTodoScheduler;
import top.rslly.iot.services.rodak.RodakPairingService.Identity;
import top.rslly.iot.utility.QuartzInit;
import top.rslly.iot.utility.QuartzManager;
import top.rslly.iot.utility.SpringBeanUtils;
import top.rslly.iot.utility.ai.LlmDiyUtility;
import top.rslly.iot.utility.ai.chain.Router;
import top.rslly.iot.utility.ai.llm.LLM;
import top.rslly.iot.utility.ai.prompts.ScheduleToolPrompt;
import top.rslly.iot.utility.smartVoice.rodak.RodakVoiceRuntime;
import top.rslly.iot.utility.wx.DealWx;

class RemindJobTest {
  private static final int PRODUCT = 7;
  private static final long BINDING = 8;
  private static final String DEVICE = "f31db83b-2c67-347c-89b2-733dafd8bc3c";
  private static final String APP = RodakConversation.scheduleAppId(BINDING);
  private static final String TASK = "阳台浇水";
  private static final String COMMAND = "查看湿度";
  private static final String CHAT = RodakConversation.chatId(PRODUCT, DEVICE, BINDING);
  private static final Instant FIRE = Instant.parse("2026-11-29T10:30:00Z");

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void voiceScheduleUsesTheAuthenticatedDeviceWithoutWechatRecipients(boolean todo)
      throws Exception {
    var schedules = mock(TimeScheduleServiceImpl.class);
    var voice = mock(RodakVoiceRuntime.class);
    var provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(voice);
    when(voice.deviceForTurn("stream-1")).thenReturn(new Identity(DEVICE, "aa:bb:cc:dd:ee:ff",
        PRODUCT, BINDING, Instant.now().plusSeconds(60)));
    var inbox = mock(RodakInboxService.class);
    when(inbox.isRecipient(DEVICE, PRODUCT, BINDING)).thenReturn(true);
    when(schedules.createRodakTodo(any())).thenReturn(true);
    var prompt = mock(ScheduleToolPrompt.class);
    when(prompt.getScheduleTool(APP, DEVICE, PRODUCT)).thenReturn("Device schedules");
    var llm = mock(LLM.class);
    var llmFactory = mock(LlmDiyUtility.class);
    when(llmFactory.getDiyLlm(eq(PRODUCT), any(), eq("8"))).thenReturn(llm);
    String cron = "0 30 18 * * ?";
    String type = todo ? "\"taskMode\":\"todo\"" : "\"exec\":\"false\"";
    when(llm.jsonChat(anyString(), anyList(), eq(true))).thenReturn(JSON.parseObject("""
        {"action":{"answer":"已设置","taskParameters":[
          {"code":200,"task_name":"阳台浇水","taskType":"set","repeat":"true",
           "cron":"0 30 18 * * ?",%s,"exec_command":""}
        ]}}
        """.formatted(type)));
    var tool = new ScheduleTool();
    ReflectionTestUtils.setField(tool, "rodakVoice", provider);
    ReflectionTestUtils.setField(tool, "rodakInbox", inbox);
    ReflectionTestUtils.setField(tool, "timeScheduleService", schedules);
    ReflectionTestUtils.setField(tool, "scheduleToolPrompt", prompt);
    ReflectionTestUtils.setField(tool, "llmDiyUtility", llmFactory);
    try (var quartz = mockStatic(QuartzManager.class)) {
      assertEquals("已设置", tool.run("每天六点半提醒我给阳台浇水",
          Map.of("productId", PRODUCT, "chatId", "stream-1", "queueMap", Map.of())));
      verify(prompt).getScheduleTool(APP, DEVICE, PRODUCT);
      String group = APP + ":" + DEVICE;
      if (todo) {
        quartz.verifyNoInteractions();
      } else {
        quartz.verify(() -> QuartzManager.addJob(TASK, group, TASK, group, RemindJob.class,
            cron, DEVICE, APP, "remind", CHAT, PRODUCT, ""));
      }
    }
    var row = ArgumentCaptor.forClass(TimeScheduleEntity.class);
    if (todo) {
      verify(schedules).createRodakTodo(row.capture());
    } else {
      verify(schedules).insert(row.capture());
    }
    assertEquals(APP, row.getValue().getAppid());
    assertEquals(DEVICE, row.getValue().getOpenid());
    assertEquals(PRODUCT, row.getValue().getProductId());
  }

  @Test
  void rodakNoticeUsesTheStoredBindingAndSameIdForTheSameFireTime() {
    var inbox = mock(RodakInboxService.class);
    when(inbox.isRecipient(DEVICE, PRODUCT, BINDING)).thenReturn(true);
    var context = execution(DEVICE, APP, "false", CHAT);
    try (var beans = mockStatic(SpringBeanUtils.class)) {
      beans.when(() -> SpringBeanUtils.getBean(RodakInboxService.class)).thenReturn(inbox);
      var job = new RemindJob();
      job.execute(context);
      job.execute(context);
    }
    var ids = ArgumentCaptor.forClass(String.class);
    verify(inbox, times(2)).deliver(eq(DEVICE), eq(PRODUCT), eq(BINDING), ids.capture(),
        eq(TASK), eq(TASK + "提醒时间到了！！！"), eq(FIRE));
    assertEquals(ids.getAllValues().getFirst(), ids.getAllValues().getLast());
  }

  @Test
  void rodakExecutionUsesTheConversationAndSkipsRevokedRecipients() {
    var inbox = mock(RodakInboxService.class);
    var router = mock(Router.class);
    when(inbox.isRecipient(DEVICE, PRODUCT, BINDING)).thenReturn(true, false);
    when(router.response(eq(COMMAND), eq(COMMAND), anyString(), eq(CHAT), eq(PRODUCT)))
        .thenReturn("湿度 45%");
    var execution = execution(DEVICE, APP, "true", CHAT);
    try (var beans = mockStatic(SpringBeanUtils.class)) {
      beans.when(() -> SpringBeanUtils.getBean(RodakInboxService.class)).thenReturn(inbox);
      beans.when(() -> SpringBeanUtils.getBean("router", Router.class)).thenReturn(router);
      var job = new RemindJob();
      job.execute(execution);
      job.execute(execution);
    }
    verify(router).response(eq(COMMAND), eq(COMMAND), startsWith("rodak-schedule:"), eq(CHAT),
        eq(PRODUCT));
    verify(inbox).deliver(eq(DEVICE), eq(PRODUCT), eq(BINDING), anyString(), eq(TASK),
        eq("湿度 45%"), eq(FIRE));
  }

  @ParameterizedTest
  @ValueSource(strings = {"false", "todo"})
  void wechatTasksUseTheExistingRecipientAndChannel(String mode) throws Exception {
    var wechat = mock(DealWx.class);
    try (var beans = mockStatic(SpringBeanUtils.class)) {
      beans.when(() -> SpringBeanUtils.getBean("dealWx", DealWx.class)).thenReturn(wechat);
      new RemindJob().execute(execution("wx-user", "wxapp", mode, "wxappwx-user"));
      beans.verify(() -> SpringBeanUtils.getBean(RodakInboxService.class), never());
    }
    verify(wechat).sendContent("wx-user", TASK + "提醒时间到了！！！", "wxapp");
  }

  @Test
  void restartReconstructsTheRodakConversationFromTheStoredRecipient() throws Exception {
    var row = new TimeScheduleEntity();
    row.setAppid(APP);
    row.setOpenid(DEVICE);
    row.setProductId(PRODUCT);
    row.setTaskName(TASK);
    row.setExec("true");
    row.setExecCommand(COMMAND);
    row.setCron("0 30 18 * * ?");
    var schedules = mock(TimeScheduleServiceImpl.class);
    when(schedules.findAll()).thenReturn(List.of(row));
    var init = new QuartzInit();
    ReflectionTestUtils.setField(init, "timeScheduleService", schedules);
    var todos = mock(RodakTodoScheduler.class);
    ReflectionTestUtils.setField(init, "rodakTodoScheduler", todos);
    try (var quartz = mockStatic(QuartzManager.class)) {
      init.run();
      String group = APP + ":" + DEVICE;
      quartz.verify(() -> QuartzManager.addJob(TASK, group, TASK, group, RemindJob.class,
          row.getCron(), DEVICE, APP, "true", CHAT, PRODUCT, COMMAND));
    }
    verify(todos).restore();
  }

  private static JobExecutionContext execution(String recipient, String app, String exec,
      String chatId) {
    var job = JobBuilder.newJob(RemindJob.class).withIdentity(TASK, app + ":" + recipient)
        .usingJobData("data1", recipient).usingJobData("data2", app)
        .usingJobData("data3", exec).usingJobData("data4", chatId)
        .usingJobData("data5", PRODUCT).usingJobData("data6", COMMAND).build();
    var context = mock(JobExecutionContext.class);
    when(context.getJobDetail()).thenReturn(job);
    when(context.getScheduledFireTime()).thenReturn(Date.from(FIRE));
    return context;
  }
}
