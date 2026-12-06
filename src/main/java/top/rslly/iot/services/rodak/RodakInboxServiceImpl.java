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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import top.rslly.iot.dao.ProductRepository;
import top.rslly.iot.dao.RodakDeviceRepository;
import top.rslly.iot.dao.RodakInboxNoticeRepository;
import top.rslly.iot.dao.RodakInboxOperationRepository;
import top.rslly.iot.dao.RodakInboxStateRepository;
import top.rslly.iot.dao.RodakInboxTodoRepository;
import top.rslly.iot.dao.TimeScheduleRepository;
import top.rslly.iot.models.RodakDeviceEntity;
import top.rslly.iot.models.RodakInboxNoticeEntity;
import top.rslly.iot.models.RodakInboxOperationEntity;
import top.rslly.iot.models.RodakInboxStateEntity;
import top.rslly.iot.models.RodakInboxTodoEntity;
import top.rslly.iot.models.TimeScheduleEntity;
import top.rslly.iot.param.request.RodakInboxAction;
import top.rslly.iot.services.rodak.RodakPairingService.Identity;
import top.rslly.iot.services.rodak.RodakPairingService.Rejection;

@Service
public class RodakInboxServiceImpl implements RodakInboxService {
  private static final int VERSION = 1;
  private static final int ITEM_LIMIT = 40;
  // Leave room for snapshot fields and the HTTP response envelope.
  private static final int ITEM_BYTES_LIMIT = 47 * 1024;
  private static final Signal EMPTY = new Signal(VERSION, 0, 0);

  private final RodakInboxNoticeRepository notices;
  private final RodakInboxOperationRepository operations;
  private final RodakInboxStateRepository states;
  private final RodakInboxTodoRepository todos;
  private final TimeScheduleRepository schedules;
  private final ObjectMapper json;
  private final RodakDeviceRepository devices;
  private final ProductRepository products;
  private final ApplicationEventPublisher events;
  private final boolean enabled;

  public RodakInboxServiceImpl(RodakInboxNoticeRepository notices,
      RodakInboxOperationRepository operations, RodakInboxStateRepository states,
      RodakInboxTodoRepository todos, TimeScheduleRepository schedules, ObjectMapper json,
      RodakDeviceRepository devices, ProductRepository products, ApplicationEventPublisher events,
      @Value("${rodak.aiot.enabled:false}") boolean enabled) {
    this.notices = notices;
    this.operations = operations;
    this.states = states;
    this.todos = todos;
    this.schedules = schedules;
    this.json = json;
    this.devices = devices;
    this.products = products;
    this.events = events;
    this.enabled = enabled;
  }

  @Override
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Snapshot snapshot(Identity identity) {
    RodakDeviceEntity device = requireDevice(identity);
    long id = device.getId();
    long binding = device.getTokenVersion();
    Signal signal = state(id, binding);
    var newest = notices.findAllByDeviceIdAndBindingVersionOrderByCreatedAtDescIdDesc(
        id, binding, PageRequest.of(0, ITEM_LIMIT));
    var todoByNotice = newest.isEmpty() ? Map.<String, RodakInboxTodoEntity>of()
        : todos.findAllByDeviceIdAndBindingVersionAndNoticeIdIn(id, binding,
            newest.stream().map(RodakInboxNoticeEntity::getNoticeId).toList()).stream()
            .collect(Collectors.toMap(RodakInboxTodoEntity::getNoticeId, Function.identity()));
    var items = new ArrayList<Notice>(newest.size());
    int bytes = 0;
    for (var row : newest) {
      Notice candidate = wire(row, todoByNotice.get(row.getNoticeId()));
      bytes += jsonBytes(candidate) + 1;
      if (bytes > ITEM_BYTES_LIMIT) {
        break;
      }
      items.add(candidate);
    }
    return new Snapshot(VERSION, signal.inboxRevision(), signal.unreadCount(), items);
  }

