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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.alibaba.fastjson.JSON;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import okhttp3.sse.EventSourceListener;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.models.TimeScheduleEntity;
import top.rslly.iot.services.agent.TimeScheduleService.ScheduleRecipients;
import top.rslly.iot.services.agent.TimeScheduleServiceImpl;
import top.rslly.iot.utility.QuartzManager;
import top.rslly.iot.utility.ai.DescriptionUtil;
import top.rslly.iot.utility.ai.LlmDiyUtility;
import top.rslly.iot.utility.ai.ModelMessage;
import top.rslly.iot.utility.ai.llm.LLM;
import top.rslly.iot.utility.ai.prompts.ScheduleToolPrompt;
import top.rslly.iot.utility.result.ResultCode;

class ScheduleToolTest {
  private final TimeScheduleServiceImpl schedules = mock(TimeScheduleServiceImpl.class);
  private final ScheduleToolPrompt prompt = new ScheduleToolPrompt();
  private final ScheduleTool tool = new ScheduleTool();
  private final LLM llm = mock(LLM.class);
  private static final String SET_TASK = """
      {"action":{"answer":"已设置","taskParameters":[
        {"code":"200","taskType":"set","task_name":"浇水","taskMode":"remind",
         "repeat":true,"cron":"0 30 8 * * ?"}]}}
      """;

  @BeforeEach
  void setUp() {
    var description = new DescriptionUtil();
    ReflectionTestUtils.setField(description, "timeScheduleService", schedules);
    ReflectionTestUtils.setField(prompt, "descriptionUtil", description);
    var factory = mock(LlmDiyUtility.class);
    when(factory.getDiyLlm(eq(7), any(), eq("8"))).thenReturn(llm);
    tool.setRodakVoice(mock(ObjectProvider.class));
    tool.setScheduleToolPrompt(prompt);
    tool.setLlmDiyUtility(factory);
    tool.setTimeScheduleService(schedules);
  }

  @Test
  void queryWithoutWechatUsesProductSchedulesAndNeedsNoActiveRecipient() {
    when(schedules.findAllByProductId(7)).thenReturn(List.of(task("0 30 8 * * ?", "true")));
    when(llm.jsonChat(anyString(), anyList(), eq(true))).thenReturn(JSON.parseObject("""
        {"action":{"answer":"早上八点半浇水","taskParameters":[{"code":200,"taskType":"query"}]}}
        """));

    assertEquals("早上八点半浇水", tool.run("有哪些定时任务",
        Map.of("productId", 7, "chatId", "chat", "queueMap", Map.of())));
    ArgumentCaptor<List<ModelMessage>> messages = ArgumentCaptor.captor();
    verify(llm).jsonChat(anyString(), messages.capture(), eq(true));
    String system = (String) messages.getValue().getFirst().getContent();
    assertTrue(system.contains("浇水"));
    assertTrue(system.contains("0 30 8 * * ?"));
    assertTrue(system.contains("\"taskMode\":\"execute\""));
    verify(schedules).findAllByProductId(7);
    verifyNoMoreInteractions(schedules);
  }

  @ParameterizedTest
  @EnumSource(value = ResultCode.class,
      names = {"SCHEDULE_WECHAT_NOT_BOUND", "SCHEDULE_PRODUCT_NOT_ACTIVE"})
  void streamReportsBindingFailureWithoutSpeakingPrematureSuccess(ResultCode status) {
    when(schedules.getWxScheduleRecipients(7))
        .thenReturn(new ScheduleRecipients("official", List.of(), status));
    var queue = new ArrayDeque<String>();
    tool.setSpeedUp(true);
    doAnswer(call -> {
      EventSourceListener listener = call.getArgument(3);
      var delta = Map.of("delta", Map.of("content", SET_TASK));
      listener.onEvent(null, null, null, JSON.toJSONString(Map.of("choices", List.of(delta))));
      assertEquals(List.of(ToolPrefix.getToolCallPrefix("scheduleTool")), List.copyOf(queue));
      listener.onEvent(null, null, null, "[DONE]");
      return null;
    }).when(llm).streamJsonChat(anyString(), anyList(), eq(true), any());

    var answer = tool.run("每天八点半提醒我浇水", Map.of("productId", 7, "chatId", "chat",
        "microappid", " ", "openId", "", "queueMap", Map.of("chat", queue)));
    assertEquals(status.getMessage(), answer);
    assertEquals(List.of(ToolPrefix.getToolCallPrefix("scheduleTool"), answer, "[DONE]"),
        List.copyOf(queue));
    verify(schedules, never()).insert(any());
  }

