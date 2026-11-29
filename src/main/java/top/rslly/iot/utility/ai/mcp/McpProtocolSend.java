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
package top.rslly.iot.utility.ai.mcp;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.serializer.SerializerFeature;
import top.rslly.iot.utility.ai.mcp.protocol.McpRequest;

final class McpProtocolSend {
  private McpProtocolSend() {}

  static String initialized() {
    return encode(payload("notifications/initialized"), true);
  }

  static String message(McpRequest request, long id, boolean endpoint) {
    JSONObject payload = payload(request.method());
    payload.put("id", id);
    payload.put("params", request.params());
    return encode(payload, endpoint);
  }

  private static JSONObject payload(String method) {
    JSONObject payload = new JSONObject();
    payload.put("jsonrpc", "2.0");
    payload.put("method", method);
    return payload;
  }

  private static String encode(JSONObject payload, boolean endpoint) {
    if (endpoint) {
      return JSON.toJSONString(payload, SerializerFeature.DisableCircularReferenceDetect);
    }
    JSONObject envelope = new JSONObject();
    envelope.put("type", "mcp");
    envelope.put("payload", payload);
    return JSON.toJSONString(envelope, SerializerFeature.DisableCircularReferenceDetect);
  }
}