  @Override
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public JsonNode act(Identity identity, JsonNode request) {
    RodakInboxAction action = RodakInboxAction.parse(request);
    RodakDeviceEntity device = requireDevice(identity);
    long id = device.getId();
    long binding = device.getTokenVersion();
    var key = new RodakInboxOperationEntity.Key(id, binding, action.opId());
    var previous = operations.findById(key);
    if (previous.isPresent()) {
      if (!decode(previous.get().getRequestJson()).equals(request)) {
        throw new Rejection(409, "inbox operation ID reused");
      }
      return decode(previous.get().getResultJson());
    }

    var notice = notice(id, binding, action.noticeId()).orElse(null);
    var todo = notice == null ? null
        : todos.findByDeviceIdAndBindingVersionAndNoticeId(id, binding, action.noticeId())
            .orElse(null);
    String outcome = applyAction(device, notice, todo, action);
    var result = json.createObjectNode().put("outcome", outcome)
        .put("inboxRevision", state(id, binding).inboxRevision());
    if (notice != null) {
      result.set("item", json.valueToTree(wire(notice, todo)));
    }
    var operation = new RodakInboxOperationEntity();
    operation.setId(key);
    operation.setRequestJson(request.toString());
    operation.setResultJson(result.toString());
    operations.save(operation);
    return result;
  }

  private String applyAction(RodakDeviceEntity device, RodakInboxNoticeEntity notice,
      RodakInboxTodoEntity todo, RodakInboxAction action) {
    if (notice == null || (todo == null && !"read".equals(action.action()))) {
      return "rejected";
    }
    if (notice.getRevision() != action.expectedRevision()) {
      return "conflict";
    }
    if ("read".equals(action.action())) {
      if (notice.isUnread()) {
        changeNotice(notice, false);
      }
      return "applied";
    }
    if (todo.isDone()) {
      return "rejected";
    }
    boolean complete = "complete".equals(action.action());
    if (complete && !todo.getTaskId().toString().equals(action.targetId())) {
      return "rejected";
    }
    if (!complete && !occurrenceId(todo).equals(action.targetId())) {
      return "conflict";
    }
    var schedule = lockTodoSchedule(todo.getTaskId(), device).orElse(null);
    if (schedule == null) {
      return "rejected";
    }
    if (complete) {
      schedules.delete(schedule);
      updateTodo(todo, reminder(todo).complete());
    } else {
      updateTodo(todo, reminder(todo).snooze(schedule.getCron(), Instant.now().getEpochSecond(),
          action.snoozeMinutes()));
    }
    changeNotice(notice, false);
    events.publishEvent(new TodoScheduleChanged(todo.getTaskId()));
    return "applied";
  }

  @Override
  public Signal signal(Identity identity) {
    return states.findActiveBinding(identity.id(), identity.productId(), identity.version())
        .map(RodakInboxServiceImpl::signalOf).orElse(EMPTY);
  }

  @Override
  public boolean isRecipient(String deviceId, int productId, long bindingVersion) {
    return enabled && devices.findByDeviceUuid(deviceId)
        .filter(device -> matches(device, productId, bindingVersion)).isPresent();
  }

  @Override
  @Transactional
  public void deliver(String deviceId, int productId, long bindingVersion, String noticeId,
      String title, String body, Instant firedAt) {
    if (!enabled) {
      return;
    }
    var device = devices.findLockedByDeviceUuid(deviceId)
        .filter(row -> matches(row, productId, bindingVersion)).orElse(null);
    if (device == null || notice(device.getId(), bindingVersion, noticeId).isPresent()) {
      return;
    }
    var saved = insertNotice(device.getId(), bindingVersion, noticeId, title, body,
        firedAt.getEpochSecond());
    announce(device, saved, body, null);
  }

