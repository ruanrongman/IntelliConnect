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

import top.rslly.iot.models.ApiApplicationProductBindEntity;
import org.springframework.data.jpa.repository.JpaRepository;


import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;


public interface ApiApplicationProductBindRepository
    extends JpaRepository<ApiApplicationProductBindEntity, Integer> {
  // Application grants must never outlive the owner's access to the product.
  @Query("""
      select b.productId from ApiApplicationProductBindEntity b, ApiApplicationEntity a
      where b.applicationId = :appId and a.id = b.applicationId
      and (a.ownerUserId is null or exists (
        select u.id from UserEntity u where u.id = a.ownerUserId and
        (u.role = 'admin' or exists (select p.id from UserProductBindEntity p
          where p.userId = u.id and p.productId = b.productId))))
      """)
  List<Integer> findAuthorizedProductIds(int appId);

  @Modifying
  @Query("""
      delete from ApiApplicationProductBindEntity b where b.productId = :productId
      and b.applicationId in (select a.id from ApiApplicationEntity a where a.ownerUserId = :userId)
      """)
  void revokeForUser(int userId, int productId);

  boolean existsByApplicationIdAndProductId(int applicationId, int productId);

  void deleteByApplicationIdAndProductId(int applicationId, int productId);

  void deleteByProductId(int productId);
}
