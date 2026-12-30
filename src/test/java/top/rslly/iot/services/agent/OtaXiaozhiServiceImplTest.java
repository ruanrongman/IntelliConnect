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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import top.rslly.iot.config.XiaoZhiEndpoints;
import top.rslly.iot.controllers.Tool;
import top.rslly.iot.dao.OtaXiaozhiRepository;
import top.rslly.iot.dao.ProductRepository;
import top.rslly.iot.dao.UserProductBindRepository;
import top.rslly.iot.dao.UserRepository;
import top.rslly.iot.models.OtaXiaozhiEntity;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.UserEntity;
import top.rslly.iot.models.UserProductBindEntity;
import top.rslly.iot.param.request.OtaXiaozhi;
import top.rslly.iot.param.response.OtaXiaozhiDeviceResponse;
import top.rslly.iot.param.response.OtaXiaozhiStatsResponse;
import top.rslly.iot.services.SafetyServiceImpl;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.RedisUtil;
import top.rslly.iot.utility.result.ResultCode;

@ExtendWith(MockitoExtension.class)
class OtaXiaozhiServiceImplTest {
  @Mock
  private PlatformTransactionManager transactionManager;
  @Mock
  private OtaXiaozhiRepository devices;
  @Mock
  private ProductRepository products;
  @Mock
  private UserRepository users;
  @Mock
  private UserProductBindRepository bindings;
  @Mock
  private RedisUtil redis;
  @Mock
  private DeviceTokenService deviceTokens;
  @Mock
  private SafetyServiceImpl safety;
  @InjectMocks
  private OtaXiaozhiServiceImpl service;

