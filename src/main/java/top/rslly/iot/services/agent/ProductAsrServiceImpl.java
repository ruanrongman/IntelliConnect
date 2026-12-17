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
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.annotation.Transactional;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.ProductAsrEntity;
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
    return getProductAsr(token, Pageable.unpaged(), null);
  }

  @Override
  @Transactional(readOnly = true)
  public JsonResult<?> getProductAsrPage(String token, int pageNum, int pageSize,
      Integer productId) {
    if (pageNum < 1 || pageSize < 1
        || (productId != null && productId < 1)
        || (long) (pageNum - 1) * pageSize > Integer.MAX_VALUE) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    Pageable pageable = PageRequest.of(pageNum - 1, pageSize, Sort.by("id"));
    return getProductAsr(token, pageable, productId);
  }

  private JsonResult<?> getProductAsr(String token, Pageable pageable, Integer productId) {
    String tokenDeal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(tokenDeal);
    String username = JwtTokenUtil.getUsername(tokenDeal);
    boolean admin = "[ROLE_admin]".equals(role);
    List<Integer> productIds = List.of();
    if ("ROLE_wx_user".equals(role)) {
      var users = wxUserRepository.findAllByName(username);
      if (users.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      var user = users.getFirst();
      productIds =
          wxProductBindRepository.findAllByAppidAndOpenid(user.getAppid(), user.getOpenid())
              .stream().map(WxProductBindEntity::getProductId).distinct().toList();
    } else if (!admin) {
      var users = userRepository.findAllByUsername(username);
      if (users.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      productIds = userProductBindRepository.findAllByUserId(users.getFirst().getId())
          .stream().map(UserProductBindEntity::getProductId).distinct().toList();
    }

    if (productId != null) {
      productIds = admin || productIds.contains(productId) ? List.of(productId) : List.of();
    }

    Page<ProductAsrEntity> entries;
    if (admin && productId == null) {
      entries = productAsrRepository.findAll(pageable);
    } else {
      entries = productIds.isEmpty() ? Page.empty(pageable)
          : productAsrRepository.findAllByProductIdIn(productIds, pageable);
    }
    if (entries.isEmpty()) {
      return ResultTool.success(pageable.isPaged() ? entries : List.of());
    }
    List<Integer> pageProductIds = entries.stream().map(ProductAsrEntity::getProductId)
        .distinct().toList();
    Map<Integer, String> productNames = productRepository.findAllByIdIn(pageProductIds).stream()
        .filter(product -> product.getProductName() != null)
        .collect(Collectors.toMap(ProductEntity::getId, ProductEntity::getProductName));
    Page<ProductAsrResponse> result =
        entries.map(entry -> new ProductAsrResponse(entry.getId(), entry.getProviderName(),
            entry.getAsrName(), productNames.get(entry.getProductId()), entry.getProductId()));
    return ResultTool.success(pageable.isPaged() ? result : result.getContent());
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
}
