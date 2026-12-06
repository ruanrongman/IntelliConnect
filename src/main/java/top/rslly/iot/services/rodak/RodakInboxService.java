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

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import top.rslly.iot.models.TimeScheduleEntity;
import top.rslly.iot.services.rodak.RodakPairingService.Identity;

public interface RodakInboxService {
  Snapshot snapshot(Identity identity);

  JsonNode act(Identity identity, JsonNode request);

  Signal signal(Identity identity);

  boolean isRecipient(String deviceId, int productId, long bindingVersion);

  void deliver(String deviceId, int productId, long bindingVersion, String noticeId, String title,
      String body, Instant firedAt);

  void deleteForDevices(List<Long> deviceIds);

  void saveTodo(TimeScheduleEntity schedule, long dueAt);

  void withdrawTodo(TimeScheduleEntity schedule);

  List<Integer> pendingTodoIds();

  Long todoWakeAt(int taskId);

  Map<Integer, Long> todoWakeTimes(List<Integer> taskIds);

  void fireTodo(int taskId, long expectedAt);

  boolean isAnnouncementCurrent(NoticeReady event);

  record Signal(int schemaVersion, long inboxRevision, long unreadCount) {}

  record Snapshot(int schemaVersion, long inboxRevision, long unreadCount, List<Notice> items) {}

  record Notice(String noticeId, String kind, String title, String summary, String body,
      long createdAt, boolean unread, long revision,
      @JsonInclude(JsonInclude.Include.NON_NULL) Todo todo) {}

  record Todo(String taskId, String occurrenceId, String state, long dueAt,
      @JsonInclude(JsonInclude.Include.NON_NULL) Long snoozedUntil) {}

  record TodoScheduleChanged(int taskId) {}

  record TodoVersion(int taskId, long dueAt, long revision) {}

  record NoticeReady(long internalDeviceId, String deviceId, String deviceKey, int productId,
      long bindingVersion, String noticeId, String body, TodoVersion todo) {}
}