  @Test
  void productScheduleTargetsSelectedWechatRecipients() {
    when(schedules.getWxScheduleRecipients(7)).thenReturn(
        new ScheduleRecipients("official", List.of("single", "active"), ResultCode.SUCCESS));
    when(llm.jsonChat(anyString(), anyList(), eq(true))).thenReturn(JSON.parseObject(SET_TASK));
    try (var quartz = mockStatic(QuartzManager.class)) {
      assertEquals("已设置", tool.run("每天八点半提醒我浇水",
          Map.of("productId", 7, "chatId", "chat", "queueMap", Map.of())));
      var rows = ArgumentCaptor.forClass(TimeScheduleEntity.class);
      verify(schedules, times(2)).insert(rows.capture());
      assertEquals(List.of("single", "active"),
          rows.getAllValues().stream().map(TimeScheduleEntity::getOpenid).toList());
      assertTrue(rows.getAllValues().stream().allMatch(row -> "official".equals(row.getAppid())));
    }
  }

  @Test
  void productCancellationChecksAllRecipientsWithinTheCurrentProduct() {
    when(schedules.getWxScheduleRecipients(7)).thenReturn(
        new ScheduleRecipients("official", List.of("single", "active"), ResultCode.SUCCESS));
    when(schedules.cancelSchedule("official", "single", "浇水", 7)).thenReturn(true);
    when(llm.jsonChat(anyString(), anyList(), eq(true))).thenReturn(JSON.parseObject("""
        {"action":{"answer":"已取消","taskParameters":[
          {"code":200,"taskType":"cancel","task_name":"浇水"}]}}
        """));
    assertEquals("已取消", tool.run("取消浇水",
        Map.of("productId", 7, "chatId", "chat", "queueMap", Map.of())));
    verify(schedules).cancelSchedule("official", "active", "浇水", 7);
  }

  @ParameterizedTest
  @CsvSource({",user", "app,", "'',user", "app,'   '"})
  void incompleteRecipientUsesProduct(String appid, String openid) {
    String system = prompt.getScheduleTool(appid, openid, 7);
    assertTrue(system.stripTrailing().endsWith("Arranged reminder tasks:{}"));
    verify(schedules).findAllByProductId(7);
    verifyNoMoreInteractions(schedules);
  }

  @Test
  void emptyRecipientResultDoesNotExpandToProduct() {
    String system = prompt.getScheduleTool("app", "user", 7);
    assertTrue(system.stripTrailing().endsWith("Arranged reminder tasks:{}"));
    verify(schedules).findAllByAppidAndOpenid("app", "user");
    verifyNoMoreInteractions(schedules);
  }

  @Test
  void productKeepsDistinctSchedulesWithTheSameName() {
    when(schedules.findAllByProductId(7)).thenReturn(List.of(
        task("0 30 8 * * ?", "remind"), task("0 30 8 * * ?", "false"),
        task("0 30 9 * * ?", "remind"), task("0 30 9 * * ?", "todo")));
    String system = prompt.getScheduleTool(null, null, 7);
    String marker = "Arranged reminder tasks:";
    var tasks = JSON.parseObject(system.substring(system.lastIndexOf(marker) + marker.length()))
        .getJSONArray("浇水");
    assertEquals(3, tasks.size());
    assertEquals("0 30 8 * * ?", tasks.getJSONObject(0).getString("cron"));
    assertEquals("0 30 9 * * ?", tasks.getJSONObject(1).getString("cron"));
    assertEquals("todo", tasks.getJSONObject(2).getString("taskMode"));
  }

  private TimeScheduleEntity task(String cron, String mode) {
    var row = new TimeScheduleEntity();
    row.setTaskName("浇水");
    row.setCron(cron);
    row.setExec(mode);
    return row;
  }
}
