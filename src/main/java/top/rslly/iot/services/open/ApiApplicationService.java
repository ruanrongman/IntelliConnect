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

import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.*;
import top.rslly.iot.param.request.OpenApiRequest.*;
import top.rslly.iot.utility.OpenCredentials;

@Service
@RequiredArgsConstructor
public class ApiApplicationService {
  private final UserRepository users;
  private final ApiKeyRepository keys;
  private final ApiApplicationRepository apps;
  private final ApiActivationRepository tickets;
  private final ApiAccessLogRepository logs;
  private final OpenAccessService access;

  public record Issued(int id, String secret) {
    @Override
    public String toString() {
      return "Issued[id=" + id + "]";
    }
  }

  private UserEntity currentAccount() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    var matches = users.findAllByUsername(auth.getName());
    if (matches.size() != 1 || auth.getAuthorities().stream()
        .noneMatch(a -> a.getAuthority().equals("ROLE_" + matches.getFirst().getRole())))
      throw new ResponseStatusException(FORBIDDEN);
    return matches.getFirst();
  }

  private boolean isAdmin(UserEntity account) {
    return "admin".equals(account.getRole());
  }

  private ApiApplicationEntity managed(UserEntity account, int id, boolean lock) {
    var app = (lock ? apps.findLockedById(id) : apps.findById(id))
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    if (app.getOwnerUserId() == null ? !isAdmin(account) : app.getOwnerUserId() != account.getId())
      throw new ResponseStatusException(NOT_FOUND);
    return app;
  }

  public Page<ApiApplicationEntity> applications(int page, int size) {
    var account = currentAccount();
    var pageable = PageRequest.of(page - 1, size, Sort.by("id").descending());
    return isAdmin(account)
        ? apps.findAllByOwnerUserIdOrOwnerUserIdIsNull(account.getId(), pageable)
        : apps.findAllByOwnerUserId(account.getId(), pageable);
  }

  public Map<String, Object> details(int id) {
    var account = currentAccount();
    var app = managed(account, id, false);
    var ids = access.ids(id);
    return Map.of("application", app, "keys", keys.findAllByApplicationIdOrderByIdDesc(id),
        "productIds", ids, "products", isAdmin(account) ? List.of() : access.choices(account),
        "deviceCount", access.deviceCount(ids), "scopes",
        new TreeSet<>(OpenIdentity.SCOPES));
  }

  public Page<ApiAccessLogEntity> logs(int id, int page, int size) {
    managed(currentAccount(), id, false);
    return logs.findAllByApplicationIdOrderByIdDesc(id, PageRequest.of(page - 1, size));
  }

  @Transactional
  public ApiApplicationEntity create(Application request) {
    var account = currentAccount();
    if (!isAdmin(account)) {
      if (request.productLimit() > Application.MAX_PRODUCTS
          || request.deviceLimit() > Application.MAX_DEVICES
          || request.dailyLimit() > Application.MAX_DAILY_REQUESTS)
        throw new ResponseStatusException(BAD_REQUEST, "超出自助应用额度");
      users.findLockedById(account.getId())
          .orElseThrow(() -> new ResponseStatusException(FORBIDDEN));
      if (apps.countByOwnerUserId(account.getId()) >= Application.MAX_APPLICATIONS)
        throw new ResponseStatusException(CONFLICT, "自助应用数量已达上限");
    }
    return save(request, account.getId(), account.getUsername());
  }

  ApiApplicationEntity createHardwareApplication(Application request, String creator) {
    return save(request, null, creator);
  }

  private ApiApplicationEntity save(Application request, Integer ownerId, String creator) {
    var app = new ApiApplicationEntity();
    app.setOwnerUserId(ownerId);
    app.setName(request.name().strip());
    app.setProductLimit(request.productLimit());
    app.setDeviceLimit(request.deviceLimit());
    app.setDailyLimit(request.dailyLimit());
    app.setCreatedBy(creator);
    return apps.save(app);
  }

  @Transactional
  public void enable(int id, boolean enabled) {
    managed(currentAccount(), id, true).setEnabled(enabled);
  }

  @Transactional
  public void grant(int id, int productId) {
    var account = currentAccount();
    access.grant(managed(account, id, true), account, productId);
  }

  @Transactional
  public void revokeGrant(int id, int productId) {
    managed(currentAccount(), id, true);
    access.revokeGrant(id, productId);
  }

  @Transactional
  public Issued issue(int id, Key request) {
    var account = currentAccount();
    var app = managed(account, id, true);
    if (!isAdmin(account)) {
      if (request.requestsPerMinute() > 60)
        throw new ResponseStatusException(BAD_REQUEST, "超出自助密钥分钟限额");
      if (keys.countByApplicationIdAndRevokedFalse(app.getId()) >= Key.MAX_ACTIVE_KEYS)
        throw new ResponseStatusException(CONFLICT, "应用密钥数量已达上限");
    }
    return issueKey(app, request);
  }

  Issued issueHardwareKey(ApiApplicationEntity app, Key request) {
    if (app.getOwnerUserId() != null)
      throw new ResponseStatusException(FORBIDDEN);
    return issueKey(app, request);
  }

  private Issued issueKey(ApiApplicationEntity app, Key request) {
    if (!app.isEnabled())
      throw new ResponseStatusException(CONFLICT, "应用已停用");
    if (!OpenIdentity.SCOPES.containsAll(request.scopes()))
      throw new ResponseStatusException(BAD_REQUEST, "未知权限");
    String raw = OpenCredentials.generate("ic_sk_");
    var key = new ApiKeyEntity();
    key.setApplicationId(app.getId());
    key.setName(request.name().strip());
    key.setPrefix(raw.substring(0, 14));
    key.setDigest(OpenCredentials.digest(raw));
    key.setExpiresAt(request.expiresAt());
    key.setRequestsPerMinute(request.requestsPerMinute());
    key.setScopes(String.join(",", new TreeSet<>(request.scopes())));
    return new Issued(keys.save(key).getId(), raw);
  }

  public enum State {
    ENABLE,
    DISABLE,
    REVOKE
  }

  @Transactional
  public void change(int id, int keyId, State state) {
    managed(currentAccount(), id, true);
    var key = keys.findById(keyId).filter(k -> k.getApplicationId() == id)
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    if (key.isRevoked())
      throw new ResponseStatusException(CONFLICT, "密钥已撤销");
    key.setEnabled(state == State.ENABLE);
    key.setRevoked(state == State.REVOKE);
  }

  @Transactional
  public Issued ticket(Ticket request, String admin) {
    String raw = OpenCredentials.generate("ic_act_");
    var ticket = new ApiActivationEntity();
    ticket.setDeviceId(request.deviceId().strip());
    ticket.setDigest(OpenCredentials.digest(raw));
    ticket.setExpiresAt(request.expiresAt());
    ticket.setCreatedBy(admin);
    return new Issued(tickets.save(ticket).getId(), raw);
  }
}
