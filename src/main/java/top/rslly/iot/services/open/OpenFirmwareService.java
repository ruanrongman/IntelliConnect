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

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.*;
import top.rslly.iot.param.request.OpenApiRequest.FirmwareRelease;
import top.rslly.iot.param.request.OtaXiaozhiPassive;
import top.rslly.iot.services.agent.OtaXiaozhiPassiveServiceImpl;
import top.rslly.iot.services.iot.OtaServiceImpl;
import top.rslly.iot.utility.result.*;

@Service
@RequiredArgsConstructor
public class OpenFirmwareService {
  private final OpenAccessService access;
  private final OtaRepository firmware;
  private final ProductRepository products;
  private final OtaXiaozhiPassiveRepository releases;
  private final OtaServiceImpl ota;
  private final OtaXiaozhiPassiveServiceImpl passive;

  public record Firmware(int firmwareId, int productId, String name) {
    static Firmware of(OtaEntity f) {
      return new Firmware(f.getId(), f.getProductId(), f.getName());
    }
  }

  public Page<Firmware> list(int app, Pageable page) {
    return firmware.findAllByProductIdIn(access.ids(app), page).map(Firmware::of);
  }

  public Firmware get(int app, int id) {
    var item = firmware.findAllById(id).stream().findFirst()
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    access.requireProduct(app, item.getProductId());
    return Firmware.of(item);
  }

  private void lock(int app, int product) {
    access.requireProduct(app, product);
    if (products.findLockedById(product).isEmpty())
      throw new ResponseStatusException(NOT_FOUND);
  }

  @Transactional
  public Firmware upload(int app, int product, String name, MultipartFile file) {
    lock(app, product);
    if (file.getOriginalFilename() == null || !file.getOriginalFilename().endsWith(".bin"))
      throw new ResponseStatusException(BAD_REQUEST);
    var result = ota.uploadBin(name, product, file);
    if (!result.getSuccess())
      throw new ResponseStatusException(BAD_REQUEST, result.getErrorMsg());
    return Firmware.of(firmware.findAllByProductIdAndName(product, name).getFirst());
  }

  @Transactional
  public JsonResult<?> publish(int app, FirmwareRelease request) {
    lock(app, request.productId());
    if (get(app, request.firmwareId()).productId() != request.productId())
      throw new ResponseStatusException(BAD_REQUEST);
    var body = new OtaXiaozhiPassive();
    body.setProductId(request.productId());
    body.setOtaId(request.firmwareId());
    body.setVersionName(request.version());
    return passive.otaXiaozhiPassivePost(body);
  }

  @Transactional
  public JsonResult<?> delete(int app, int id) {
    lock(app, get(app, id).productId());
    return ota.deleteBin(id);
  }

  public Page<OtaXiaozhiPassiveEntity> releases(int app, Pageable page) {
    return releases.findAllByProductIdIn(access.ids(app), page);
  }

  @Transactional
  public JsonResult<?> cancel(int app, int id) {
    var release = releases.findAllById(id).stream().findFirst()
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    lock(app, release.getProductId());
    return passive.otaXiaozhiPassiveDelete(id);
  }
}