  private RodakInboxNoticeEntity insertNotice(long id, long binding, String noticeId,
      String title, String body, long createdAt) {
    var notice = new RodakInboxNoticeEntity();
    notice.setDeviceId(id);
    notice.setBindingVersion(binding);
    notice.setNoticeId(noticeId);
    String cleanTitle = text(title, 160);
    notice.setTitle(cleanTitle.isBlank() ? "定时任务" : cleanTitle);
    setBody(notice, body);
    notice.setCreatedAt(createdAt);
    notice.setUnread(true);
    notice.setRevision(1);
    var saved = notices.save(notice);
    advance(id, binding, 1);
    return saved;
  }

  @Override
  @Transactional
  public void saveTodo(TimeScheduleEntity schedule, long dueAt) {
    long binding = RodakConversation.scheduleBindingVersion(schedule.getAppid());
    var device = devices.findLockedByDeviceUuid(schedule.getOpenid())
        .filter(row -> enabled && matches(row, schedule.getProductId(), binding))
        .orElseThrow(() -> new Rejection(409, "device binding changed"));
    int taskId = schedule.getId();
    var existing = todos.findById(taskId);
    var reminder = new RodakTodoReminder(dueAt, dueAt, null, false);
    if (existing.isPresent()) {
      var todo = existing.get();
      var item = notice(device.getId(), binding, todo.getNoticeId()).orElseThrow();
      updateTodo(todo, reminder);
      changeNotice(item, item.isUnread());
    } else {
      String noticeId = UUID.randomUUID().toString();
      insertNotice(device.getId(), binding, noticeId, schedule.getTaskName(),
          RodakConversation.reminderBody(schedule.getTaskName()), Instant.now().getEpochSecond());
      var todo = new RodakInboxTodoEntity();
      todo.setTaskId(taskId);
      todo.setDeviceId(device.getId());
      todo.setBindingVersion(binding);
      todo.setNoticeId(noticeId);
      updateTodo(todo, reminder);
      todos.save(todo);
    }
    events.publishEvent(new TodoScheduleChanged(taskId));
  }

  @Override
  @Transactional
  public void withdrawTodo(TimeScheduleEntity schedule) {
    var device = devices.findLockedByDeviceUuid(schedule.getOpenid());
    if (device.isEmpty()) {
      return;
    }
    long id = device.get().getId();
    long binding = RodakConversation.scheduleBindingVersion(schedule.getAppid());
    int taskId = schedule.getId();
    todos.findById(taskId).filter(todo -> belongsTo(todo, id, binding)).ifPresent(todo -> {
      todos.delete(todo);
      notice(id, binding, todo.getNoticeId()).ifPresent(item -> {
        notices.delete(item);
        advance(id, binding, item.isUnread() ? -1 : 0);
      });
      events.publishEvent(new TodoScheduleChanged(taskId));
    });
  }

  @Override
  public List<Integer> pendingTodoIds() {
    return enabled ? todos.findPendingTaskIds() : List.of();
  }

  @Override
  public Long todoWakeAt(int taskId) {
    return todoWakeTimes(List.of(taskId)).get(taskId);
  }

  @Override
  public Map<Integer, Long> todoWakeTimes(List<Integer> taskIds) {
    if (!enabled || taskIds.isEmpty()) {
      return Map.of();
    }
    return todos.findPendingByTaskIds(taskIds).stream().collect(Collectors.toMap(
        RodakInboxTodoEntity::getTaskId, row -> reminder(row).wakeAt()));
  }

  @Override
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public void fireTodo(int taskId, long expectedAt) {
    if (!enabled) {
      return;
    }
    var device = todos.findOwnerId(taskId).flatMap(devices::findLockedById).orElse(null);
    if (device == null || !matches(device, device.getProductId(), device.getTokenVersion())) {
      return;
    }
    var todo = todos.findById(taskId)
        .filter(row -> belongsTo(row, device.getId(), device.getTokenVersion())).orElse(null);
    var schedule = todo == null ? null : lockTodoSchedule(taskId, device).orElse(null);
    if (schedule == null) {
      return;
    }
    long now = Instant.now().getEpochSecond();
    var next = reminder(todo).fire(schedule.getCron(), expectedAt, now);
    if (next == null) {
      return;
    }
    updateTodo(todo, next);
    var item =
        notice(todo.getDeviceId(), todo.getBindingVersion(), todo.getNoticeId()).orElseThrow();
    if (item.getBody().isBlank()) {
      setBody(item, RodakConversation.reminderBody(schedule.getTaskName()));
    }
    item.setCreatedAt(now);
    changeNotice(item, true);
    announce(device, item, item.getBody(),
        new TodoVersion(taskId, next.dueAt(), item.getRevision()));
  }

