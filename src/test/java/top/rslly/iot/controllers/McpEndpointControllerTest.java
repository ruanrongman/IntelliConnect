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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import top.rslly.iot.services.SafetyServiceImpl;
import top.rslly.iot.services.agent.AiServiceImpl;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class McpEndpointControllerTest {
  private static final String URL = "/api/v2/mcpEndpoint/compatibility";
  private final SafetyServiceImpl safetyService = mock(SafetyServiceImpl.class);
  private final AiServiceImpl aiService = mock(AiServiceImpl.class);
  private MockMvc mvc;

  @BeforeEach
  void configureController() {
    var controller = new Tool();
    ReflectionTestUtils.setField(controller, "safetyService", safetyService);
    ReflectionTestUtils.setField(controller, "aiService", aiService);
    mvc = MockMvcBuilders.standaloneSetup(controller).build();
  }

  @Test
  void savesTheSelectedEndpointOnlyForAnAuthorizedProduct() throws Exception {
    when(safetyService.controlAuthorizeProduct("Bearer token", 7)).thenReturn(true);
    doReturn(ResultTool.success()).when(aiService).updateMcpPointCompatibility(7, 2, true);

    mvc.perform(put(URL).header("Authorization", "Bearer token")
        .contentType(MediaType.APPLICATION_JSON)
        .content("""
            {"productId": 7, "endpointIndex": 2, "legacyHandshakeEnabled": true}
            """))
        .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true));

    mvc.perform(put(URL).header("Authorization", "Bearer token")
        .contentType(MediaType.APPLICATION_JSON)
        .content("""
            {"productId": 8, "endpointIndex": 2, "legacyHandshakeEnabled": true}
            """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.errorCode").value(ResultCode.NO_PERMISSION.getCode()));

    verify(aiService).updateMcpPointCompatibility(7, 2, true);
    verifyNoMoreInteractions(aiService);
  }

  @Test
  void doesNotTreatAnOmittedSwitchValueAsOff() throws Exception {
    mvc.perform(put(URL).header("Authorization", "Bearer token")
        .contentType(MediaType.APPLICATION_JSON)
        .content("""
            {"productId": 7, "endpointIndex": 2}
            """))
        .andExpect(status().isBadRequest());

    verifyNoInteractions(aiService);
  }
}
