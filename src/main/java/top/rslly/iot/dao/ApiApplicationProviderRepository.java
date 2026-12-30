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
import org.springframework.data.jpa.repository.Query;
import top.rslly.iot.models.ApiApplicationProviderEntity;

public interface ApiApplicationProviderRepository
    extends JpaRepository<ApiApplicationProviderEntity, Integer> {
  // Real-time check: application provider grants must be enabled and still owned by the app owner.
  @Query("""
      select b.providerId from ApiApplicationProviderEntity b, ApiApplicationEntity a,
      LlmProviderInformationEntity p
      where b.applicationId = :appId and a.id = b.applicationId and b.enabled = true
      and p.id = b.providerId
      and (a.ownerUserId is null or exists (
        select u.id from UserEntity u where u.id = a.ownerUserId and
        (u.role = 'admin' or p.userName = u.username)))
      """)
  List<Integer> findAuthorizedProviderIds(int appId);

  Optional<ApiApplicationProviderEntity> findByApplicationIdAndProviderId(int applicationId,
      int providerId);

  void deleteByApplicationIdAndProviderId(int applicationId, int providerId);

  void deleteByProviderId(int providerId);
}