  private void announce(RodakDeviceEntity device, RodakInboxNoticeEntity notice, String body,
      TodoVersion todo) {
    if (body == null || body.isBlank()) {
      return;
    }
    events
        .publishEvent(new NoticeReady(device.getId(), device.getDeviceUuid(), device.getDeviceKey(),
            device.getProductId(), device.getTokenVersion(), notice.getNoticeId(), body, todo));
  }

  @Override
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public boolean isAnnouncementCurrent(NoticeReady event) {
    if (!enabled || devices.findLockedByDeviceUuid(event.deviceId())
        .filter(device -> matches(device, event.productId(), event.bindingVersion())).isEmpty()) {
      return false;
    }
    var expected = event.todo();
    if (expected == null) {
      return true;
    }
    var todo = todos.findById(expected.taskId()).orElse(null);
    if (todo == null || todo.isDone() || todo.getSnoozedUntil() != null
        || todo.getDueAt() != expected.dueAt() || !event.noticeId().equals(todo.getNoticeId())
        || !belongsTo(todo, event.internalDeviceId(), event.bindingVersion())) {
      return false;
    }
    return notice(event.internalDeviceId(), event.bindingVersion(), event.noticeId())
        .filter(item -> item.getRevision() == expected.revision()
            || (!item.isUnread() && item.getRevision() == expected.revision() + 1))
        .isPresent();
  }

  private Optional<TimeScheduleEntity> lockTodoSchedule(int taskId, RodakDeviceEntity device) {
    return schedules.findLockedById(taskId).filter(row -> RodakConversation.isNativeTodo(row)
        && row.getProductId() == device.getProductId()
        && device.getDeviceUuid().equals(row.getOpenid())
        && RodakConversation.scheduleAppId(device.getTokenVersion()).equals(row.getAppid()));
  }

  private static boolean belongsTo(RodakInboxTodoEntity todo, long device, long binding) {
    return todo.getDeviceId() == device && todo.getBindingVersion() == binding;
  }

  private void changeNotice(RodakInboxNoticeEntity notice, boolean unread) {
    int delta = (unread ? 1 : 0) - (notice.isUnread() ? 1 : 0);
    notice.setUnread(unread);
    notice.setRevision(notice.getRevision() + 1);
    advance(notice.getDeviceId(), notice.getBindingVersion(), delta);
  }

  private static void setBody(RodakInboxNoticeEntity notice, String body) {
    String cleanBody = text(body, 2048);
    notice.setBody(cleanBody);
    notice.setSummary(text(cleanBody, 240));
  }

  private static RodakTodoReminder reminder(RodakInboxTodoEntity todo) {
    return new RodakTodoReminder(todo.getDueAt(), todo.getNextCronAt(), todo.getSnoozedUntil(),
        todo.isDone());
  }

  private static void updateTodo(RodakInboxTodoEntity todo, RodakTodoReminder next) {
    todo.setDueAt(next.dueAt());
    todo.setNextCronAt(next.nextCronAt());
    todo.setSnoozedUntil(next.snoozedUntil());
    todo.setDone(next.done());
  }

  private static String occurrenceId(RodakInboxTodoEntity todo) {
    return todo.getTaskId() + ":" + todo.getDueAt();
  }

