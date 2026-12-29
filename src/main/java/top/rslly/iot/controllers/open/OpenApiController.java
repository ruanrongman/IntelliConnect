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
package top.rslly.iot.controllers.open;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import top.rslly.iot.param.request.OpenApiRequest.*;
import top.rslly.iot.param.request.ProductRole;
import top.rslly.iot.param.request.ProductLlmModel;
import top.rslly.iot.param.request.ProductVoiceDiy;
import top.rslly.iot.services.open.*;
import top.rslly.iot.utility.result.*;

@RestController
@RequestMapping("/open/v1")
@RequiredArgsConstructor
public class OpenApiController {
  private final OpenCatalogService catalog;
  private final OpenDeviceService devices;
  private final OpenFirmwareService ota;

  public record Voice(@NotBlank @Size(max = 255) String voice) {}

  public record Unbind(@Positive int id) {}

  public record Rename(@NotBlank @Size(max = 80) String nickName) {}

  @PostMapping("/activate")
  public JsonResult<?> activate(@Valid @RequestBody Activation body) {
    return ResultTool.success(devices.activate(body));
  }

  @GetMapping("/me")
  @PreAuthorize("isAuthenticated()")
  public JsonResult<?> getMe(@AuthenticationPrincipal OpenIdentity actor) {
    return ResultTool.success(catalog.info(actor));
  }

  @GetMapping("/permissions")
  @PreAuthorize("isAuthenticated()")
  public JsonResult<?> getPermissions(@AuthenticationPrincipal OpenIdentity actor) {
    return ResultTool.success(actor.scopes());
  }

  @GetMapping("/usage")
  @PreAuthorize("isAuthenticated()")
  public JsonResult<?> getUsage(@AuthenticationPrincipal OpenIdentity actor) {
    return ResultTool.success(catalog.usage(actor));
  }

  @GetMapping("/products")
  @PreAuthorize("hasAuthority('product:read')")
  public JsonResult<?> getProducts(@AuthenticationPrincipal OpenIdentity actor,
      @RequestParam(defaultValue = "1") @Min(1) int pageNum,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int pageSize) {
    return ResultTool.success(catalog.products(actor.applicationId(),
        PageRequest.of(pageNum - 1, pageSize, Sort.by("id").descending())));
  }

  @GetMapping("/products/{id}")
  @PreAuthorize("hasAuthority('product:read')")
  public JsonResult<?> getProductsById(@AuthenticationPrincipal OpenIdentity actor,
      @PathVariable int id) {
    return ResultTool.success(catalog.product(actor.applicationId(), id));
  }

  @PostMapping("/products")
  @PreAuthorize("hasAuthority('product:write')")
  public JsonResult<?> postProducts(@AuthenticationPrincipal OpenIdentity actor,
      @Valid @RequestBody Product body) {
    return ResultTool.success(catalog.createProduct(actor.applicationId(), body.name()));
  }

  @GetMapping("/agents")
  @PreAuthorize("hasAuthority('agent:read')")
  public JsonResult<?> getAgents(@AuthenticationPrincipal OpenIdentity actor,
      @RequestParam(defaultValue = "1") @Min(1) int pageNum,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int pageSize) {
    return ResultTool.success(catalog.agents(actor.applicationId(),
        PageRequest.of(pageNum - 1, pageSize, Sort.by("id").descending())));
  }

  @GetMapping("/agents/{id}")
  @PreAuthorize("hasAuthority('agent:read')")
  public JsonResult<?> getAgentsById(@AuthenticationPrincipal OpenIdentity actor,
      @PathVariable int id) {
    return ResultTool.success(catalog.agent(actor.applicationId(), id));
  }

  @PostMapping("/agents")
  @PreAuthorize("hasAuthority('agent:write') and (#body.productId > 0 or hasAuthority('product:write'))")
  public JsonResult<?> postAgents(@AuthenticationPrincipal OpenIdentity actor,
      @Valid @RequestBody ProductRole body) {
    return ResultTool.success(catalog.createAgent(actor.applicationId(), body));
  }

  @PutMapping("/agents/{id}")
  @PreAuthorize("hasAuthority('agent:write')")
  public JsonResult<?> putAgentsById(@AuthenticationPrincipal OpenIdentity actor,
      @PathVariable int id,
      @Valid @RequestBody ProductRole body) {
    return ResultTool.success(catalog.updateAgent(actor, id, body));
  }

  @DeleteMapping("/agents/{id}")
  @PreAuthorize("hasAuthority('agent:delete')")
  public JsonResult<?> deleteAgentsById(@AuthenticationPrincipal OpenIdentity actor,
      @PathVariable int id) {
    return catalog.deleteAgent(actor.applicationId(), id);
  }

  @GetMapping("/voices")
  @PreAuthorize("hasAuthority('voice:read')")
  public JsonResult<?> getVoices(@AuthenticationPrincipal OpenIdentity actor) {
    return ResultTool.success(catalog.voices());
  }

  @GetMapping("/models")
  @PreAuthorize("hasAuthority('model:read')")
  public JsonResult<?> getModels(@AuthenticationPrincipal OpenIdentity actor) {
    return ResultTool.success(catalog.models());
  }

  @PutMapping("/agents/{id}/voice")
  @PreAuthorize("hasAuthority('voice:write')")
  public JsonResult<?> putAgentsByIdVoice(@AuthenticationPrincipal OpenIdentity actor,
      @PathVariable int id,
      @Valid @RequestBody Voice body) {
    return catalog.voice(actor.applicationId(), id, body.voice());
  }

