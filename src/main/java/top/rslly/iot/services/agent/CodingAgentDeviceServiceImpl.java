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

import jakarta.annotation.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.rslly.iot.dao.CodingAgentDeviceRepository;
import top.rslly.iot.dao.CodingAgentSessionRepository;
import top.rslly.iot.dao.ProductRepository;
import top.rslly.iot.dao.UserProductBindRepository;
import top.rslly.iot.dao.UserRepository;
import top.rslly.iot.dao.WxProductBindRepository;
import top.rslly.iot.dao.WxUserRepository;
import top.rslly.iot.models.*;
import top.rslly.iot.param.request.CodingAgentDeviceParam;
import top.rslly.iot.param.response.CodingAgentDeviceResponse;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class CodingAgentDeviceServiceImpl implements CodingAgentDeviceService {
  @Resource
  private CodingAgentDeviceRepository codingAgentDeviceRepository;

  @Resource
  private CodingAgentSessionRepository codingAgentSessionRepository;

  @Resource
  private ProductRepository productRepository;

  @Resource
  private WxProductBindRepository wxProductBindRepository;

  @Resource
  private UserProductBindRepository userProductBindRepository;

  @Resource
  private WxUserRepository wxUserRepository;

  @Resource
  private UserRepository userRepository;

  @Override
  public List<CodingAgentDeviceEntity> findAll() {
    return codingAgentDeviceRepository.findAll();
  }

  @Override
  public List<CodingAgentDeviceEntity> findAllById(int id) {
    return codingAgentDeviceRepository.findAllById(id);
  }

  @Override
  public List<CodingAgentDeviceEntity> findAllByProductId(int productId) {
    return codingAgentDeviceRepository.findAllByProductId(productId);
  }

  @Override
  public List<CodingAgentDeviceEntity> findAllByProductIdAndPairCodeAndAgentType(int productId,
      String pairCode, String agentType) {
    return codingAgentDeviceRepository.findAllByProductIdAndPairCodeAndAgentType(productId,
        pairCode, agentType);
  }

  @Override
  public JsonResult<?> getCodingAgentDevice(String token, int pageNum, int pageSize,
      Integer productId) {
    String tokenDeal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(tokenDeal);
    String username = JwtTokenUtil.getUsername(tokenDeal);
    Pageable pageable = PageRequest.of(pageNum - 1, pageSize, Sort.by(Sort.Direction.ASC, "id"));
    Page<CodingAgentDeviceEntity> devicePage;
    if (role.equals("ROLE_" + "wx_user")) {
      if (wxUserRepository.findAllByName(username).isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      List<WxUserEntity> wxUserEntityList = wxUserRepository.findAllByName(username);
      String appid = wxUserEntityList.get(0).getAppid();
      String openid = wxUserEntityList.get(0).getOpenid();
      List<Integer> productIdList = wxProductBindRepository.findAllByAppidAndOpenid(appid, openid)
          .stream()
          .map(WxProductBindEntity::getProductId)
          .distinct()
          .toList();
      if (productId != null) {
        productIdList = productIdList.contains(productId) ? List.of(productId) : List.of();
      }
      devicePage = productIdList.isEmpty() ? Page.empty(pageable)
          : codingAgentDeviceRepository.findAllByProductIdIn(productIdList, pageable);
    } else if (!role.equals("[ROLE_admin]")) {
      var userList = userRepository.findAllByUsername(username);
      if (userList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      int userId = userList.get(0).getId();
      List<Integer> productIdList = userProductBindRepository.findAllByUserId(userId)
          .stream()
          .map(UserProductBindEntity::getProductId)
          .distinct()
          .toList();
      if (productId != null) {
        productIdList = productIdList.contains(productId) ? List.of(productId) : List.of();
      }
      devicePage = productIdList.isEmpty() ? Page.empty(pageable)
          : codingAgentDeviceRepository.findAllByProductIdIn(productIdList, pageable);
    } else if (productId == null) {
      devicePage = codingAgentDeviceRepository.findAll(pageable);
    } else {
      if (productRepository.findAllById(productId).isEmpty()) {
        return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
      }
      devicePage = codingAgentDeviceRepository.findAllByProductIdIn(List.of(productId), pageable);
    }
    return ResultTool.success(toResponsePage(devicePage));
  }

  private Page<CodingAgentDeviceResponse> toResponsePage(Page<CodingAgentDeviceEntity> devicePage) {
    List<Integer> productIdList = devicePage.stream()
        .map(CodingAgentDeviceEntity::getProductId)
        .distinct()
        .toList();
    Map<Integer, String> productIdMap = productIdList.isEmpty() ? Map.of()
        : productRepository.findAllByIdIn(productIdList).stream()
            .collect(Collectors.toMap(ProductEntity::getId, ProductEntity::getProductName));
    return devicePage.map(device -> new CodingAgentDeviceResponse(
        device.getId(),
        device.getPairCode(),
        device.getAgentType(),
        productIdMap.get(device.getProductId()),
        device.getProductId()));
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> postCodingAgentDevice(CodingAgentDeviceParam codingAgentDeviceParam) {
    if (productRepository.findAllById(codingAgentDeviceParam.getProductId()).isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    String pairCode = codingAgentDeviceParam.getPairCode().trim();
    String agentType;
    try {
      agentType = CodingAgentType.normalize(codingAgentDeviceParam.getAgentType());
    } catch (IllegalArgumentException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    if (!codingAgentDeviceRepository.findAllByProductIdAndPairCodeAndAgentType(
        codingAgentDeviceParam.getProductId(), pairCode, agentType).isEmpty()) {
      return ResultTool.fail(ResultCode.COMMON_FAIL);
    }
    CodingAgentDeviceEntity codingAgentDeviceEntity = new CodingAgentDeviceEntity();
    codingAgentDeviceEntity.setPairCode(pairCode);
    codingAgentDeviceEntity.setAgentType(agentType);
    codingAgentDeviceEntity.setProductId(codingAgentDeviceParam.getProductId());
    CodingAgentDeviceEntity result = codingAgentDeviceRepository.save(codingAgentDeviceEntity);
    return ResultTool.success(result);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> updateCodingAgentDevice(CodingAgentDeviceParam codingAgentDeviceParam) {
    if (codingAgentDeviceParam.getId() == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    List<CodingAgentDeviceEntity> codingAgentDeviceEntityList =
        codingAgentDeviceRepository.findAllById(codingAgentDeviceParam.getId());
    if (codingAgentDeviceEntityList.isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    CodingAgentDeviceEntity codingAgentDeviceEntity = codingAgentDeviceEntityList.get(0);
    if (productRepository.findAllById(codingAgentDeviceParam.getProductId()).isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    String pairCode = codingAgentDeviceParam.getPairCode().trim();
    String agentType;
    try {
      agentType = CodingAgentType.normalize(codingAgentDeviceParam.getAgentType());
    } catch (IllegalArgumentException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    List<CodingAgentDeviceEntity> duplicateList =
        codingAgentDeviceRepository.findAllByProductIdAndPairCodeAndAgentType(
            codingAgentDeviceParam.getProductId(), pairCode, agentType);
    for (CodingAgentDeviceEntity duplicate : duplicateList) {
      if (!duplicate.getId().equals(codingAgentDeviceParam.getId())) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
    }
    codingAgentDeviceEntity.setPairCode(pairCode);
    codingAgentDeviceEntity.setAgentType(agentType);
    codingAgentDeviceEntity.setProductId(codingAgentDeviceParam.getProductId());
    CodingAgentDeviceEntity result = codingAgentDeviceRepository.save(codingAgentDeviceEntity);
    return ResultTool.success(result);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteCodingAgentDevice(int id) {
    List<CodingAgentDeviceEntity> codingAgentDeviceEntityList =
        codingAgentDeviceRepository.findAllById(id);
    if (codingAgentDeviceEntityList.isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    if (!codingAgentSessionRepository.findAllByAgentId(id).isEmpty()) {
      return ResultTool.fail(ResultCode.HAS_DEPENDENCIES);
    }
    List<CodingAgentDeviceEntity> result = codingAgentDeviceRepository.deleteAllById(id);
    return ResultTool.success(result);
  }
}