  private static Notice wire(RodakInboxNoticeEntity row, RodakInboxTodoEntity todo) {
    Todo details = null;
    if (todo != null) {
      Long snoozed = todo.getSnoozedUntil();
      String state = todo.isDone() ? "done" : snoozed == null ? "open" : "snoozed";
      details = new Todo(todo.getTaskId().toString(), occurrenceId(todo), state, todo.getDueAt(),
          snoozed);
    }
    return new Notice(row.getNoticeId(), details == null ? "notice" : "todo", row.getTitle(),
        row.getSummary(), row.getBody(), row.getCreatedAt(), row.isUnread(), row.getRevision(),
        details);
  }

  private RodakDeviceEntity requireDevice(Identity identity) {
    if (!enabled) {
      throw new Rejection(503, "Rodak AIoT data is unavailable");
    }
    if (!Instant.now().isBefore(identity.expiresAt())) {
      throw new Rejection(401, "device token expired");
    }
    return devices.findLockedByDeviceUuid(identity.id())
        .filter(device -> matches(device, identity.productId(), identity.version()))
        .orElseThrow(() -> new Rejection(401, "device not bound"));
  }

  @Override
  @Transactional
  public void deleteForDevices(List<Long> deviceIds) {
    if (!enabled || deviceIds.isEmpty()) {
      return;
    }
    var taskIds = todos.findTaskIdsForDevices(deviceIds);
    todos.deleteAllByDeviceIds(deviceIds);
    operations.deleteAllByDeviceIds(deviceIds);
    notices.deleteAllByDeviceIds(deviceIds);
    states.deleteAllByDeviceIds(deviceIds);
    taskIds.forEach(taskId -> events.publishEvent(new TodoScheduleChanged(taskId)));
  }

  private boolean matches(RodakDeviceEntity device, int productId, long bindingVersion) {
    return "ACTIVE".equals(device.getStatus()) && device.getProductId() == productId
        && device.getTokenVersion() == bindingVersion && !products.findAllById(productId).isEmpty();
  }

  private Optional<RodakInboxNoticeEntity> notice(long device, long binding, String noticeId) {
    return notices.findByDeviceIdAndBindingVersionAndNoticeId(device, binding, noticeId);
  }

  private Signal state(long device, long binding) {
    return states.findById(new RodakInboxStateEntity.Key(device, binding))
        .map(RodakInboxServiceImpl::signalOf).orElse(EMPTY);
  }

  private static Signal signalOf(RodakInboxStateEntity state) {
    return new Signal(VERSION, state.getRevision(), state.getUnreadCount());
  }

  private void advance(long device, long binding, int unreadDelta) {
    var key = new RodakInboxStateEntity.Key(device, binding);
    var state = states.findById(key).orElse(null);
    if (state == null) {
      state = new RodakInboxStateEntity();
      state.setId(key);
      state.setRevision(1);
      state.setUnreadCount(unreadDelta);
      states.save(state);
    } else {
      state.setRevision((state.getRevision() + 1) & 0xffffffffL);
      state.setUnreadCount(state.getUnreadCount() + unreadDelta);
    }
  }

  private int jsonBytes(Object value) {
    try {
      return json.writeValueAsBytes(value).length;
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Cannot encode inbox snapshot", e);
    }
  }

  private JsonNode decode(String value) {
    try {
      return json.readTree(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Cannot decode inbox operation", e);
    }
  }

  private static String text(String value, int maxBytes) {
    if (value == null) {
      return "";
    }
    var result = new StringBuilder();
    int bytes = 0;
    for (int index = 0; index < value.length();) {
      int cp = value.codePointAt(index);
      index += Character.charCount(cp);
      if (Character.isISOControl(cp)) {
        cp = ' ';
      } else if (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE) {
        cp = 0xfffd;
      }
      bytes += cp <= 0x7f ? 1 : cp <= 0x7ff ? 2 : cp <= 0xffff ? 3 : 4;
      if (bytes > maxBytes) {
        break;
      }
      result.appendCodePoint(cp);
    }
    return result.toString().strip();
  }
}
