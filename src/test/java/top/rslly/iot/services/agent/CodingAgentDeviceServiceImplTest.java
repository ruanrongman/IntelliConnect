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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import top.rslly.iot.dao.CodingAgentDeviceRepository;
import top.rslly.iot.dao.ProductRepository;
import top.rslly.iot.dao.UserProductBindRepository;
import top.rslly.iot.dao.UserRepository;
import top.rslly.iot.models.CodingAgentDeviceEntity;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.UserEntity;
import top.rslly.iot.param.response.CodingAgentDeviceResponse;
import top.rslly.iot.utility.JwtTokenUtil;

@ExtendWith(MockitoExtension.class)
class CodingAgentDeviceServiceImplTest {
  @Mock
  private CodingAgentDeviceRepository deviceRepository;
  @Mock
  private ProductRepository productRepository;
  @Mock
  private UserRepository userRepository;
  @Mock
  private UserProductBindRepository userProductBindRepository;
  @InjectMocks
  private CodingAgentDeviceServiceImpl service;

  @Test
  void adminWithoutFilterKeepsSecondPageAndTotal() {
    var pageable = PageRequest.of(1, 1, Sort.by("id"));
    var device = new CodingAgentDeviceEntity();
    device.setId(2);
    device.setProductId(20);
    device.setPairCode("test-pair-code");
    device.setAgentType("CODEX");
    var product = new ProductEntity();
    product.setId(20);
    product.setProductName("Product 20");
    when(deviceRepository.findAll(pageable))
        .thenReturn(new PageImpl<>(List.of(device), pageable, 2));
    when(productRepository.findAllByIdIn(List.of(20))).thenReturn(List.of(product));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_admin]");

      var result = service.getCodingAgentDevice("token", 2, 1, null);

      assertTrue(result.getSuccess());
      var page = (Page<?>) result.getData();
      assertEquals(pageable, page.getPageable());
      assertEquals(2, page.getTotalElements());
      assertEquals(List.of(new CodingAgentDeviceResponse(2, "test-pair-code", "CODEX",
          "Product 20", 20)), page.getContent());
    }
    verify(deviceRepository).findAll(pageable);
    verifyNoMoreInteractions(deviceRepository);
  }

  @Test
  void userWithoutProductBindingsGetsSuccessfulEmptyPage() {
    var user = new UserEntity();
    user.setId(7);
    when(userRepository.findAllByUsername("alice")).thenReturn(List.of(user));
    when(userProductBindRepository.findAllByUserId(7)).thenReturn(List.of());

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("ROLE_user");
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("alice");

      var result = service.getCodingAgentDevice("token", 2, 5, null);

      assertTrue(result.getSuccess());
      var page = (Page<?>) result.getData();
      assertEquals(PageRequest.of(1, 5, Sort.by("id")), page.getPageable());
      assertEquals(0, page.getTotalElements());
      assertTrue(page.isEmpty());
    }
    verify(userProductBindRepository).findAllByUserId(7);
    verifyNoInteractions(deviceRepository, productRepository);
  }
}
