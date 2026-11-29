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
import com.alibaba.fastjson.JSONException;
import com.alibaba.fastjson.TypeReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import top.rslly.iot.services.UserConfigServiceImpl;
import top.rslly.iot.utility.RedisUtil;

import jakarta.websocket.Session;
import java.util.List;
import java.util.Map;

@Component
@Slf4j
public class McpWebsocket {
  public static final String DEVICE_SERVER_NAME = "xiaozhi_device";
  public static final String ENDPOINT_SERVER_NAME = "xiaozhi_endpoint";
  public static final String ENDPOINT_SERVER_NAME_PREFIX = "xiaozhi_endpoint_";
  private static final String TimeOut_LIMIT_CONFIG_KEY = "mcp.time_out_limit";
  private static final int MAX_TimeOut_LIMIT = 3600;
  @Autowired
  private RedisUtil redisUtil;
  @Autowired
  private UserConfigServiceImpl userConfigService;
  @Autowired
  private McpProtocolDeal mcpProtocolDeal;

  public static String getEndpointServerName(int endpointIndex) {
    return ENDPOINT_SERVER_NAME_PREFIX + endpointIndex;
  }

  public static String getEndpointChatId(int productId, int endpointIndex) {
    return "mcp" + productId + "_endpoint" + endpointIndex;
  }

  public static boolean isEndpointServerName(String serverName) {
    return serverName != null && serverName.startsWith(ENDPOINT_SERVER_NAME_PREFIX);
  }

  private int getMcpTimeOutLimit(int productId, String configKey, int defaultValue) {
    String value = userConfigService.getConfigValue(productId, configKey);
    if (value == null || value.isBlank()) {
      return defaultValue;
    }
    try {
      int limit = Integer.parseInt(value.trim());
      if (limit < 0) {
        return defaultValue;
      }
      return Math.min(MAX_TimeOut_LIMIT, limit);
    } catch (NumberFormatException e) {
      log.warn("Invalid mcp timeout limit config: productId={}, key={}, value={}",
          productId, configKey, value);
      return defaultValue;
    }
  }

  public static int parseEndpointIndexFromServerName(String serverName) {
    if (!isEndpointServerName(serverName)) {
      return -1;
    }
    try {
      return Integer.parseInt(serverName.substring(ENDPOINT_SERVER_NAME_PREFIX.length()));
    } catch (NumberFormatException e) {
      return -1;
    }
  }

  public String combineToolDescription(String serverName, String chatId) {
    List<Map<String, Object>> toolDescriptionMap =
        (List<Map<String, Object>>) redisUtil.get(serverName + chatId);
    if (toolDescriptionMap == null)
      return "fail get TooList";
    StringBuilder sb = new StringBuilder();
    for (Map<String, Object> toolDescription : toolDescriptionMap) {
      sb.append("Tool: ").append(serverName).append(":").append(toolDescription.get("name"))
          .append("\n");
      sb.append("  Description: ").append(toolDescription.get("description")).append("\n");
      sb.append("  Input Schema: ").append(toolDescription.get("inputSchema")).append("\n");
      sb.append("\n");
    }
    // log.info("getTools: " + sb);
    return sb.toString();
  }

  public List<Map<String, Object>> getToolDescriptions(String serverName, String chatId) {
    List<Map<String, Object>> toolDescriptionMap =
        (List<Map<String, Object>>) redisUtil.get(serverName + chatId);
    return toolDescriptionMap == null ? List.of() : toolDescriptionMap;
  }

  public String getIntention(String serverName, String chatId) {
    List<Map<String, Object>> toolDescriptionMap =
        (List<Map<String, Object>>) redisUtil.get(serverName + chatId);
    if (toolDescriptionMap == null)
      return "no Intention";
    StringBuilder sb = new StringBuilder();
    for (Map<String, Object> toolDescription : toolDescriptionMap) {
      sb.append(serverName).append(":").append(toolDescription.get("name")).append("|");
    }
    // log.info("intent{}", sb);
    return sb.toString();
  }

  public String sendToolCall(String serverName, String chatId, String toolName,
      String jsonArguments, Session session, int productId) {
    if (jsonArguments == null || jsonArguments.isBlank()) {
      throw new IllegalArgumentException("jsonArguments cannot be null or empty");
    }
    try {
      Map<String, Object> arguments = JSON.parseObject(jsonArguments, new TypeReference<>() {});
      if (arguments != null) {
        int timeout = getMcpTimeOutLimit(productId, TimeOut_LIMIT_CONFIG_KEY, 12);
        return mcpProtocolDeal.callTool(serverName, chatId, session, toolName, arguments, timeout);
      }
    } catch (JSONException e) {
      log.debug("Invalid MCP tool arguments for {}", toolName);
    }
    return "calling this tool error";
  }

  public boolean isRunning(String serverName, String chatId) {
    String key = serverName + chatId;
    return redisUtil.hasKey(key);
  }

}
