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
package top.rslly.iot.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class XiaoZhiEndpointsTest {
  @Test
  void localServer() {
    var endpoints = new XiaoZhiEndpoints("http://127.0.0.1:8080");
    assertEquals("http://127.0.0.1:8080/xiaozhi/ota/", endpoints.otaUrl());
    assertEquals("ws://127.0.0.1:8080/xiaozhi/v1/register", endpoints.registerUrl());
    assertEquals("ws://127.0.0.1:8080/xiaozhi/v1/58", endpoints.deviceUrl(58));
    assertEquals("ws://127.0.0.1:8080/mcp?token=abc", endpoints.mcpUrl("abc"));
  }

  @Test
  void secureProxy() {
    var endpoints = new XiaoZhiEndpoints("https://iot.example.com:8443/proxy///");
    assertEquals("https://iot.example.com:8443/proxy/xiaozhi/ota/", endpoints.otaUrl());
    assertEquals("wss://iot.example.com:8443/proxy/xiaozhi/v1/register", endpoints.registerUrl());
    assertEquals("wss://iot.example.com:8443/proxy/xiaozhi/v1/7", endpoints.deviceUrl(7));
    assertEquals("wss://iot.example.com:8443/proxy/mcp?token=x", endpoints.mcpUrl("x"));
  }

  @Test
  void invalidBase() {
    for (String url : new String[] {"ws://localhost", "http://a?x", "https://a#x",
        "http://a:b@c"}) {
      assertThrows(IllegalArgumentException.class, () -> new XiaoZhiEndpoints(url));
    }
  }
}
