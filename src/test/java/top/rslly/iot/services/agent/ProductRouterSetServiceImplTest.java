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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import top.rslly.iot.dao.OtaXiaozhiRepository;
import top.rslly.iot.dao.ProductRepository;
import top.rslly.iot.dao.ProductRouterSetRepository;
import top.rslly.iot.dao.WxProductActiveRepository;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.ProductRouterSetEntity;
import top.rslly.iot.param.request.ProductRouterSet;
import top.rslly.iot.utility.RedisUtil;
import top.rslly.iot.utility.result.ResultCode;

@ExtendWith(MockitoExtension.class)
class ProductRouterSetServiceImplTest {
  private static final int PRODUCT_ID = 10;
  private static final int CONFIG_ID = 42;
  private static final String PROMPT = "优先调用设备工具";

  @Mock
  private ProductRepository products;
  @Mock
  private ProductRouterSetRepository configs;
  @Mock
  private OtaXiaozhiRepository xiaozhiDevices;
  @Mock
  private WxProductActiveRepository wxProducts;
  @Mock
  private RedisUtil redis;
  @InjectMocks
  private ProductRouterSetServiceImpl service;

  @Test
  void createOnlyRejectsExistingConfiguration() {
    var existing = existingConfig();
    when(products.findLockedById(PRODUCT_ID)).thenReturn(List.of(new ProductEntity()));
    when(configs.findLockedByProductId(PRODUCT_ID)).thenReturn(List.of(existing));

    assertEquals(ResultCode.ENTITY_EXIST.getCode(),
        service.postProductRouterSet(request(), true).getErrorCode());
    assertEquals("原偏好", existing.getPrompt());
    verify(configs).findLockedByProductId(PRODUCT_ID);
    verifyNoMoreInteractions(configs);
  }

  @Test
  void createOnlySavesNewConfiguration() {
    when(products.findLockedById(PRODUCT_ID)).thenReturn(List.of(new ProductEntity()));
    when(configs.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

    var result = service.postProductRouterSet(request(), true);

    assertEquals(ResultCode.SUCCESS.getCode(), result.getErrorCode());
    var saved = (ProductRouterSetEntity) result.getData();
    assertEquals(PRODUCT_ID, saved.getProductId());
    assertEquals(PROMPT, saved.getPrompt());
  }

  @Test
  void legacyPostUpdatesExistingConfiguration() {
    var existing = existingConfig();
    when(products.findLockedById(PRODUCT_ID)).thenReturn(List.of(new ProductEntity()));
    when(configs.findLockedByProductId(PRODUCT_ID)).thenReturn(List.of(existing));

    assertEquals(ResultCode.SUCCESS.getCode(),
        service.postProductRouterSet(request(), false).getErrorCode());

    verify(configs).save(existing);
    assertEquals(CONFIG_ID, existing.getId());
    assertEquals(PROMPT, existing.getPrompt());
  }

  @Test
  void updateSavesTheSelectedConfiguration() {
    var existing = existingConfig();
    when(configs.findLockedByIdAndProductId(CONFIG_ID, PRODUCT_ID))
        .thenReturn(Optional.of(existing));

    assertEquals(ResultCode.SUCCESS.getCode(),
        service.updateProductRouterSet(CONFIG_ID, request()).getErrorCode());

    verify(configs).save(existing);
    assertEquals(PRODUCT_ID, existing.getProductId());
    assertEquals(PROMPT, existing.getPrompt());
  }

  @Test
  void updateRejectsMissingConfigurationForProduct() {
    assertEquals(ResultCode.PARAM_NOT_VALID.getCode(),
        service.updateProductRouterSet(CONFIG_ID, request()).getErrorCode());

    verify(configs).findLockedByIdAndProductId(CONFIG_ID, PRODUCT_ID);
    verifyNoMoreInteractions(configs);
  }

  private static ProductRouterSetEntity existingConfig() {
    var existing = new ProductRouterSetEntity();
    existing.setId(CONFIG_ID);
    existing.setProductId(PRODUCT_ID);
    existing.setPrompt("原偏好");
    return existing;
  }

  private static ProductRouterSet request() {
    var request = new ProductRouterSet();
    request.setProductId(PRODUCT_ID);
    request.setPrompt(PROMPT);
    return request;
  }
}
