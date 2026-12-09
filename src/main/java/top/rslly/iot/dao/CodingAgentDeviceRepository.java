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

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;
import top.rslly.iot.models.CodingAgentDeviceEntity;

import java.util.List;

public interface CodingAgentDeviceRepository extends JpaRepository<CodingAgentDeviceEntity, Long> {
  List<CodingAgentDeviceEntity> findAllById(Integer id);

  Page<CodingAgentDeviceEntity> findAll(Pageable pageable);

  List<CodingAgentDeviceEntity> findAllByIdAndPairCode(Integer id, String pairCode);

  Page<CodingAgentDeviceEntity> findAllByProductIdIn(List<Integer> productIds, Pageable pageable);

  List<CodingAgentDeviceEntity> findAllByProductId(Integer productId);

  List<CodingAgentDeviceEntity> findAllByProductIdAndPairCodeAndAgentType(Integer productId,
      String pairCode, String agentType);

  @Transactional
  List<CodingAgentDeviceEntity> deleteAllById(Integer id);

  @Transactional
  List<CodingAgentDeviceEntity> deleteAllByProductId(Integer productId);
}
