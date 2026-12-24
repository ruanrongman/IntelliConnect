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
import org.springframework.data.jpa.repository.Query;
import top.rslly.iot.models.WxProductBindEntity;
import top.rslly.iot.param.response.WxBindProductResponse;

import jakarta.transaction.Transactional;
import java.util.List;

public interface WxProductBindRepository extends JpaRepository<WxProductBindEntity, Long> {
  List<WxProductBindEntity> findAllByAppidAndOpenid(String appid, String openid);

  List<WxProductBindEntity> findByAppidAndOpenidAndProductId(String appid, String openid,
      int productId);

  List<WxProductBindEntity> findAllByProductId(int productId);

  @Query("""
      select distinct b.openid as openid,
        case when not exists (
          select 1 from WxProductBindEntity other
          where other.appid = b.appid and other.openid = b.openid and other.productId <> b.productId
        ) or exists (
          select 1 from WxProductActiveEntity a
          where a.appid = b.appid and a.openid = b.openid and a.productId = b.productId
        ) then true else false end as selected
      from WxProductBindEntity b
      where b.productId = :productId and b.appid = :appid and trim(b.openid) <> ''
      """)
  List<ScheduleBinding> findScheduleBindings(int productId, String appid);

  interface ScheduleBinding {
    String getOpenid();

    boolean isSelected();
  }

  @Query("select count(b) > 0 from WxProductBindEntity b where b.productId = :productId and concat(b.appid, b.openid) = :chatId")
  boolean existsConversationByProductId(int productId, String chatId);

  @Query("SELECT new top.rslly.iot.param.response.WxBindProductResponse(e.id, e.productId) FROM WxProductBindEntity e WHERE e.appid = ?1 AND e.openid = ?2")
  List<WxBindProductResponse> findProductIdByAppidAndOpenid(String appid, String openid);

  Long countByAppidAndOpenid(String appid, String openid);

  @Transactional
  List<WxProductBindEntity> deleteById(int id);

  @Transactional
  List<WxProductBindEntity> deleteAllByProductId(int productId);

  @Transactional
  List<WxProductBindEntity> deleteByAppidAndOpenidAndProductId(String appid, String openid,
      int productId);
}
