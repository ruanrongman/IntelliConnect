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

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import top.rslly.iot.services.SafetyServiceImpl;
import top.rslly.iot.services.knowledgeGraphic.KnowledgeGraphicService;
import top.rslly.iot.utility.ai.tools.KnowledgeGraphicTool;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

class ToolKnowledgeGraphicImportTest {
  private static final String URL = "/api/v2/kg/graphic/import";
  private final SafetyServiceImpl safety = mock(SafetyServiceImpl.class);
  private final KnowledgeGraphicTool generator = mock(KnowledgeGraphicTool.class);
  private final KnowledgeGraphicService service = mock(KnowledgeGraphicService.class);
  private final MockMultipartFile file = new MockMultipartFile("file", "graph.json",
      "application/json", new byte[] {'{', '}'});
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    Tool controller = new Tool();
    ReflectionTestUtils.setField(controller, "knowledgeGraphicTool", generator);
    ReflectionTestUtils.setField(controller, "safetyService", safety);
    ReflectionTestUtils.setField(controller, "knowledgeGraphicService", service);
    mvc = MockMvcBuilders.standaloneSetup(controller).build();
  }

  @Test
  void cancellationRequiresAccessToTheTaskProduct() throws Exception {
    String url = "/api/v2/kg/graphic/file/cancel";
    mvc.perform(post(url).param("productId", "3").param("taskId", "task")
        .header("Authorization", "token"))
        .andExpect(jsonPath("$.errorCode").value(ResultCode.NO_PERMISSION.getCode()));
    verifyNoInteractions(generator);
    when(safety.controlAuthorizeProduct("token", 3)).thenReturn(true);
    doReturn(ResultTool.success()).when(generator).cancelFileGeneration(3, "task");
    mvc.perform(post(url).param("productId", "3").param("taskId", "task")
        .header("Authorization", "token")).andExpect(jsonPath("$.errorCode").value(200));
    verify(generator).cancelFileGeneration(3, "task");
  }

  @Test
  void requiresProductPermission() throws Exception {
    mvc.perform(multipart(URL).file(file).param("productId", "3").header("Authorization", "token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.errorCode").value(ResultCode.NO_PERMISSION.getCode()));
    verify(safety).controlAuthorizeProduct("token", 3);
    verifyNoInteractions(service);
  }

  @Test
  void forwardsFileToAuthorizedProduct() throws Exception {
    when(safety.controlAuthorizeProduct("token", 3)).thenReturn(true);
    doReturn(ResultTool.success()).when(service).importKnowledgeGraphic(3, file);
    mvc.perform(multipart(URL).file(file).param("productId", "3").header("Authorization", "token"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.errorCode").value(200));
    verify(service).importKnowledgeGraphic(3, file);
  }
}
