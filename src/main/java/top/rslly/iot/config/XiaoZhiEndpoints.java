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

import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class XiaoZhiEndpoints {
  private final String httpBase;
  private final String wsBase;

  public XiaoZhiEndpoints(@Value("${ota.xiaozhi.baseurl}") String baseUrl) {
    URI uri = URI.create(baseUrl.trim());
    boolean secure = "https".equalsIgnoreCase(uri.getScheme());
    if ((!secure && !"http".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null
        || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
        || uri.getPort() > 65535 || uri.getPort() == 0) {
      throw new IllegalArgumentException("Invalid ota.xiaozhi.baseurl");
    }
    String hostPath = uri.getRawAuthority() + uri.getRawPath().replaceAll("/+$", "");
    httpBase = (secure ? "https://" : "http://") + hostPath;
    wsBase = (secure ? "wss://" : "ws://") + hostPath;
  }

  public String otaUrl() {
    return httpBase + "/xiaozhi/ota/";
  }

  public String registerUrl() {
    return wsBase + "/xiaozhi/v1/register";
  }

  public String deviceUrl(int productId) {
    return wsBase + "/xiaozhi/v1/" + productId;
  }

  public String mcpUrl(String token) {
    return wsBase + "/mcp?token=" + token;
  }
}
