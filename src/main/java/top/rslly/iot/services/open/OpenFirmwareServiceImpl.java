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

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import top.rslly.iot.dao.*;
import top.rslly.iot.param.request.OpenApiRequest.FirmwareRelease;
import top.rslly.iot.param.request.OtaXiaozhiPassive;
import top.rslly.iot.param.response.OpenApiResponse.FirmwareView;
import top.rslly.iot.services.agent.OtaXiaozhiPassiveService;
import top.rslly.iot.services.iot.OtaService;
import top.rslly.iot.utility.result.*;

@Service
@RequiredArgsConstructor
public class OpenFirmwareServiceImpl implements OpenFirmwareService {
  private final OpenAccessService access;
  private final OtaRepository firmware;
  private final ProductRepository products;
  private final OtaXiaozhiPassiveRepository releases;
  private final OtaService ota;
  private final OtaXiaozhiPassiveService passive;

  @Override
  public JsonResult<?> list(int app, Pageable page) {
    return ResultTool.success(
        firmware.findAllByProductIdIn(access.ids(app), page).map(FirmwareView::of));
  }

  @Override
  public JsonResult<?> get(int app, int id) {
    return ResultTool.success(loadFirmware(app, id));
  }

  private FirmwareView loadFirmware(int app, int id) {
    var item = firmware.findAllById(id).stream().findFirst()
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    access.requireProduct(app, item.getProductId());
    return FirmwareView.of(item);
  }

  private void lock(int app, int product) {
    access.requireProduct(app, product);
    if (products.findLockedById(product).isEmpty())
      throw new ResponseStatusException(NOT_FOUND);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> upload(int app, int product, String name, MultipartFile file) {
    lock(app, product);
    if (file.getOriginalFilename() == null || !file.getOriginalFilename().endsWith(".bin"))
      throw new ResponseStatusException(BAD_REQUEST);
    var result = ota.uploadBin(name, product, file);
    if (!result.getSuccess())
      throw new ResponseStatusException(BAD_REQUEST, result.getErrorMsg());
    return ResultTool.success(
        FirmwareView.of(firmware.findAllByProductIdAndName(product, name).getFirst()));
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> publish(int app, FirmwareRelease request) {
    lock(app, request.getProductId());
    if (loadFirmware(app, request.getFirmwareId()).getProductId() != request.getProductId())
      throw new ResponseStatusException(BAD_REQUEST);
    var body = new OtaXiaozhiPassive();
    body.setProductId(request.getProductId());
    body.setOtaId(request.getFirmwareId());
    body.setVersionName(request.getVersion());
    return passive.otaXiaozhiPassivePost(body);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> delete(int app, int id) {
    lock(app, loadFirmware(app, id).getProductId());
    return ota.deleteBin(id);
  }

  @Override
  public JsonResult<?> releases(int app, Pageable page) {
    return ResultTool.success(releases.findAllByProductIdIn(access.ids(app), page));
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> cancel(int app, int id) {
    var release = releases.findAllById(id).stream().findFirst()
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    lock(app, release.getProductId());
    return passive.otaXiaozhiPassiveDelete(id);
  }
}
