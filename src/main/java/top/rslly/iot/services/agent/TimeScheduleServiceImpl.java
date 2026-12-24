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
package top.rslly.iot.services.agent;

import org.quartz.CronExpression;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.ScheduleTaskMode;
import top.rslly.iot.models.RodakDeviceEntity;
import top.rslly.iot.models.TimeScheduleEntity;
import top.rslly.iot.models.WxUserEntity;
import top.rslly.iot.param.request.TimeScheduleParam;
import top.rslly.iot.param.request.TimeSchedulePutParam;
import top.rslly.iot.param.response.TimeScheduleResponse;
import top.rslly.iot.services.agent.TimeScheduleService;
import top.rslly.iot.services.rodak.RodakConversation;
import top.rslly.iot.services.rodak.RodakInboxService;

import jakarta.annotation.Resource;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.QuartzManager;
import top.rslly.iot.utility.ai.tools.RemindJob;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import java.text.ParseException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
public class TimeScheduleServiceImpl implements TimeScheduleService {
  @Resource
  private TimeScheduleRepository timeScheduleRepository;
  @Resource
  private ProductRepository productRepository;
  @Resource
  private WxProductBindRepository wxProductBindRepository;
  @Value("${wx.appid}")
  private String wxAppid;
  @Resource
  private UserProductBindRepository userProductBindRepository;
  @Resource
  private WxUserRepository wxUserRepository;
  @Resource
  private UserRepository userRepository;
  @Resource
  private RodakDeviceRepository rodakDevices;
  @Resource
  private RodakInboxService rodakInbox;

  @Override
  public List<TimeScheduleEntity> findAllByAppidAndOpenid(String appid, String openid) {
    return timeScheduleRepository.findAllByAppidAndOpenid(appid, openid);
  }

  @Override
  public List<TimeScheduleEntity> findAllByProductId(int productId) {
    return timeScheduleRepository.findAllByProductId(productId);
  }

  @Override
  public ScheduleRecipients getWxScheduleRecipients(int productId) {
    var bindings = wxProductBindRepository.findScheduleBindings(productId, wxAppid);
    if (bindings.isEmpty()) {
      return new ScheduleRecipients(wxAppid, List.of(), ResultCode.SCHEDULE_WECHAT_NOT_BOUND);
    }
    // 只绑定一个产品的公众号用户无需手动切换产品。
    var openids = bindings.stream().filter(WxProductBindRepository.ScheduleBinding::isSelected)
        .map(WxProductBindRepository.ScheduleBinding::getOpenid).toList();
    return new ScheduleRecipients(wxAppid, openids,
        openids.isEmpty() ? ResultCode.SCHEDULE_PRODUCT_NOT_ACTIVE : ResultCode.SUCCESS);
  }

  @Override
  public List<TimeScheduleEntity> findAllByAppidAndOpenidAndTaskName(String appid, String openid,
      String taskName) {
    return timeScheduleRepository.findAllByAppidAndOpenidAndTaskName(appid, openid, taskName);
  }

  @Override
  public List<TimeScheduleEntity> findAll() {
    return timeScheduleRepository.findAll();
  }

  @Override
  public List<TimeScheduleEntity> findAllById(int id) {
    return timeScheduleRepository.findAllById(id);
  }

