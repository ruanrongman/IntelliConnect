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

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.annotation.Transactional;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.ProductRouterSetEntity;
import top.rslly.iot.models.WxProductBindEntity;
import top.rslly.iot.models.UserProductBindEntity;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.param.response.ProductRouterSetResponse;
import top.rslly.iot.param.request.ProductRouterSet;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.RedisUtil;
import top.rslly.iot.utility.ShortTtlCache;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import jakarta.annotation.Resource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class ProductRouterSetServiceImpl implements ProductRouterSetService {
  @Resource
  private ProductRouterSetRepository productRouterSetRepository;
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
  @Resource
  private WxProductActiveRepository wxProductActiveRepository;
  @Resource
  private OtaXiaozhiRepository otaXiaozhiRepository;
  @Autowired
  private RedisUtil redisUtil;
  @Value("${ai.metadata-cache.ttl-ms:30000}")
  private long metadataCacheTtlMs;
  private final ShortTtlCache<Integer, List<ProductRouterSetEntity>> routerSetCache =
      new ShortTtlCache<>(1024);

  @Override
  public List<ProductRouterSetEntity> findAllById(int id) {
    return productRouterSetRepository.findAllById(id);
  }

  @Override
  public List<ProductRouterSetEntity> findAllByProductId(int productId) {
    List<ProductRouterSetEntity> cached = routerSetCache.getOrLoad(productId, metadataCacheTtlMs,
        () -> List.copyOf(productRouterSetRepository.findAllByProductId(productId)));
    return new ArrayList<>(cached);
  }

  @Override
  @Transactional(readOnly = true)
  public JsonResult<?> getProductRouterSet(String token) {
    return getProductRouterSet(token, Pageable.unpaged(), null);
  }

  @Override
  @Transactional(readOnly = true)
  public JsonResult<?> getProductRouterSetPage(String token, int pageNum, int pageSize,
      Integer productId) {
    if (pageNum < 1 || pageSize < 1
        || (productId != null && productId < 1)
        || (long) (pageNum - 1) * pageSize > Integer.MAX_VALUE) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    Pageable pageable = PageRequest.of(pageNum - 1, pageSize, Sort.by("id"));
    return getProductRouterSet(token, pageable, productId);
  }

  private JsonResult<?> getProductRouterSet(String token, Pageable pageable, Integer productId) {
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

    Page<ProductRouterSetEntity> entries;
    if (admin && productId == null) {
      entries = productRouterSetRepository.findAll(pageable);
    } else {
      entries = productIds.isEmpty() ? Page.empty(pageable)
          : productRouterSetRepository.findAllByProductIdIn(productIds, pageable);
    }
    if (entries.isEmpty()) {
      return ResultTool.success(pageable.isPaged() ? entries : List.of());
    }
    List<Integer> pageProductIds = entries.stream().map(ProductRouterSetEntity::getProductId)
        .distinct().toList();
    Map<Integer, String> productNames = productRepository.findAllByIdIn(pageProductIds).stream()
        .filter(product -> product.getProductName() != null)
        .collect(Collectors.toMap(ProductEntity::getId, ProductEntity::getProductName));
    Page<ProductRouterSetResponse> result =
        entries.map(entry -> new ProductRouterSetResponse(entry.getId(), entry.getProductId(),
            productNames.get(entry.getProductId()), entry.getPrompt()));
    return ResultTool.success(pageable.isPaged() ? result : result.getContent());
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> postProductRouterSet(ProductRouterSet productRouterSet, boolean createOnly) {
    int productId = productRouterSet.getProductId();
    if (productRepository.findLockedById(productId).isEmpty())
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    var existing = productRouterSetRepository.findLockedByProductId(productId);
    if (!existing.isEmpty()) {
      if (createOnly)
        return ResultTool.fail(ResultCode.ENTITY_EXIST);
      return savePrompt(existing.getFirst(), productRouterSet.getPrompt());
    }
    var entity = new ProductRouterSetEntity();
    entity.setProductId(productId);
    return savePrompt(entity, productRouterSet.getPrompt());
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> updateProductRouterSet(int id, ProductRouterSet productRouterSet) {
    var existing = productRouterSetRepository.findLockedByIdAndProductId(id,
        productRouterSet.getProductId());
    if (existing.isEmpty())
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    return savePrompt(existing.get(), productRouterSet.getPrompt());
  }

  private JsonResult<?> savePrompt(ProductRouterSetEntity entity, String prompt) {
    entity.setPrompt(prompt);
    int productId = entity.getProductId();
    if (redisUtil.hasKey("memory" + "chatProduct" + productId)) {
      redisUtil.del("memory" + "chatProduct" + productId);
    }
    var otaXiaozhiEntityList = otaXiaozhiRepository.findAllByProductId(productId);
    for (var s : otaXiaozhiEntityList) {
      if (redisUtil.hasKey("memory" + "chatProduct" + productId + s.getDeviceId())) {
        redisUtil.del("memory" + "chatProduct" + productId + s.getDeviceId());
      }
    }
    var wxProductActiveEntityList = wxProductActiveRepository.findAllByProductId(productId);
    for (var s : wxProductActiveEntityList) {
      if (redisUtil.hasKey("memory" + s.getAppid() + s.getOpenid())) {
        redisUtil.del("memory" + s.getAppid() + s.getOpenid());
      }
    }
    var result = productRouterSetRepository.save(entity);
    routerSetCache.invalidate(productId);
    return ResultTool.success(result);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteProductRouterSet(int id) {
    var productRouterSetEntityList = productRouterSetRepository.findAllById(id);
    if (productRouterSetEntityList.isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    } else {
      List<ProductRouterSetEntity> result = productRouterSetRepository.deleteAllById(id);
      routerSetCache.invalidate(productRouterSetEntityList.get(0).getProductId());
      return ResultTool.success(result);
    }
  }
}
