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
package top.rslly.iot.dao;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import top.rslly.iot.models.TimeScheduleEntity;

import jakarta.transaction.Transactional;
import java.util.List;
import java.util.Optional;

public interface TimeScheduleRepository extends JpaRepository<TimeScheduleEntity, Long> {
  List<TimeScheduleEntity> findAllByAppidAndOpenid(String appid, String openid);

  List<TimeScheduleEntity> findAllByAppidAndOpenidAndTaskName(String appid, String openid,
      String taskName);

  List<TimeScheduleEntity> findAllByProductId(int productId);

  List<TimeScheduleEntity> findAllByProductIdIn(List<Integer> productIds);

  List<TimeScheduleEntity> findAllById(int id);

  @Query("select s.appid as appid, s.openid as openid from TimeScheduleEntity s where s.id = :id")
  Optional<Recipient> findRecipient(@Param("id") int id);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<TimeScheduleEntity> findLockedById(int id);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  List<TimeScheduleEntity> findAllLockedByAppidAndOpenidAndTaskName(String appid, String openid,
      String taskName);

  interface Recipient {
    String getAppid();

    String getOpenid();
  }

  @Transactional
  List<TimeScheduleEntity> deleteAllById(int id);

  @Transactional
  void deleteByAppidAndOpenidAndTaskName(String appid, String openid, String taskName);

  @Transactional
  void deleteAllByProductId(int productId);
}
