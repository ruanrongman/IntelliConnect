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
package top.rslly.iot.services.open;

import static org.springframework.http.HttpStatus.*;

import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.*;
import top.rslly.iot.param.response.OpenApiResponse.ProductView;
import top.rslly.iot.param.response.OpenApiResponse.ProviderView;
import top.rslly.iot.utility.OpenCredentials;

@Service
@RequiredArgsConstructor
public class OpenAccessServiceImpl implements OpenAccessService {
  private final ApiKeyRepository keys;
  private final UserRepository users;
  private final UserProductBindRepository userProducts;
  @Value("${product-limit:20}")
  private int productLimit;
  private final ApiApplicationRepository apps;
  private final ApiApplicationProductBindRepository binds;
  private final ApiApplicationProviderRepository providerBinds;
  private final LlmProviderInformationRepository providers;
  private final OtaXiaozhiRepository devices;
  private final ProductRepository products;
  private final ApiAccessLogRepository logs;

  @Override
  @Transactional(readOnly = true)
  public Optional<OpenIdentity> authenticate(String header) {
    if (header == null || !header.matches("Bearer ic_sk_[A-Za-z0-9_-]{43}"))
      return Optional.empty();
    return keys.findByDigest(OpenCredentials.digest(header.substring(7)))
        .filter(key -> key.isEnabled() && !key.isRevoked()
            && (key.getExpiresAt() == null || key.getExpiresAt().isAfter(Instant.now())))
        .flatMap(
            key -> apps.findById(key.getApplicationId()).filter(ApiApplicationEntity::isEnabled)
                .filter(
                    app -> app.getOwnerUserId() == null || users.existsById(app.getOwnerUserId()))
                .map(app -> new OpenIdentity(app.getId(), key.getId(),
                    Set.copyOf(Arrays.asList(key.getScopes().split(","))), app.getDailyLimit(),
                    key.getRequestsPerMinute())));
  }

  @Override
  public void log(OpenIdentity actor, String method, String route, int status, long duration) {
    var log = new ApiAccessLogEntity();
    log.setApplicationId(actor.applicationId());
    log.setKeyId(actor.keyId());
    log.setMethod(method);
    log.setRoute(route);
    log.setStatus(status);
    log.setDurationMs(duration);
    logs.save(log);
  }

  @Override
  public List<Integer> ids(int appId) {
    return binds.findAuthorizedProductIds(appId);
  }

  @Override
  public long deviceCount(List<Integer> ids) {
    return ids.isEmpty() ? 0 : devices.countByProductIdIn(ids);
  }

  @Override
  public void requireProduct(int appId, int productId) {
    if (!ids(appId).contains(productId))
      throw new ResponseStatusException(NOT_FOUND);
  }

  @Override
  public ApiApplicationEntity lock(int id) {
    return apps.findLockedById(id).orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
  }

  @Override
  public void checkCapacity(ApiApplicationEntity app, int additionalDevices) {
    var ids = ids(app.getId());
    if (deviceCount(ids) + additionalDevices > app.getDeviceLimit())
      throw new ResponseStatusException(CONFLICT, "设备数量已达上限");
  }

  @Override
  public List<ProductView> choices(UserEntity owner) {
    var productIds = userProducts.findAllByUserId(owner.getId()).stream()
        .map(UserProductBindEntity::getProductId).toList();
    return products.findAllByIdIn(productIds).stream().map(ProductView::of).toList();
  }

  // Only called for a newly inserted product in the caller's transaction.
  @Override
  public void grantNewProduct(ApiApplicationEntity app, int productId) {
    if (app.getOwnerUserId() != null) {
      var owner = users.findLockedById(app.getOwnerUserId())
          .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
      if (!"admin".equals(owner.getRole())) {
        if (userProducts.countByUserId(owner.getId()) >= productLimit)
          throw new ResponseStatusException(CONFLICT, "账号产品数量已达上限");
        var binding = new UserProductBindEntity();
        binding.setUserId(owner.getId());
        binding.setProductId(productId);
        userProducts.save(binding);
      }
    }
    bind(app.getId(), productId);
  }

  @Override
  public void grant(ApiApplicationEntity app, UserEntity account, int productId) {
    if (!"admin".equals(account.getRole())
        && userProducts.findLockedByUserIdAndProductId(account.getId(), productId).isEmpty())
      throw new ResponseStatusException(NOT_FOUND);
    if (products.findLockedById(productId).isEmpty())
      throw new ResponseStatusException(NOT_FOUND);
    if (binds.existsByApplicationIdAndProductId(app.getId(), productId))
      return;
    var authorized = ids(app.getId());
    if (authorized.size() >= app.getProductLimit())
      throw new ResponseStatusException(CONFLICT, "产品数量已达上限");
    if (deviceCount(authorized) + deviceCount(List.of(productId)) > app.getDeviceLimit())
      throw new ResponseStatusException(CONFLICT, "设备数量已达上限");
    bind(app.getId(), productId);
  }

  private void bind(int appId, int productId) {
    var bind = new ApiApplicationProductBindEntity();
    bind.setApplicationId(appId);
    bind.setProductId(productId);
    binds.save(bind);
  }

  @Override
  public void revokeGrant(int appId, int productId) {
    binds.deleteByApplicationIdAndProductId(appId, productId);
  }

  @Override
  public List<Integer> providerIds(int appId) {
    return providerBinds.findAuthorizedProviderIds(appId);
  }

  @Override
  public void requireProvider(int appId, int providerId) {
    if (!providerIds(appId).contains(providerId))
      throw new ResponseStatusException(FORBIDDEN, "供应商未授权或无权访问");
  }

  @Override
  public List<ProviderView> authorizedProviders(int appId) {
    var ids = providerIds(appId);
    return ids.isEmpty() ? List.of()
        : providers.findAllByIdIn(ids).stream().map(ProviderView::of).toList();
  }

  @Override
  public List<ProviderView> providerChoices(UserEntity account) {
    List<LlmProviderInformationEntity> list = "admin".equals(account.getRole())
        ? providers.findAll()
        : providers.findAllByUserName(account.getUsername());
    return list.stream().map(ProviderView::of).toList();
  }

  @Override
  public void grantProvider(ApiApplicationEntity app, UserEntity account, int providerId) {
    var providerList = providers.findAllById(providerId);
    if (providerList.isEmpty())
      throw new ResponseStatusException(NOT_FOUND, "供应商不存在");
    var provider = providerList.getFirst();
    if (!"admin".equals(account.getRole())
        && !Objects.equals(account.getUsername(), provider.getUserName()))
      throw new ResponseStatusException(NOT_FOUND, "供应商不存在");
    var existing = providerBinds.findByApplicationIdAndProviderId(app.getId(), providerId);
    if (existing.isPresent()) {
      var entity = existing.get();
      if (!entity.isEnabled()) {
        entity.setEnabled(true);
        providerBinds.save(entity);
      }
      return;
    }
    var bind = new ApiApplicationProviderEntity();
    bind.setApplicationId(app.getId());
    bind.setProviderId(providerId);
    bind.setEnabled(true);
    providerBinds.save(bind);
  }

  @Override
  public void revokeProviderGrant(int appId, int providerId) {
    providerBinds.findByApplicationIdAndProviderId(appId, providerId).ifPresent(entity -> {
      entity.setEnabled(false);
      providerBinds.save(entity);
    });
  }
}
