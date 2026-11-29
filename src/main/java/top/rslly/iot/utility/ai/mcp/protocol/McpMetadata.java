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

import java.util.LinkedHashMap;
import java.util.Map;

final class McpMetadata {
  static final Map<String, String> CLIENT_INFO =
      Map.of("name", "intelliConnect", "version", "1.8");

  private static final String NAMESPACE = "io.modelcontextprotocol/";

  private McpMetadata() {}

  static Map<String, ?> addTo(Map<String, ?> params, Map<String, ?> capabilities) {
    Map<String, Object> versioned = new LinkedHashMap<>(params);
    versioned.put("_meta", Map.of(
        NAMESPACE + "protocolVersion", ServerDiscover.VERSION,
        NAMESPACE + "clientInfo", CLIENT_INFO,
        NAMESPACE + "clientCapabilities", capabilities));
    return versioned;
  }
}
