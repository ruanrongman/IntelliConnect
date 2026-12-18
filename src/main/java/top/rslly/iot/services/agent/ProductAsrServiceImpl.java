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
import org.springframework.stereotype.Service;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.annotation.Transactional;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.ProductAsrEntity;
import top.rslly.iot.models.WxUserEntity;
import top.rslly.iot.utility.ai.voice.ASR.AsrServiceFactory;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.WxProductBindEntity;
import top.rslly.iot.models.UserProductBindEntity;
import top.rslly.iot.param.request.ProductAsrParam;
import top.rslly.iot.param.response.ProductAsrResponse;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class ProductAsrServiceImpl implements ProductAsrService {
  @Resource
  private ProductAsrRepository productAsrRepository;
  @Resource
  private WxProductBindRepository wxProductBindRepository;
  @Resource
  private UserProductBindRepository userProductBindRepository;
  @Resource
  private WxUserRepository wxUserRepository;
  @Resource
  private UserRepository userRepository;
  @Resource
  private ProductRepository productRepository;

  @Override
  public List<ProductAsrEntity> findAllById(int id) {
    return productAsrRepository.findAllById(id);
  }

  @Override
  @Transactional(readOnly = true)
  public JsonResult<?> getProductAsr(String token) {
    String tokenDeal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(tokenDeal);
    String username = JwtTokenUtil.getUsername(tokenDeal);
    Pageable pageable = Pageable.unpaged();
    Page<ProductAsrEntity> result;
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
          : productAsrRepository.findAllByProductIdIn(productIdList, pageable);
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
          : productAsrRepository.findAllByProductIdIn(productIdList, pageable);
    } else {
      result = productAsrRepository.findAll(pageable);
    }
    if (result.isEmpty()) {
      return ResultTool.success(List.of());
    }
    return ResultTool.success(productAsrResponsePage(result).getContent());
  }

  @Override
  public JsonResult<?> getProductAsrPage(String token, int pageNum, int pageSize,
      Integer productId) {
    if (pageNum < 1 || pageSize < 1 || productId != null && productId < 1
        || (long) (pageNum - 1) * pageSize > Integer.MAX_VALUE) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    String tokenDeal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(tokenDeal);
    String username = JwtTokenUtil.getUsername(tokenDeal);
    Pageable pageable = PageRequest.of(pageNum - 1, pageSize, Sort.by(Sort.Direction.ASC, "id"));
    Page<ProductAsrResponse> result;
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
        result = emptyProductAsrPage(pageable);
      } else {
        Page<ProductAsrEntity> productAsrEntityList =
            productAsrRepository.findAllByProductIdIn(productIdList, pageable);
        result = productAsrResponsePage(productAsrEntityList);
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
        result = emptyProductAsrPage(pageable);
      } else {
        Page<ProductAsrEntity> productAsrEntityList =
            productAsrRepository.findAllByProductIdIn(productIdList, pageable);
        result = productAsrResponsePage(productAsrEntityList);
      }
    } else {
      Page<ProductAsrEntity> productAsrEntityList;
      if (productId == null) {
        productAsrEntityList = productAsrRepository.findAll(pageable);
      } else {
        productAsrEntityList =
            productAsrRepository.findAllByProductId(productId, pageable);
      }
      result = productAsrResponsePage(productAsrEntityList);
    }
    return ResultTool.success(result);
  }

  private Page<ProductAsrResponse> productAsrResponsePage(
      Page<ProductAsrEntity> productAsrEntityList) {
    List<Integer> productIdList = productAsrEntityList.stream()
        .map(ProductAsrEntity::getProductId)
        .distinct()
        .toList();
    Map<Integer, String> productIdMap = productIdList.isEmpty() ? Map.of()
        : productRepository.findAllByIdIn(productIdList).stream()
            .filter(product -> product.getProductName() != null)
            .collect(Collectors.toMap(ProductEntity::getId, ProductEntity::getProductName));
    return productAsrEntityList.map(productAsrEntity -> new ProductAsrResponse(
        productAsrEntity.getId(),
        productAsrEntity.getProviderName(),
        productAsrEntity.getAsrName(),
        productIdMap.get(productAsrEntity.getProductId()),
        productAsrEntity.getProductId()));
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> addProductAsr(ProductAsrParam param) {
    if (productRepository.findAllById(param.getProductId()).isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    if (!productAsrRepository.findAllByProductId(param.getProductId()).isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    if (!param.getAsrName().equals("dashscope") && !param.getAsrName().equals("funasr")
        && !AsrServiceFactory.DASHSCOPE_SHORT.equals(param.getAsrName())) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    if (!param.getProviderName().equals("default")) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    ProductAsrEntity productAsrEntity = new ProductAsrEntity();
    productAsrEntity.setAsrName(param.getAsrName());
    productAsrEntity.setProviderName(param.getProviderName());
    productAsrEntity.setProductId(param.getProductId());
    var result = productAsrRepository.save(productAsrEntity);
    return ResultTool.success(result);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> updateProductAsr(ProductAsrParam param) {
    var productAsrEntityList = productAsrRepository.findAllByProductId(param.getProductId());
    if (productAsrEntityList.isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    if (!param.getAsrName().equals("dashscope") && !param.getAsrName().equals("funasr")
        && !AsrServiceFactory.DASHSCOPE_SHORT.equals(param.getAsrName())) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    if (!param.getProviderName().equals("default")) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    ProductAsrEntity productAsrEntity = new ProductAsrEntity();
    productAsrEntity.setId(productAsrEntityList.getFirst().getId());
    productAsrEntity.setAsrName(param.getAsrName());
    productAsrEntity.setProviderName(param.getProviderName());
    productAsrEntity.setProductId(param.getProductId());
    var result = productAsrRepository.save(productAsrEntity);
    return ResultTool.success(result);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteProductAsr(int id) {
    List<ProductAsrEntity> productAsrEntityList = productAsrRepository.findAllById(id);
    if (productAsrEntityList.isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    var result = productAsrRepository.deleteAllById(id);
    return ResultTool.success(result);
  }

  private Page<ProductAsrResponse> emptyProductAsrPage(Pageable pageable) {
    return new PageImpl<>(List.of(), pageable, 0);
  }
}