  @PutMapping("/agents/{id}/voice-settings")
  @PreAuthorize("hasAuthority('voice:write')")
  public JsonResult<?> putAgentsByIdVoiceSettings(@AuthenticationPrincipal OpenIdentity actor,
      @PathVariable int id,
      @Valid @RequestBody ProductVoiceDiy body) {
    return catalog.settings(actor.applicationId(), id, body);
  }

  @PutMapping("/agents/{id}/model")
  @PreAuthorize("hasAuthority('model:write')")
  public JsonResult<?> putAgentsByIdModel(@AuthenticationPrincipal OpenIdentity actor,
      @PathVariable int id,
      @Valid @RequestBody ProductLlmModel body) {
    return catalog.model(actor.applicationId(), id, body);
  }

  @GetMapping("/devices")
  @PreAuthorize("hasAuthority('device:read')")
  public JsonResult<?> getDevices(@AuthenticationPrincipal OpenIdentity actor,
      @RequestParam(defaultValue = "1") @Min(1) int pageNum,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int pageSize) {
    return ResultTool.success(devices.devices(actor.applicationId(),
        PageRequest.of(pageNum - 1, pageSize, Sort.by("id").descending())));
  }

  @GetMapping("/devices/{id}")
  @PreAuthorize("hasAuthority('device:read')")
  public JsonResult<?> getDevicesById(@AuthenticationPrincipal OpenIdentity actor,
      @PathVariable int id) {
    return ResultTool.success(devices.device(actor.applicationId(), id));
  }

  @PutMapping("/devices/{id}")
  @PreAuthorize("hasAuthority('device:write')")
  public JsonResult<?> rename(@AuthenticationPrincipal OpenIdentity actor, @PathVariable int id,
      @Valid @RequestBody Rename request) {
    return devices.rename(actor.applicationId(), id, request.nickName());
  }

  @GetMapping("/devices/stats")
  @PreAuthorize("hasAuthority('device:read')")
  public JsonResult<?> getDevicesStats(@AuthenticationPrincipal OpenIdentity actor) {
    return ResultTool.success(devices.stats(actor.applicationId()));
  }

  @PostMapping("/devices/bind")
  @PreAuthorize("hasAuthority('device:bind')")
  public JsonResult<?> postDevicesBind(@AuthenticationPrincipal OpenIdentity actor,
      @Valid @RequestBody Binding body) {
    return ResultTool.success(devices.bind(actor.applicationId(), body));
  }

  @PostMapping("/devices/unbind")
  @PreAuthorize("hasAuthority('device:unbind')")
  public JsonResult<?> postDevicesUnbind(@AuthenticationPrincipal OpenIdentity actor,
      @Valid @RequestBody Unbind body) {
    return devices.unbind(actor.applicationId(), body.id());
  }

  @GetMapping("/firmwares")
  @PreAuthorize("hasAuthority('ota:read')")
  public JsonResult<?> getFirmwares(@AuthenticationPrincipal OpenIdentity actor,
      @RequestParam(defaultValue = "1") @Min(1) int pageNum,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int pageSize) {
    return ResultTool.success(ota.list(actor.applicationId(),
        PageRequest.of(pageNum - 1, pageSize, Sort.by("id").descending())));
  }

  @GetMapping("/firmwares/{id}")
  @PreAuthorize("hasAuthority('ota:read')")
  public JsonResult<?> getFirmwaresById(@AuthenticationPrincipal OpenIdentity actor,
      @PathVariable int id) {
    return ResultTool.success(ota.get(actor.applicationId(), id));
  }

  @PostMapping("/firmwares")
  @PreAuthorize("hasAuthority('ota:upload')")
  public JsonResult<?> postFirmwares(@AuthenticationPrincipal OpenIdentity actor,
      @RequestParam int productId,
      @RequestParam @NotBlank @Size(max = 128) String name,
      @RequestPart("file") MultipartFile file) {
    return ResultTool.success(ota.upload(actor.applicationId(), productId, name.strip(), file));
  }

  @DeleteMapping("/firmwares/{id}")
  @PreAuthorize("hasAuthority('ota:delete')")
  public JsonResult<?> deleteFirmwaresById(@AuthenticationPrincipal OpenIdentity actor,
      @PathVariable int id) {
    return ota.delete(actor.applicationId(), id);
  }

  @PostMapping("/ota/publish")
  @PreAuthorize("hasAuthority('ota:publish')")
  public JsonResult<?> postOtaPublish(@AuthenticationPrincipal OpenIdentity actor,
      @Valid @RequestBody FirmwareRelease body) {
    return ota.publish(actor.applicationId(), body);
  }

  @GetMapping("/ota/releases")
  @PreAuthorize("hasAuthority('ota:read')")
  public JsonResult<?> getOtaReleases(@AuthenticationPrincipal OpenIdentity actor,
      @RequestParam(defaultValue = "1") @Min(1) int pageNum,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int pageSize) {
    return ResultTool.success(ota.releases(actor.applicationId(),
        PageRequest.of(pageNum - 1, pageSize, Sort.by("id").descending())));
  }

  @DeleteMapping("/ota/releases/{id}")
  @PreAuthorize("hasAuthority('ota:publish')")
  public JsonResult<?> deleteOtaReleasesById(@AuthenticationPrincipal OpenIdentity actor,
      @PathVariable int id) {
    return ota.cancel(actor.applicationId(), id);
  }
}
