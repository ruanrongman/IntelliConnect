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

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import top.rslly.iot.models.RodakInboxTodoEntity;

public interface RodakInboxTodoRepository extends JpaRepository<RodakInboxTodoEntity, Integer> {
  String PENDING = """
      from RodakInboxTodoEntity t, RodakDeviceEntity d, TimeScheduleEntity s
      where d.id = t.deviceId and s.id = t.taskId and s.productId = d.productId
        and d.status = 'ACTIVE' and d.tokenVersion = t.bindingVersion and s.exec = 'todo'
        and t.done = false and (t.nextCronAt is not null or t.snoozedUntil is not null)
      """;

  Optional<RodakInboxTodoEntity> findByDeviceIdAndBindingVersionAndNoticeId(
      long deviceId, long bindingVersion, String noticeId);

  List<RodakInboxTodoEntity> findAllByDeviceIdAndBindingVersionAndNoticeIdIn(
      long deviceId, long bindingVersion, List<String> noticeIds);

  @Query("select t.deviceId from RodakInboxTodoEntity t where t.taskId = :taskId")
  Optional<Long> findOwnerId(int taskId);

  @Query("select t.taskId " + PENDING)
  List<Integer> findPendingTaskIds();

  @Query("select t " + PENDING + " and t.taskId in :taskIds")
  List<RodakInboxTodoEntity> findPendingByTaskIds(List<Integer> taskIds);

  @Query("select t.taskId from RodakInboxTodoEntity t where t.deviceId in :deviceIds")
  List<Integer> findTaskIdsForDevices(List<Long> deviceIds);

  @Modifying
  @Query("delete from RodakInboxTodoEntity e where e.deviceId in :deviceIds")
  void deleteAllByDeviceIds(List<Long> deviceIds);
}