  @Override
  public JsonResult<?> getTimeSchedule(String token) {
    String tokenDeal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(tokenDeal);
    String username = JwtTokenUtil.getUsername(tokenDeal);
    List<TimeScheduleEntity> result;
    if (role.equals("ROLE_" + "wx_user")) {
      List<WxUserEntity> wxUserEntityList = wxUserRepository.findAllByName(username);
      if (wxUserEntityList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      String appid = wxUserEntityList.getFirst().getAppid();
      String openid = wxUserEntityList.getFirst().getOpenid();
      var wxBindProductResponseList =
          wxProductBindRepository.findAllByAppidAndOpenid(appid, openid);
      if (wxBindProductResponseList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      List<Integer> productIds = wxBindProductResponseList.stream()
          .map(s -> s.getProductId())
          .distinct()
          .toList();
      result = timeScheduleRepository.findAllByProductIdIn(productIds);
    } else if (!role.equals("[ROLE_admin]")) {
      var userList = userRepository.findAllByUsername(username);
      if (userList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      int userId = userList.getFirst().getId();
      var userProductBindEntityList = userProductBindRepository.findAllByUserId(userId);
      if (userProductBindEntityList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      List<Integer> productIds = userProductBindEntityList.stream()
          .map(s -> s.getProductId())
          .distinct()
          .toList();
      result = timeScheduleRepository.findAllByProductIdIn(productIds);
    } else {
      result = timeScheduleRepository.findAll();
    }
    if (result.isEmpty()) {
      return ResultTool.fail(ResultCode.COMMON_FAIL);
    }

    List<Integer> productIds = result.stream()
        .map(TimeScheduleEntity::getProductId)
        .distinct()
        .toList();
    Map<Integer, String> productNames = productRepository.findAllByIdIn(productIds).stream()
        .filter(product -> product.getProductName() != null)
        .collect(Collectors.toMap(product -> product.getId(), product -> product.getProductName(),
            (first, second) -> first));
    Date evaluationTime = new Date();
    var deviceIds = result.stream().filter(row -> RodakConversation.isRodakSchedule(row.getAppid()))
        .map(TimeScheduleEntity::getOpenid).distinct().toList();
    Map<String, String> deviceKeys = deviceIds.isEmpty() ? Map.of()
        : rodakDevices.findAllByDeviceUuidIn(deviceIds).stream()
            .collect(Collectors.toMap(RodakDeviceEntity::getDeviceUuid,
                RodakDeviceEntity::getDeviceKey));
    var todoIds = result.stream().filter(RodakConversation::isNativeTodo)
        .map(TimeScheduleEntity::getId).toList();
    Map<Integer, Long> todoWakeTimes =
        todoIds.isEmpty() ? Map.of() : rodakInbox.todoWakeTimes(todoIds);
    List<TimeScheduleResponse> resultResponse = result.stream()
        .map(schedule -> toResponse(schedule, productNames, deviceKeys, todoWakeTimes,
            evaluationTime))
        .toList();
    return ResultTool.success(resultResponse);
  }

  @Override
  @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
  public JsonResult<?> postTimeSchedule(TimeScheduleParam param) {
    int productId = param.getProductId();
    var mode = ScheduleTaskMode.resolve(param.getTaskMode(), param.getExec());
    String cron = param.getCron().trim();
    String command = normalizeExecCommand(mode, param.getExecCommand());
    if (mode == null || command == null || !CronExpression.isValidExpression(cron)
        || productRepository.findAllById(productId).isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    String name = param.getTaskName().trim();
    if (param.getRodakDeviceId() != null) {
      if (mode != ScheduleTaskMode.TODO) {
        return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
      }
      var device = rodakDevices.findLockedByDeviceUuid(param.getRodakDeviceId())
          .filter(row -> row.getProductId() == productId && "ACTIVE".equals(row.getStatus()));
      if (device.isEmpty()) {
        return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
      }
      var target = device.get();
      var schedule = newSchedule(RodakConversation.scheduleAppId(target.getTokenVersion()),
          target.getDeviceUuid(), productId, name, cron, mode, command);
      return saveNewTodo(schedule) ? ResultTool.success(List.of(schedule))
          : ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    var recipients = getWxScheduleRecipients(productId);
    if (recipients.status() != ResultCode.SUCCESS) {
      return ResultTool.fail(recipients.status());
    }
    List<TimeScheduleEntity> saved = new ArrayList<>();
    String appid = recipients.appid();
    for (String openid : recipients.openids()) {
      if (timeScheduleRepository.findAllByAppidAndOpenidAndTaskName(appid, openid, name)
          .isEmpty()) {
        var schedule = newSchedule(appid, openid, productId, name, cron, mode, command);
        addLegacyJob(schedule);
        saved.add(schedule);
      }
    }
    return saved.isEmpty() ? ResultTool.fail(ResultCode.PARAM_NOT_VALID)
        : ResultTool.success(timeScheduleRepository.saveAll(saved));
  }

  @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
  public boolean createRodakTodo(TimeScheduleEntity schedule) {
    return saveNewTodo(schedule);
  }

  private boolean saveNewTodo(TimeScheduleEntity schedule) {
    String openid = schedule.getOpenid();
    String appid = schedule.getAppid();
    long version = RodakConversation.scheduleBindingVersion(appid);
    Long due = nextDue(schedule.getCron());
    if (due == null || rodakDevices.findLockedByDeviceUuid(openid).isEmpty()
        || !rodakInbox.isRecipient(openid, schedule.getProductId(), version)
        || !timeScheduleRepository.findAllLockedByAppidAndOpenidAndTaskName(
            appid, openid, schedule.getTaskName()).isEmpty()) {
      return false;
    }
    var saved = timeScheduleRepository.saveAndFlush(schedule);
    rodakInbox.saveTodo(saved, due);
    return true;
  }

  @Override
  @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
  public JsonResult<?> putTimeSchedule(TimeSchedulePutParam param) {
    var existing = lockSchedule(param.getId());
    if (existing.isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    var schedule = existing.get();
    boolean wasNative = RodakConversation.isNativeTodo(schedule);
    var mode = ScheduleTaskMode.resolve(param.getTaskMode(), param.getExec());
    if (param.getTaskMode() == null && Boolean.FALSE.equals(param.getExec())
        && ScheduleTaskMode.stored(schedule.getExec()) == ScheduleTaskMode.TODO) {
      mode = ScheduleTaskMode.TODO;
    }
    String cron = param.getCron().trim();
    String command = normalizeExecCommand(mode, param.getExecCommand());
    if (mode == null || command == null || !CronExpression.isValidExpression(cron)) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    boolean cronChanged = !cron.equals(schedule.getCron());
    boolean willBeNative = mode == ScheduleTaskMode.TODO
        && RodakConversation.isRodakSchedule(schedule.getAppid());
    if (willBeNative && (!wasNative || cronChanged)) {
      Long due = nextDue(cron);
      if (due == null || !rodakInbox.isRecipient(schedule.getOpenid(), schedule.getProductId(),
          RodakConversation.scheduleBindingVersion(schedule.getAppid()))) {
        return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
      }
      rodakInbox.saveTodo(schedule, due);
    } else if (wasNative && !willBeNative) {
      rodakInbox.withdrawTodo(schedule);
    }
    schedule.setCron(cron);
    schedule.setExecCommand(command);
    schedule.setExec(mode.value());
    var result = timeScheduleRepository.save(schedule);
    if (!willBeNative || !wasNative) {
      afterCommit(() -> {
        if (!wasNative) {
          removeLegacyJob(schedule);
        }
        if (!willBeNative) {
          addLegacyJob(schedule);
        }
      });
    }
    return ResultTool.success(result);
  }

  @Override
  @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
  public JsonResult<?> deleteTimeSchedule(int id) {
    var schedule = lockSchedule(id).orElse(null);
    if (schedule == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    deleteSchedule(schedule);
    return ResultTool.success(List.of(schedule));
  }

  @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
  public boolean cancelSchedule(String appid, String openid, String name, Integer productId) {
    lockRecipient(appid, openid);
    var matches = timeScheduleRepository
        .findAllLockedByAppidAndOpenidAndTaskName(appid, openid, name)
        .stream().filter(row -> productId == null || productId.equals(row.getProductId())).toList();
    matches.forEach(this::deleteSchedule);
    return !matches.isEmpty();
  }

  private void deleteSchedule(TimeScheduleEntity schedule) {
    if (RodakConversation.isNativeTodo(schedule)) {
      rodakInbox.withdrawTodo(schedule);
    } else {
      afterCommit(() -> removeLegacyJob(schedule));
    }
    timeScheduleRepository.delete(schedule);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public void insert(TimeScheduleEntity timeScheduleEntity) {
    timeScheduleRepository.save(timeScheduleEntity);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public void deleteByAppidAndOpenidAndTaskName(String appid, String openid, String taskName) {
    lockRecipient(appid, openid);
    var expired = timeScheduleRepository.findAllLockedByAppidAndOpenidAndTaskName(
        appid, openid, taskName).stream().filter(row -> !RodakConversation.isNativeTodo(row))
        .toList();
    timeScheduleRepository.deleteAll(expired);
  }

  private Optional<TimeScheduleEntity> lockSchedule(int id) {
    return timeScheduleRepository.findRecipient(id).flatMap(owner -> {
      lockRecipient(owner.getAppid(), owner.getOpenid());
      return timeScheduleRepository.findLockedById(id);
    });
  }

  private void lockRecipient(String appid, String openid) {
    if (RodakConversation.isRodakSchedule(appid)) {
      rodakDevices.findLockedByDeviceUuid(openid);
    }
  }

  private static TimeScheduleEntity newSchedule(String appid, String openid, int productId,
      String name, String cron, ScheduleTaskMode mode, String command) {
    var schedule = new TimeScheduleEntity();
    schedule.setAppid(appid);
    schedule.setOpenid(openid);
    schedule.setProductId(productId);
    schedule.setTaskName(name);
    schedule.setCron(cron);
    schedule.setExec(mode.value());
    schedule.setExecCommand(command);
    return schedule;
  }

  private static Long nextDue(String cron) {
    try {
      var next = new CronExpression(cron).getNextValidTimeAfter(new Date());
      return next == null ? null : next.toInstant().getEpochSecond();
    } catch (ParseException e) {
      return null;
    }
  }

  private static void addLegacyJob(TimeScheduleEntity schedule) {
    String name = schedule.getTaskName();
    String group = schedule.getAppid() + ":" + schedule.getOpenid();
    String chat = RodakConversation.scheduleChatId(schedule.getAppid(), schedule.getOpenid(),
        schedule.getProductId());
    QuartzManager.addJob(name, group, name, group, RemindJob.class, schedule.getCron(),
        schedule.getOpenid(), schedule.getAppid(), schedule.getExec(), chat,
        schedule.getProductId(),
        schedule.getExecCommand());
  }

  private static void removeLegacyJob(TimeScheduleEntity schedule) {
    String name = schedule.getTaskName();
    String group = schedule.getAppid() + ":" + schedule.getOpenid();
    QuartzManager.removeJob(name, group, name, group);
  }

  private static void afterCommit(Runnable work) {
    TransactionSynchronizationManager
        .registerSynchronization(new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            work.run();
          }
        });
  }

  private String normalizeExecCommand(ScheduleTaskMode mode, String command) {
    if (mode != ScheduleTaskMode.EXECUTE) {
      return "";
    }
    return command == null || command.isBlank() ? null : command.trim();
  }

  private TimeScheduleResponse toResponse(TimeScheduleEntity schedule,
      Map<Integer, String> productNames, Map<String, String> deviceKeys,
      Map<Integer, Long> todoWakeTimes, Date evaluationTime) {
    TimeScheduleResponse response = new TimeScheduleResponse();
    response.setId(schedule.getId());
    response.setAppid(schedule.getAppid());
    response.setOpenid(schedule.getOpenid());
    response.setTaskName(schedule.getTaskName());
    response.setCron(schedule.getCron());
    var mode = ScheduleTaskMode.stored(schedule.getExec());
    response.setExec(mode == ScheduleTaskMode.EXECUTE);
    response.setTaskMode(mode.value());
    if (RodakConversation.isRodakSchedule(schedule.getAppid())) {
      response.setRodakDeviceId(schedule.getOpenid());
      response.setRodakDeviceKey(deviceKeys.get(schedule.getOpenid()));
    }
    response.setExecCommand(schedule.getExecCommand());
    response.setProductId(schedule.getProductId());
    response.setProductName(productNames.get(schedule.getProductId()));

    if (schedule.getCron() == null || schedule.getCron().isBlank()) {
      response.setCronValid(false);
      response.setNextEvalTime(null);
      return response;
    }

    try {
      CronExpression expression = new CronExpression(schedule.getCron());
      Long todoWake = todoWakeTimes.get(schedule.getId());
      Date nextFireTime = RodakConversation.isNativeTodo(schedule)
          ? todoWake == null ? null : Date.from(Instant.ofEpochSecond(todoWake))
          : expression.getNextValidTimeAfter(evaluationTime);
      response.setCronValid(true);
      response.setNextEvalTime(nextFireTime == null ? null : nextFireTime.toInstant().toString());
    } catch (ParseException e) {
      response.setCronValid(false);
      response.setNextEvalTime(null);
    }
    return response;
  }
}
