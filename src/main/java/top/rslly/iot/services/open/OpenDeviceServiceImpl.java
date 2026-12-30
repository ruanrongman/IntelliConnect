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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.*;
import top.rslly.iot.param.request.OpenApiRequest.*;
import top.rslly.iot.param.request.ProductRole;
import top.rslly.iot.param.response.OpenApiResponse.DeviceView;
import top.rslly.iot.services.agent.*;
import top.rslly.iot.utility.OpenCredentials;
import top.rslly.iot.utility.ai.voice.VoiceTimbre;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultTool;

@Service
@RequiredArgsConstructor
public class OpenDeviceServiceImpl implements OpenDeviceService {
  private final OpenAccessService access;
  private final OpenCatalogService catalog;
  private final ApiApplicationService applications;
  private final OtaXiaozhiRepository devices;
  private final OtaXiaozhiServiceImpl ota;
  private final DeviceTokenService tokens;
  private final ApiActivationRepository tickets;

  @Override
  public JsonResult<?> devices(int app, Pageable page) {
    return ResultTool.success(
        devices.findAllByProductIdIn(access.ids(app), page).map(DeviceView::of));
  }

  @Override
  public JsonResult<?> device(int app, int id) {
    return ResultTool.success(loadDevice(app, id));
  }

  private DeviceView loadDevice(int app, int id) {
    var current = devices.findAllById(id).stream().findFirst()
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    access.requireProduct(app, current.getProductId());
    return DeviceView.of(current);
  }

  @Override
  public JsonResult<?> stats(int app) {
    var ids = access.ids(app);
    return ResultTool.success(Map.of("total", access.deviceCount(ids), "connected",
        devices.countByProductIdInAndStatus(ids, "connected")));
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> bind(int app, Binding request) {
    var application = access.lock(app);
    int product = catalog.loadAgentView(app, request.getAgentId()).getProductId();
    access.checkCapacity(application, 1);
    var pair = tokens.consume(request.getCode()).filter(p -> p.getClientDigest() != null)
        .orElseThrow(() -> new ResponseStatusException(BAD_REQUEST, "激活码无效或设备缺少 Client-Id"));
    return ResultTool.success(save(app, product, request.getNickName(), pair));
  }

  private DeviceView save(int app, int product, String name, DeviceTokenService.Pairing pair) {
    try {
      var result = ota.bindApplication(app, product, name, pair);
      if (!result.getSuccess())
        throw new ResponseStatusException(CONFLICT, "设备已绑定");
      devices.flush();
      return DeviceView.of((OtaXiaozhiEntity) result.getData());
    } catch (DataIntegrityViolationException e) {
      throw new ResponseStatusException(CONFLICT, "设备已绑定");
    }
  }

  @Override
  public JsonResult<?> unbind(int app, int id) {
    var device = loadDevice(app, id);
    return ota.unbound(device.getId()).getSuccess() ? ResultTool.success() : ResultTool.fail();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> rename(int app, int id, String nickName) {
    var existing = loadDevice(app, id);
    return ota.otaUpdate(existing.getId(), nickName).getSuccess() ? ResultTool.success()
        : ResultTool.fail();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> activate(Activation request) {
    String deviceId = request.getDeviceId().strip();
    var ticket = tickets.findLockedByDigest(OpenCredentials.digest(request.getTicket()))
        .filter(t -> t.getUsedAt() == null && t.getExpiresAt().isAfter(Instant.now())
            && t.getDeviceId().equals(deviceId))
        .orElseThrow(() -> new ResponseStatusException(UNAUTHORIZED));
    ticket.setUsedAt(Instant.now());
    var app = applications.createHardwareApplication(
        new Application("Device " + ticket.getId(), 1, 1, 1000),
        ticket.getCreatedBy());
    ProductRole role = new ProductRole();
    role.setAssistantName("小智");
    role.setUserName("主人");
    role.setRole("智能助手");
    role.setRoleIntroduction("你是一名智能助手。");
    role.setVoice(VoiceTimbre.CosyVoiceV3FlashLongXiaoChun.getTimbre());
    var agent = catalog.createAgentView(app.getId(), role);
    var device = save(app.getId(), agent.getProductId(), role.getAssistantName(),
        new DeviceTokenService.Pairing(deviceId,
            OpenCredentials.digest(request.getClientId())));
    var issued =
        applications.issueHardwareKey(app, new Key("设备配置", Set.of("product:read", "agent:read",
            "agent:write", "voice:read", "voice:write", "device:read", "ota:read"), 30, null));
    return ResultTool.success(Map.of("appId", app.getId(), "agentId", agent.getAgentId(),
        "productId", agent.getProductId(), "bindingId", device.getId(), "apiKey",
        issued.getSecret()));
  }
}
