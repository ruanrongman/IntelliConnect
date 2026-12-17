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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import top.rslly.iot.controllers.Tool;
import top.rslly.iot.dao.OtaXiaozhiRepository;
import top.rslly.iot.dao.ProductRepository;
import top.rslly.iot.models.OtaXiaozhiEntity;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.services.SafetyServiceImpl;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.RedisUtil;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

@ExtendWith(MockitoExtension.class)
class OtaXiaozhiImportServiceTest {
  private static final String URL = "/api/v2/xiaozhi/otaManage/import";
  private static final String TOKEN = "token";
  private static final String MAC = "02:11:22:33:aa:01";
  private static final String XLSX =
      "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

  @Mock
  private OtaXiaozhiRepository devices;
  @Mock
  private ProductRepository products;
  @Mock
  private SafetyServiceImpl safety;
  @Mock
  private RedisUtil redis;
  @Mock
  private PlatformTransactionManager transactionManager;
  @InjectMocks
  private OtaXiaozhiServiceImpl bindingService;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    var controller = new Tool();
    ReflectionTestUtils.setField(controller, "otaXiaozhiService", bindingService);
    ReflectionTestUtils.setField(controller, "safetyService", safety);
    ReflectionTestUtils.setField(controller, "otaXiaozhiImportService",
        new OtaXiaozhiImportService(bindingService, products, safety));
    mvc = MockMvcBuilders.standaloneSetup(controller).build();
  }

  @Test
  void downloadsEditableTemplateAndImportsIt() throws Exception {
    var response = mvc.perform(get(URL + "/template").header("Authorization", TOKEN))
        .andExpect(status().isOk())
        .andExpect(header().string(HttpHeaders.CONTENT_TYPE, XLSX))
        .andReturn().getResponse();
    byte[] template = response.getContentAsByteArray();
    try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(template))) {
      var sheet = workbook.getSheetAt(0);
      assertEquals("@", sheet.getColumnStyle(0).getDataFormatString());
      assertEquals("@", sheet.getRow(1).getCell(0).getCellStyle().getDataFormatString());
      assertEquals("02:11:22:33:44:01", sheet.getRow(1).getCell(0).getStringCellValue());
    }
    allowProduct("门店助手", 1);
    allowProduct("仓储助手", 2);
    when(devices.save(any(OtaXiaozhiEntity.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUsername(TOKEN)).thenReturn("alice");
      jwt.when(() -> JwtTokenUtil.getUserRole(TOKEN)).thenReturn("ROLE_user");
      mvc.perform(
          multipart(URL).file(file("template.xlsx", template)).header("Authorization", TOKEN))
          .andExpect(status().isOk()).andExpect(jsonPath("$.data.successCount").value(2))
          .andExpect(jsonPath("$.data.failedCount").value(0));
    }
    verifyNoInteractions(redis);
  }

  @Test
  void importsValidRowsAcrossProductsAndReportsOriginalRowNumbers() throws Exception {
    var store = new HashMap<String, OtaXiaozhiEntity>();
    var productA = allowProduct("门店助手", 1);
    allowProduct("仓储助手", 2);
    when(products.findAllByProductName("门店助手")).thenReturn(List.of(productA, product(6)));
    when(products.findAllByProductName("他人产品")).thenReturn(List.of(product(3)));
    when(products.findAllByProductName("重名")).thenReturn(List.of(product(4), product(5)));
    when(products.findAllByProductName("不存在")).thenReturn(List.of());
    when(safety.controlAuthorizeProduct(TOKEN, 3)).thenReturn(false);
    when(safety.controlAuthorizeProduct(TOKEN, 4)).thenReturn(true);
    when(safety.controlAuthorizeProduct(TOKEN, 5)).thenReturn(true);
    when(safety.controlAuthorizeProduct(TOKEN, 6)).thenReturn(false);
    when(devices.findAllByDeviceId(anyString())).thenAnswer(invocation -> {
      var match = store.get(invocation.<String>getArgument(0).toLowerCase(Locale.ROOT));
      return match == null ? List.of() : List.of(match);
    });
    when(devices.save(any(OtaXiaozhiEntity.class))).thenAnswer(invocation -> {
      OtaXiaozhiEntity device = invocation.getArgument(0);
      store.put(device.getDeviceId().toLowerCase(Locale.ROOT), device);
      return device;
    });

    var upload = workbook(book -> {
      var sheet = book.getSheetAt(0);
      row(sheet.createRow(1), " " + MAC + " ", " 前台 ", "门店助手");
      sheet.createRow(2);
      row(sheet.createRow(3), "02:11:22:33:44:02", "无权绑定", "他人产品");
      row(sheet.createRow(4), "invalid", "无效地址", "门店助手");
      row(sheet.createRow(5), "02:11:22:33:44:03", "缺少产品", "不存在");
      row(sheet.createRow(6), "02:11:22:33:44:04", "产品重名", "重名");
      row(sheet.createRow(7), "02:11:22:33:44:05", "仓库", "仓储助手");
      row(sheet.createRow(8), MAC.toUpperCase(Locale.ROOT), "重复地址", "仓储助手");
      row(sheet.createRow(9), "02:11:22:33:44:06", "", "门店助手");
    });

    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUsername(TOKEN)).thenReturn("alice");
      jwt.when(() -> JwtTokenUtil.getUserRole(TOKEN)).thenReturn("ROLE_user");
      mvc.perform(multipart(URL).file(upload).header("Authorization", TOKEN))
          .andExpect(status().isOk()).andExpect(jsonPath("$.data.successCount").value(2))
          .andExpect(jsonPath("$.data.failedCount").value(6))
          .andExpect(jsonPath("$.data.errors[*].rowNumber",
              org.hamcrest.Matchers.contains(4, 5, 6, 7, 9, 10)))
          .andExpect(jsonPath("$.data.errors[0].message").value("没有权限绑定该产品"))
          .andExpect(jsonPath("$.data.errors[1].mac").value("invalid"))
          .andExpect(jsonPath("$.data.errors[2].message").value("产品不存在"))
          .andExpect(jsonPath("$.data.errors[3].message").value("存在多个同名产品"))
          .andExpect(jsonPath("$.data.errors[4].message").value("设备已绑定"));
      mvc.perform(multipart(URL).file(upload).header("Authorization", TOKEN))
          .andExpect(jsonPath("$.data.successCount").value(0))
          .andExpect(jsonPath("$.data.errors[0].rowNumber").value(2))
          .andExpect(jsonPath("$.data.errors[0].message").value("设备已绑定"));
    }
    assertEquals(2, store.size());
    assertEquals(1, store.get(MAC).getProductId());
    assertEquals(2, store.get("02:11:22:33:44:05").getProductId());
    assertEquals("前台", store.get(MAC).getNickName());
    verifyNoInteractions(redis);
  }

  @Test
  void rejectsInvalidOrOversizedWorkbooksBeforeBindingAnyRows() throws Exception {
    var badHeader = workbook(book -> book.getSheetAt(0).getRow(0).getCell(2).setCellValue("产品"));
    var tooMany = workbook(book -> {
      var sheet = book.getSheetAt(0);
      for (int i = 1; i <= 101; i++) {
        row(sheet.createRow(i), MAC, "设备", "门店助手");
      }
    });
    for (var upload : List.of(badHeader, tooMany, file("invalid.xlsx", new byte[] {1, 2}),
        file("big.xlsx", new byte[1024 * 1024 + 1]), file("data.csv", new byte[] {1}),
        workbook(book -> {
        }))) {
      mvc.perform(multipart(URL).file(upload).header("Authorization", TOKEN))
          .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(false));
    }
    verifyNoInteractions(products, safety, devices, redis);
  }

  @Test
  void concurrentManualBindWaitsForImportCommitThenReturnsAlreadyBound() throws Exception {
    allowProduct("门店助手", 1);
    var manualCheckedProduct = new CountDownLatch(1);
    when(safety.controlAuthorizeProduct(TOKEN, 2)).thenReturn(true);
    when(products.findAllById(2)).thenAnswer(invocation -> {
      manualCheckedProduct.countDown();
      return List.of(product(2));
    });
    var committing = new CountDownLatch(1);
    var finishCommit = new CountDownLatch(1);
    var pending = new AtomicReference<OtaXiaozhiEntity>();
    var committed = new AtomicReference<OtaXiaozhiEntity>();
    when(devices.findAllByDeviceId(MAC))
        .thenAnswer(invocation -> committed.get() == null ? List.of() : List.of(committed.get()));
    when(devices.save(any(OtaXiaozhiEntity.class))).thenAnswer(invocation -> {
      OtaXiaozhiEntity device = invocation.getArgument(0);
      pending.set(device);
      return device;
    });
    when(transactionManager.getTransaction(any()))
        .thenAnswer(invocation -> new SimpleTransactionStatus());
    doAnswer(invocation -> {
      if (committed.get() == null) {
        committing.countDown();
        assertTrue(finishCommit.await(10, TimeUnit.SECONDS));
        committed.set(pending.get());
      }
      return null;
    }).when(transactionManager).commit(any());

    var upload = workbook(book -> row(book.getSheetAt(0).createRow(1), MAC, "前台", "门店助手"));
    try (var requests = Executors.newFixedThreadPool(2)) {
      var batch = requests.submit(() -> {
        try (var jwt = mockStatic(JwtTokenUtil.class)) {
          jwt.when(() -> JwtTokenUtil.getUsername(TOKEN)).thenReturn("alice");
          jwt.when(() -> JwtTokenUtil.getUserRole(TOKEN)).thenReturn("ROLE_user");
          return mvc.perform(multipart(URL).file(upload).header("Authorization", TOKEN))
              .andExpect(jsonPath("$.data.successCount").value(1));
        }
      });
      try {
        assertTrue(committing.await(5, TimeUnit.SECONDS));
        var manual = requests.submit(() -> mvc
            .perform(post(URL.substring(0, URL.lastIndexOf('/'))).header("Authorization", TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"productId":2,"nickName":"Voice","mac":"02:11:22:33:aa:01"}
                    """))
            .andExpect(jsonPath("$.errorCode").value(3005)));
        assertTrue(manualCheckedProduct.await(5, TimeUnit.SECONDS));
        assertThrows(TimeoutException.class, () -> manual.get(250, TimeUnit.MILLISECONDS));
        finishCommit.countDown();
        batch.get(5, TimeUnit.SECONDS);
        manual.get(5, TimeUnit.SECONDS);
      } finally {
        finishCommit.countDown();
      }
    }
    verify(devices).save(any(OtaXiaozhiEntity.class));
    assertEquals(1, committed.get().getProductId());
  }

  private ProductEntity allowProduct(String name, int id) {
    var product = product(id);
    when(products.findAllByProductName(name)).thenReturn(List.of(product));
    when(products.findAllById(id)).thenReturn(List.of(product));
    when(safety.controlAuthorizeProduct(TOKEN, id)).thenReturn(true);
    return product;
  }

  private static ProductEntity product(int id) {
    var product = new ProductEntity();
    product.setId(id);
    return product;
  }

  private static MockMultipartFile workbook(Consumer<XSSFWorkbook> fill) throws IOException {
    try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
      var sheet = workbook.createSheet();
      row(sheet.createRow(0), "MAC 地址", "设备昵称", "产品名称");
      fill.accept(workbook);
      workbook.write(output);
      return file("devices.xlsx", output.toByteArray());
    }
  }

  private static void row(org.apache.poi.ss.usermodel.Row row, String... values) {
    for (int col = 0; col < values.length; col++) {
      row.createCell(col).setCellValue(values[col]);
    }
  }

  private static MockMultipartFile file(String name, byte[] data) {
    return new MockMultipartFile("file", name, XLSX, data);
  }
}
