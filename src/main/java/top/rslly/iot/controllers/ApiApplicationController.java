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
package top.rslly.iot.controllers;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import top.rslly.iot.param.request.OpenApiRequest.*;
import top.rslly.iot.services.open.*;
import top.rslly.iot.utility.result.*;

@RestController
@RequestMapping("/api/v2/open")
@PreAuthorize("hasAnyAuthority('ROLE_guest','ROLE_admin')")
@RequiredArgsConstructor
public class ApiApplicationController {
  private final ApiApplicationService applications;

  @GetMapping("/applications")
  public JsonResult<?> list(@RequestParam(defaultValue = "1") @Min(1) int page,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
    return ResultTool.success(applications.applications(page, size));
  }

  @PostMapping("/applications")
  public JsonResult<?> create(@Valid @RequestBody Application body) {
    return ResultTool.success(applications.create(body));
  }

  @GetMapping("/applications/{id}")
  public JsonResult<?> details(@PathVariable int id) {
    return ResultTool.success(applications.details(id));
  }

  @GetMapping("/applications/{id}/logs")
  public JsonResult<?> logs(@PathVariable int id,
      @RequestParam(defaultValue = "1") @Min(1) int page,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
    return ResultTool.success(applications.logs(id, page, size));
  }

  @PutMapping("/applications/{id}/enabled")
  public JsonResult<?> enable(@PathVariable int id, @RequestParam boolean enabled) {
    applications.enable(id, enabled);
    return ResultTool.success();
  }

  @PutMapping("/applications/{id}/products/{productId}")
  public JsonResult<?> grant(@PathVariable int id, @PathVariable int productId) {
    applications.grant(id, productId);
    return ResultTool.success();
  }

  @DeleteMapping("/applications/{id}/products/{productId}")
  public JsonResult<?> unbind(@PathVariable int id, @PathVariable int productId) {
    applications.revokeGrant(id, productId);
    return ResultTool.success();
  }

  @PostMapping("/applications/{id}/keys")
  public JsonResult<?> issue(@PathVariable int id, @Valid @RequestBody Key body) {
    return ResultTool.success(applications.issue(id, body));
  }

  @PutMapping("/applications/{id}/keys/{keyId}")
  public JsonResult<?> change(@PathVariable int id, @PathVariable int keyId,
      @RequestParam ApiApplicationService.State state) {
    applications.change(id, keyId, state);
    return ResultTool.success();
  }

  @PreAuthorize("hasAuthority('ROLE_admin')")
  @PostMapping("/activation-tickets")
  public JsonResult<?> ticket(@Valid @RequestBody Ticket body, Principal user) {
    return ResultTool.success(applications.ticket(body, user.getName()));
  }
}