  @Test
  void exposesConfiguredOtaAddress() throws Exception {
    var controller = new Tool();
    ReflectionTestUtils.setField(controller, "otaXiaozhiService", service);
    ReflectionTestUtils.setField(service, "endpoints",
        new XiaoZhiEndpoints("https://iot.example.com/gateway/"));
    MockMvcBuilders.standaloneSetup(controller).build()
        .perform(get("/api/v2/xiaozhi/otaManage/config").header("Authorization", "token"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.errorCode").value(200))
        .andExpect(jsonPath("$.data.otaUrl").value("https://iot.example.com/gateway/xiaozhi/ota/"));
    verifyNoInteractions(devices, products, users, bindings, redis);
  }


  @Test
  void bindsThroughHttpWithMacAndNoCode() throws Exception {
    var controller = new Tool();
    ReflectionTestUtils.setField(controller, "safetyService", safety);
    ReflectionTestUtils.setField(controller, "otaXiaozhiService", service);
    var mvc = MockMvcBuilders.standaloneSetup(controller).build();
    when(safety.controlAuthorizeProduct("token", 31)).thenReturn(true);
    when(products.findAllById(31)).thenReturn(List.of(new ProductEntity()));
    when(devices.save(any(OtaXiaozhiEntity.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("ROLE_user");
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("alice");
      mvc.perform(post("/api/v2/xiaozhi/otaManage").header("Authorization", "token")
          .contentType(MediaType.APPLICATION_JSON)
          .content("""
              {"productId":31,"nickName":"Voice","mac":" aa:bb:cc:dd:ee:ff "}
              """))
          .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true))
          .andExpect(jsonPath("$.data.deviceId").value("aa:bb:cc:dd:ee:ff"))
          .andExpect(jsonPath("$.data.productId").value(31))
          .andExpect(jsonPath("$.data.userName").value("alice"));
    }
    verifyNoInteractions(redis);
  }

  @Test
  void bindsTheDeviceIdFromTheExistingCodeFlow() {
    var request = new OtaXiaozhi();
    request.setProductId(31);
    request.setNickName("Voice");
    request.setCode("012345");
    when(products.findAllById(31)).thenReturn(List.of(new ProductEntity()));
    when(redis.get("012345")).thenReturn("legacy-device-id");
    when(devices.save(any(OtaXiaozhiEntity.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("ROLE_user");
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("alice");
      var result = service.bindDevice(request, "token");

      assertTrue(result.getSuccess());
      assertEquals("legacy-device-id", ((OtaXiaozhiEntity) result.getData()).getDeviceId());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"prefix-aa:bb:cc:dd:ee:ff", "aa:bb:cc:dd:ee"})
  void rejectsMalformedMac(String mac) {
    var request = new OtaXiaozhi();
    request.setProductId(31);
    request.setMac(mac);
    when(products.findAllById(31)).thenReturn(List.of(new ProductEntity()));

    var result = service.bindDevice(request, "token");

    assertEquals(ResultCode.MAC_FORMAT_ERROR.getCode(), result.getErrorCode());
    verifyNoInteractions(redis, devices);
  }

  @Test
  void rejectsMissingOrExpiredCodeWhenNoMacIsGiven() {
    var request = new OtaXiaozhi();
    request.setProductId(31);
    when(products.findAllById(31)).thenReturn(List.of(new ProductEntity()));

    assertEquals(ResultCode.USER_CODE_ERROR.getCode(),
        service.bindDevice(request, "token").getErrorCode());
    verifyNoInteractions(redis);

    request.setCode("012345");
    assertEquals(ResultCode.USER_CODE_ERROR.getCode(),
        service.bindDevice(request, "token").getErrorCode());
    verify(redis).get("012345");
    verifyNoInteractions(devices);
  }

  @Test
  void rejectsMacAlreadyBoundToAnotherProduct() {
    var request = new OtaXiaozhi();
    request.setProductId(31);
    request.setMac("aa:bb:cc:dd:ee:ff");
    var device = new OtaXiaozhiEntity();
    device.setProductId(32);
    when(products.findAllById(31)).thenReturn(List.of(new ProductEntity()));
    when(devices.findAllByDeviceId(request.getMac())).thenReturn(List.of(device));

    assertEquals(ResultCode.ENTITY_EXIST.getCode(),
        service.bindDevice(request, "token").getErrorCode());
    verify(devices).findAllByDeviceId(request.getMac());
    verifyNoMoreInteractions(devices);
    verifyNoInteractions(redis);
  }

  @Test
  void administratorPageReturnsDeviceDetailsWithoutQueryingStats() {
    var pageable = PageRequest.of(1, 1, Sort.by("id"));
    var device = new OtaXiaozhiEntity();
    device.setId(15);
    device.setProductId(31);
    device.setStatus("disconnected");
    var product = new ProductEntity();
    product.setId(31);
    product.setProductName("Voice");
    when(devices.findAll(pageable)).thenReturn(new PageImpl<>(List.of(device), pageable, 3));
    when(products.findAllByIdIn(List.of(31))).thenReturn(List.of(product));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("[ROLE_admin]");
      var result = service.otaPage("token", 2, 1, null);

      assertTrue(result.getSuccess());
      var page = (Page<?>) result.getData();
      var row = (OtaXiaozhiDeviceResponse) page.getContent().getFirst();
      assertEquals("Voice", row.getProductName());
      assertEquals("disconnected", row.getStatus());
      assertEquals(3, page.getTotalElements());
    }
    verify(devices).findAll(pageable);
    verifyNoMoreInteractions(devices);
  }

  @Test
  void productFilterOnlyScopesThePage() {
    var pageable = PageRequest.of(0, 5, Sort.by("id"));
    var device = new OtaXiaozhiEntity();
    device.setId(1);
    device.setProductId(31);
    when(devices.findAllByProductIdIn(List.of(31), pageable))
        .thenReturn(new PageImpl<>(List.of(device), pageable, 1));
    when(devices.countByProductIdIn(List.of(31, 32))).thenReturn(4L);
    when(devices.countByProductIdInAndStatus(List.of(31, 32), "connected")).thenReturn(1L);
    bindUserToProducts();

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("ROLE_user");
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("alice");
      var result = service.otaPage("token", 1, 5, 31);

      assertTrue(result.getSuccess());
      var page = (Page<?>) result.getData();
      var row = (OtaXiaozhiDeviceResponse) page.getContent().getFirst();
      assertEquals(31, row.getProductId());
      assertEquals(1, page.getTotalElements());

      var stats = service.otaStats("token");
      assertTrue(stats.getSuccess());
      assertEquals(new OtaXiaozhiStatsResponse(4, 1, 3), stats.getData());
    }
  }

  @Test
  void unboundProductFilterReturnsEmptyPageWithoutQueryingDevices() {
    bindUserToProducts();

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("ROLE_user");
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("alice");
      var result = service.otaPage("token", 1, 5, 99);

      assertTrue(result.getSuccess());
      var page = (Page<?>) result.getData();
      assertTrue(page.isEmpty());
      assertEquals(0, page.getTotalElements());
    }
    verifyNoInteractions(devices, products);
  }

  @Test
  void unboundUserGetsZeroTotals() {
    var user = new UserEntity();
    user.setId(7);
    when(users.findAllByUsername("alice")).thenReturn(List.of(user));
    when(bindings.findAllByUserId(7)).thenReturn(List.of());

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("ROLE_user");
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("alice");
      var result = service.otaStats("token");

      assertTrue(result.getSuccess());
      assertEquals(new OtaXiaozhiStatsResponse(0, 0, 0), result.getData());
    }
    verifyNoInteractions(devices, products);
  }

  private void bindUserToProducts() {
    var user = new UserEntity();
    user.setId(7);
    var first = new UserProductBindEntity();
    first.setProductId(31);
    var second = new UserProductBindEntity();
    second.setProductId(32);
    when(users.findAllByUsername("alice")).thenReturn(List.of(user));
    when(bindings.findAllByUserId(7)).thenReturn(List.of(first, second));
  }
}
