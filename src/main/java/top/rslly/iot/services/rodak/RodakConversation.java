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
package top.rslly.iot.services.rodak;

import top.rslly.iot.models.RodakDeviceEntity;
import top.rslly.iot.models.ScheduleTaskMode;
import top.rslly.iot.models.TimeScheduleEntity;

public final class RodakConversation {
  private static final String SCHEDULE_CHANNEL = "rodak:";

  private RodakConversation() {}

  public static String prefix(int productId) {
    return "rodak:" + productId + ":";
  }

  public static String chatId(int productId, String deviceUuid, long bindingVersion) {
    return prefix(productId) + deviceUuid + ":" + bindingVersion;
  }

  public static String chatId(RodakDeviceEntity device) {
    return chatId(device.getProductId(), device.getDeviceUuid(), device.getTokenVersion());
  }

  public static boolean belongsToProduct(String chatId, int productId) {
    return chatId != null && chatId.startsWith(prefix(productId));
  }

  public static String scheduleAppId(long bindingVersion) {
    return SCHEDULE_CHANNEL + bindingVersion;
  }

  public static boolean isRodakSchedule(String appId) {
    return appId != null && appId.startsWith(SCHEDULE_CHANNEL);
  }

  public static String reminderBody(String taskName) {
    return taskName + "提醒时间到了！！！";
  }

  public static boolean isNativeTodo(TimeScheduleEntity schedule) {
    return isRodakSchedule(schedule.getAppid())
        && ScheduleTaskMode.stored(schedule.getExec()) == ScheduleTaskMode.TODO;
  }

  public static long scheduleBindingVersion(String appId) {
    return Long.parseLong(appId.substring(SCHEDULE_CHANNEL.length()));
  }

  public static String scheduleChatId(String appId, String recipient, int productId) {
    return isRodakSchedule(appId) ? chatId(productId, recipient, scheduleBindingVersion(appId))
        : appId + recipient;
  }
}
