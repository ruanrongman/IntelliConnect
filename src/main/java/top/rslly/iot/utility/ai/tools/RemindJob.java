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

import lombok.extern.slf4j.Slf4j;
import org.quartz.Job;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import top.rslly.iot.models.ScheduleTaskMode;
import top.rslly.iot.services.rodak.RodakConversation;
import top.rslly.iot.services.rodak.RodakInboxService;
import top.rslly.iot.utility.SpringBeanUtils;
import top.rslly.iot.utility.ai.chain.Router;
import top.rslly.iot.utility.wx.DealWx;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

@Slf4j
public class RemindJob implements Job {

  @Override
  public void execute(JobExecutionContext jobExecutionContext) {
    JobDataMap jobDataMap = jobExecutionContext.getJobDetail().getJobDataMap();
    String jobName = jobExecutionContext.getJobDetail().getKey().getName();
    log.info("task name: {}", jobName);

    // 添加 null 检查
    Object data1 = jobDataMap.get("data1");
    Object data2 = jobDataMap.get("data2");
    Object data3 = jobDataMap.get("data3");
    Object data4 = jobDataMap.get("data4");
    Object data5 = jobDataMap.get("data5");
    Object data6 = jobDataMap.get("data6");

    if (data1 == null || data2 == null || data3 == null || data4 == null || data5 == null
        || data6 == null) {
      log.error("定时任务参数不完整，缺少必要的参数");
      return;
    }
    String openid = jobDataMap.get("data1").toString();
    String microappid = jobDataMap.get("data2").toString();
    String exec = jobDataMap.get("data3").toString();
    String chatId = jobDataMap.get("data4").toString();
    int productId = (int) jobDataMap.get("data5");
    String exec_command = jobDataMap.get("data6").toString();
    log.info("openid:{}", openid);
    log.info("microappid:{}", microappid);
    log.info("exec:{}", exec);
    log.info("chatId:{}", chatId);
    log.info("productId:{}", productId);
    log.info("exec_command:{}", exec_command);
    try {
      if (RodakConversation.isRodakSchedule(microappid)) {
        deliverRodak(jobExecutionContext, openid, microappid, exec, productId, exec_command);
        return;
      }
      DealWx dealWx = SpringBeanUtils.getBean("dealWx", DealWx.class);
      if (ScheduleTaskMode.stored(exec) == ScheduleTaskMode.EXECUTE) {
        Router router = SpringBeanUtils.getBean("router", Router.class);
        String res = router.response(exec_command, chatId, productId, "false");
        dealWx.sendContent(openid, res, microappid);
      } else {
        dealWx.sendContent(openid, jobName + "提醒时间到了！！！", microappid);
      }
    } catch (Exception e) {
      log.error("发送失败", e);
    }
    // 创建一个事件，下面仅创建一个输出语句作演示
    log.info(Thread.currentThread().getName() + "--"
        + DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(LocalDateTime.now()));
  }

  private void deliverRodak(JobExecutionContext context, String deviceId, String appId,
      String exec, int productId, String command) {
    var inbox = SpringBeanUtils.getBean(RodakInboxService.class);
    long binding = RodakConversation.scheduleBindingVersion(appId);
    if (!inbox.isRecipient(deviceId, productId, binding)) {
      return;
    }
    var key = context.getJobDetail().getKey();
    var scheduled = context.getScheduledFireTime();
    if (scheduled == null) {
      scheduled = context.getFireTime();
    }
    String event = key.getGroup() + "\n" + key.getName() + "\n" + scheduled.getTime();
    String noticeId = UUID.nameUUIDFromBytes(event.getBytes(StandardCharsets.UTF_8)).toString();
    String body = RodakConversation.reminderBody(key.getName());
    if (ScheduleTaskMode.stored(exec) == ScheduleTaskMode.EXECUTE) {
      var router = SpringBeanUtils.getBean("router", Router.class);
      String streamId = "rodak-schedule:" + UUID.randomUUID();
      String conversation = RodakConversation.scheduleChatId(appId, deviceId, productId);
      try {
        body = router.response(command, command, streamId, conversation, productId);
      } finally {
        Router.queueMap.remove(streamId);
      }
      if (body == null || body.isBlank()) {
        body = "定时任务已触发。";
      }
    }
    inbox.deliver(deviceId, productId, binding, noticeId, key.getName(), body,
        scheduled.toInstant());
  }
}
