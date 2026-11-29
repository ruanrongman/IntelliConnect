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
package top.rslly.iot.utility.ai.mcp.protocol;

import java.util.Map;

public record Initialize(String version, boolean endpoint, Map<String, String> vision)
    implements McpRequest {
  public static final String DEVICE_VERSION = "2024-11-05";
  public static final String ENDPOINT_VERSION = "2025-03-26";

  @Override
  public String method() {
    return "initialize";
  }

  @Override
  public Map<String, ?> params() {
    Map<String, ?> capabilities;
    if (endpoint) {
      capabilities = Map.of("roots", Map.of("listChanged", true));
    } else {
      capabilities = vision.isEmpty() ? Map.of() : Map.of("vision", vision);
    }
    if (version == null) {
      return Map.of("capabilities", capabilities);
    }
    return Map.of("protocolVersion", version, "clientInfo", McpMetadata.CLIENT_INFO,
        "capabilities", capabilities);
  }
}
