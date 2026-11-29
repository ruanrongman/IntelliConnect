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
import java.util.Set;

public record ToolCall(String name, Map<String, Object> arguments, boolean modern,
    Map<String, String> vision) implements McpRequest {
  public static final String VISION_EXTENSION = "me.xiaozhi/vision";
  // The ESP32 camera and py-xiaozhi's camera and screenshot tools use this extension.
  private static final Set<String> VISION_TOOLS =
      Set.of("self.camera.take_photo", "take_photo", "take_screenshot");

  @Override
  public String method() {
    return "tools/call";
  }

  @Override
  public Map<String, ?> params() {
    Map<String, ?> params = Map.of("name", name, "arguments", arguments);
    return modern ? McpMetadata.addTo(params, clientCapabilities()) : params;
  }

  private Map<String, ?> clientCapabilities() {
    if (vision.isEmpty() || !VISION_TOOLS.contains(name)) {
      return Map.of();
    }
    return Map.of("extensions", Map.of(VISION_EXTENSION, vision));
  }
}
