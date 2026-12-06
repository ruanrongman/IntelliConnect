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
import top.rslly.iot.models.RodakInboxStateEntity;

public interface RodakInboxStateRepository
    extends JpaRepository<RodakInboxStateEntity, RodakInboxStateEntity.Key> {
  @Query("""
      select s from RodakInboxStateEntity s, RodakDeviceEntity d
      where d.id = s.id.deviceId and d.deviceUuid = :uuid and d.productId = :productId
        and d.tokenVersion = s.id.bindingVersion and s.id.bindingVersion = :binding
        and d.status = 'ACTIVE'
      """)
  Optional<RodakInboxStateEntity> findActiveBinding(String uuid, int productId, long binding);

  @Modifying
  @Query("delete from RodakInboxStateEntity e where e.id.deviceId in :deviceIds")
  void deleteAllByDeviceIds(List<Long> deviceIds);
}
