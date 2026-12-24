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

import top.rslly.iot.models.TimeScheduleEntity;
import top.rslly.iot.param.request.TimeScheduleParam;
import top.rslly.iot.param.request.TimeSchedulePutParam;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;

import java.util.List;

public interface TimeScheduleService {
  List<TimeScheduleEntity> findAllByAppidAndOpenid(String appid, String openid);

  List<TimeScheduleEntity> findAllByProductId(int productId);

  record ScheduleRecipients(String appid, List<String> openids, ResultCode status) {}

  ScheduleRecipients getWxScheduleRecipients(int productId);

  List<TimeScheduleEntity> findAllByAppidAndOpenidAndTaskName(String appid, String openid,
      String taskName);

  List<TimeScheduleEntity> findAll();

  List<TimeScheduleEntity> findAllById(int id);

  JsonResult<?> getTimeSchedule(String token);

  JsonResult<?> postTimeSchedule(TimeScheduleParam timeScheduleParam);

  JsonResult<?> putTimeSchedule(TimeSchedulePutParam timeSchedulePutParam);

  JsonResult<?> deleteTimeSchedule(int id);

  void insert(TimeScheduleEntity timeScheduleEntity);

  void deleteByAppidAndOpenidAndTaskName(String appid, String openid, String taskName);
}
