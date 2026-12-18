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

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.annotation.Transactional;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.AgentLongMemoryEntity;
import top.rslly.iot.models.WxUserEntity;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.UserProductBindEntity;
import top.rslly.iot.models.WxProductBindEntity;
import top.rslly.iot.param.prompt.AgentLongMemoryDescription;
import top.rslly.iot.param.request.AgentLongMemory;
import top.rslly.iot.param.request.AgentLongMemoryFastInitParam;
import top.rslly.iot.param.request.AgentLongMemoryToolParam;
import top.rslly.iot.param.response.AgentLongMemoryResponse;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.ShortTtlCache;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import jakarta.annotation.Resource;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class AgentLongMemoryServiceImpl implements AgentLongMemoryService {
  @Resource
  private ProductRepository productRepository;
  @Resource
  private AgentLongMemoryRepository agentLongMemoryRepository;
  @Resource
  private WxProductBindRepository wxProductBindRepository;
  @Resource
  private UserProductBindRepository userProductBindRepository;
  @Resource
  private WxUserRepository wxUserRepository;
  @Resource
  private UserRepository userRepository;

  @Value("${ai.metadata-cache.ttl-ms:30000}")
  private long metadataCacheTtlMs;
  private final ShortTtlCache<Integer, List<AgentLongMemoryEntity>> longMemoryCache =
      new ShortTtlCache<>(1024);

  @Override
  public List<AgentLongMemoryEntity> findAllById(int id) {
    return agentLongMemoryRepository.findAllById(id);
  }

  @Override
  public List<AgentLongMemoryEntity> findAllByProductId(int productId) {
    List<AgentLongMemoryEntity> cached = longMemoryCache.getOrLoad(productId, metadataCacheTtlMs,
        () -> List.copyOf(agentLongMemoryRepository.findAllByProductId(productId)));
    return new ArrayList<>(cached);
  }

  @Override
  @Transactional(readOnly = true)
  public JsonResult<?> getLongMemory(String token) {
    String tokenDeal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(tokenDeal);
    String username = JwtTokenUtil.getUsername(tokenDeal);
    Pageable pageable = Pageable.unpaged();
    Page<AgentLongMemoryEntity> result;
    if (role.equals("ROLE_" + "wx_user")) {
      List<WxUserEntity> wxUserEntityList = wxUserRepository.findAllByName(username);
      if (wxUserEntityList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      String appid = wxUserEntityList.getFirst().getAppid();
      String openid = wxUserEntityList.getFirst().getOpenid();
      List<Integer> productIdList = wxProductBindRepository.findAllByAppidAndOpenid(appid, openid)
          .stream()
          .map(WxProductBindEntity::getProductId)
          .distinct()
          .toList();
      result = productIdList.isEmpty() ? Page.empty(pageable)
          : agentLongMemoryRepository.findAllByProductIdIn(productIdList, pageable);
    } else if (!role.equals("[ROLE_admin]")) {
      var userList = userRepository.findAllByUsername(username);
      if (userList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      int userId = userList.getFirst().getId();
      List<Integer> productIdList = userProductBindRepository.findAllByUserId(userId)
          .stream()
          .map(UserProductBindEntity::getProductId)
          .distinct()
          .toList();
      result = productIdList.isEmpty() ? Page.empty(pageable)
          : agentLongMemoryRepository.findAllByProductIdIn(productIdList, pageable);
    } else {
      result = agentLongMemoryRepository.findAll(pageable);
    }
    if (result.isEmpty()) {
      return ResultTool.fail(ResultCode.COMMON_FAIL);
    }
    return ResultTool.success(result.getContent());
  }

  @Override
  public JsonResult<?> getLongMemoryPage(String token, int pageNum, int pageSize,
      Integer productId) {
    if (pageNum < 1 || pageSize < 1 || productId != null && productId < 1
        || (long) (pageNum - 1) * pageSize > Integer.MAX_VALUE) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    String tokenDeal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(tokenDeal);
    String username = JwtTokenUtil.getUsername(tokenDeal);
    Pageable pageable = PageRequest.of(pageNum - 1, pageSize, Sort.by(Sort.Direction.ASC, "id"));
    Page<AgentLongMemoryResponse> result;
    if (role.equals("ROLE_" + "wx_user")) {
      List<WxUserEntity> wxUserEntityList = wxUserRepository.findAllByName(username);
      if (wxUserEntityList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      String appid = wxUserEntityList.getFirst().getAppid();
      String openid = wxUserEntityList.getFirst().getOpenid();
      List<Integer> productIdList = wxProductBindRepository.findAllByAppidAndOpenid(appid, openid)
          .stream()
          .map(WxProductBindEntity::getProductId)
          .distinct()
          .toList();
      if (productId != null) {
        productIdList = productIdList.contains(productId) ? List.of(productId) : List.of();
      }
      if (productIdList.isEmpty()) {
        result = emptyAgentLongMemoryPage(pageable);
      } else {
        Page<AgentLongMemoryEntity> agentLongMemoryEntityList =
            agentLongMemoryRepository.findAllByProductIdIn(productIdList, pageable);
        result = agentLongMemoryResponsePage(agentLongMemoryEntityList);
      }
    } else if (!role.equals("[ROLE_admin]")) {
      var userList = userRepository.findAllByUsername(username);
      if (userList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      int userId = userList.getFirst().getId();
      List<Integer> productIdList = userProductBindRepository.findAllByUserId(userId)
          .stream()
          .map(UserProductBindEntity::getProductId)
          .distinct()
          .toList();
      if (productId != null) {
        productIdList = productIdList.contains(productId) ? List.of(productId) : List.of();
      }
      if (productIdList.isEmpty()) {
        result = emptyAgentLongMemoryPage(pageable);
      } else {
        Page<AgentLongMemoryEntity> agentLongMemoryEntityList =
            agentLongMemoryRepository.findAllByProductIdIn(productIdList, pageable);
        result = agentLongMemoryResponsePage(agentLongMemoryEntityList);
      }
    } else {
      Page<AgentLongMemoryEntity> agentLongMemoryEntityList;
      if (productId == null) {
        agentLongMemoryEntityList = agentLongMemoryRepository.findAll(pageable);
      } else {
        agentLongMemoryEntityList =
            agentLongMemoryRepository.findAllByProductId(productId, pageable);
      }
      result = agentLongMemoryResponsePage(agentLongMemoryEntityList);
    }
    return ResultTool.success(result);
  }

  private Page<AgentLongMemoryResponse> agentLongMemoryResponsePage(
      Page<AgentLongMemoryEntity> agentLongMemoryEntityList) {
    List<Integer> productIdList = agentLongMemoryEntityList.stream()
        .map(AgentLongMemoryEntity::getProductId)
        .distinct()
        .toList();
    Map<Integer, String> productIdMap = productIdList.isEmpty() ? Map.of()
        : productRepository.findAllByIdIn(productIdList).stream()
            .filter(product -> product.getProductName() != null)
            .collect(Collectors.toMap(ProductEntity::getId, ProductEntity::getProductName));
    return agentLongMemoryEntityList.map(agentLongMemoryEntity -> new AgentLongMemoryResponse(
        agentLongMemoryEntity.getId(),
        agentLongMemoryEntity.getProductId(),
        productIdMap.get(agentLongMemoryEntity.getProductId()),
        agentLongMemoryEntity.getMemoryKey(),
        agentLongMemoryEntity.getDescription(),
        agentLongMemoryEntity.getMemoryValue()));
  }

  @Override
  public JsonResult<?> getLongMemoryByProductId(int productId) {
    if (productRepository.findAllById(productId).isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return ResultTool.success(agentLongMemoryRepository.findAllByProductId(productId));
  }

  @Override
  public List<AgentLongMemoryDescription> getDescription(int productId) {
    var result = findAllByProductId(productId);
    List<AgentLongMemoryDescription> agentLongMemoryDescriptionList = new LinkedList<>();
    if (!result.isEmpty()) {
      for (var s : result) {
        AgentLongMemoryDescription agentLongMemoryDescription = new AgentLongMemoryDescription();
        agentLongMemoryDescription.setMemoryKey(s.getMemoryKey());
        agentLongMemoryDescription.setDescription(s.getDescription());
        agentLongMemoryDescription.setMemoryValue(s.getMemoryValue());
        agentLongMemoryDescriptionList.add(agentLongMemoryDescription);
      }
    }
    return agentLongMemoryDescriptionList;
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> postLongMemory(AgentLongMemory agentLongMemory) {
    if (productRepository.findAllById(agentLongMemory.getProductId()).isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    AgentLongMemoryEntity agentLongMemoryEntity = new AgentLongMemoryEntity();
    List<AgentLongMemoryEntity> agentLongMemoryEntities =
        agentLongMemoryRepository.findAllByProductIdAndMemoryKey(agentLongMemory.getProductId(),
            agentLongMemory.getMemoryKey());
    if (!agentLongMemoryEntities.isEmpty()) {
      agentLongMemoryEntity.setId(agentLongMemoryEntities.get(0).getId());
    }
    agentLongMemoryEntity.setProductId(agentLongMemory.getProductId());
    agentLongMemoryEntity.setMemoryKey(agentLongMemory.getMemoryKey());
    agentLongMemoryEntity.setDescription(agentLongMemory.getDescription());
    agentLongMemoryEntity.setMemoryValue(agentLongMemory.getMemoryValue());
    var result = agentLongMemoryRepository.save(agentLongMemoryEntity);
    longMemoryCache.invalidate(agentLongMemory.getProductId());
    return ResultTool.success(result);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> fastInitLongMemory(
      AgentLongMemoryFastInitParam agentLongMemoryFastInitParam) {
    // Serialize initialization even when there are no memory rows to lock yet.
    if (productRepository.findLockedById(agentLongMemoryFastInitParam.getProductId()).isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    if (!agentLongMemoryRepository.findAllByProductId(agentLongMemoryFastInitParam.getProductId())
        .isEmpty()) {
      return ResultTool.fail(ResultCode.ENTITY_EXIST);
    }
    AgentLongMemoryEntity agentLongMemoryEntity = new AgentLongMemoryEntity();
    agentLongMemoryEntity.setProductId(agentLongMemoryFastInitParam.getProductId());
    agentLongMemoryEntity.setMemoryKey("city");
    agentLongMemoryEntity.setDescription("用户所在的城市");
    agentLongMemoryEntity.setMemoryValue(agentLongMemoryFastInitParam.getCity().trim());
    agentLongMemoryRepository.save(agentLongMemoryEntity);
    AgentLongMemoryEntity agentLongMemoryEntity1 = new AgentLongMemoryEntity();
    agentLongMemoryEntity1.setProductId(agentLongMemoryFastInitParam.getProductId());
    agentLongMemoryEntity1.setMemoryKey("用户画像和偏好");
    agentLongMemoryEntity1.setDescription("用户画像和偏好");
    agentLongMemoryEntity1.setMemoryValue("暂无");
    agentLongMemoryRepository.save(agentLongMemoryEntity1);
    longMemoryCache.invalidate(agentLongMemoryFastInitParam.getProductId());
    return ResultTool.success();
  }

  @Override
  public Boolean updateLongMemory(AgentLongMemoryToolParam agentLongMemoryToolParam) {
    if (productRepository.findAllById(agentLongMemoryToolParam.getProductId()).isEmpty()) {
      return false;
    }
    AgentLongMemoryEntity agentLongMemoryEntity = new AgentLongMemoryEntity();
    List<AgentLongMemoryEntity> agentLongMemoryEntities =
        agentLongMemoryRepository.findAllByProductIdAndMemoryKey(
            agentLongMemoryToolParam.getProductId(), agentLongMemoryToolParam.getMemoryKey());
    if (agentLongMemoryEntities.isEmpty()) {
      return false;
    }
    agentLongMemoryEntity.setId(agentLongMemoryEntities.get(0).getId());
    agentLongMemoryEntity.setProductId(agentLongMemoryToolParam.getProductId());
    agentLongMemoryEntity.setMemoryKey(agentLongMemoryToolParam.getMemoryKey());
    agentLongMemoryEntity.setDescription(agentLongMemoryEntities.get(0).getDescription());
    agentLongMemoryEntity.setMemoryValue(agentLongMemoryToolParam.getMemoryValue());
    agentLongMemoryRepository.save(agentLongMemoryEntity);
    longMemoryCache.invalidate(agentLongMemoryToolParam.getProductId());
    return true;
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteLongMemory(int id) {
    var existing = agentLongMemoryRepository.findAllById(id);
    if (existing.isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    } else {
      var result = agentLongMemoryRepository.deleteAllById(id);
      longMemoryCache.invalidate(existing.get(0).getProductId());
      return ResultTool.success(result);
    }
  }

  private Page<AgentLongMemoryResponse> emptyAgentLongMemoryPage(Pageable pageable) {
    return new PageImpl<>(List.of(), pageable, 0);
  }
}
