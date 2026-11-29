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
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import jakarta.websocket.Session;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import top.rslly.iot.services.McpEndpointConfigService;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.RedisUtil;
import top.rslly.iot.utility.ai.mcp.protocol.Initialize;
import top.rslly.iot.utility.ai.mcp.protocol.McpRequest;
import top.rslly.iot.utility.ai.mcp.protocol.ServerDiscover;
import top.rslly.iot.utility.ai.mcp.protocol.ToolCall;
import top.rslly.iot.utility.ai.mcp.protocol.ToolList;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

@Component
@RequiredArgsConstructor
@Slf4j
public class McpProtocolDeal {
  private static final int HANDSHAKE_TIMEOUT_SECONDS = 5;
  private static final int METHOD_NOT_FOUND = -32601;
  private static final int UNSUPPORTED_PROTOCOL_VERSION = -32022;
  private static final long LEGACY_DEVICE_REQUEST_ID = 1L;
  private static final String TOOL_ERROR = "call tool error";

  private final RedisUtil redisUtil;
  private final McpEndpointConfigService mcpEndpointConfigService;
  private final Map<ConnectionKey, Connection> connections = new ConcurrentHashMap<>();
  private final Set<ConnectionKey> retryLegacyOnReconnect = ConcurrentHashMap.newKeySet();

  @Value("${ai.mcp.tools-limit}")
  private int toolsLimit;

  @FunctionalInterface
  public interface FrameSender {
    void send(String message) throws IOException;
  }

  public void startDevice(String serverName, String chatId, Session session, boolean legacyOnly,
      String visionUrl, String visionToken, BooleanSupplier active, FrameSender sender) {
    String token = legacyOnly ? visionToken : normalizeVisionToken(visionToken);
    Map<String, String> vision = visionUrl == null || visionUrl.isBlank() ? Map.of()
        : Map.of("url", visionUrl, "token", token == null ? "" : token);
    start(new Connection(new ConnectionKey(serverName, chatId), session, false, legacyOnly,
        vision, active, sender));
  }

  private static String normalizeVisionToken(String visionToken) {
    String token = visionToken == null ? "" : visionToken.strip();
    String prefix = JwtTokenUtil.TOKEN_PREFIX;
    return token.regionMatches(true, 0, prefix, 0, prefix.length())
        ? token.substring(prefix.length()).strip()
        : token;
  }

  public void startEndpoint(String serverName, String chatId, Session session,
      BooleanSupplier active) {
    start(new Connection(new ConnectionKey(serverName, chatId), session, true, false, Map.of(),
        active, message -> session.getBasicRemote().sendText(message)));
  }

  private void start(Connection connection) {
    Connection[] replaced = new Connection[1];
    boolean[] retryLegacy = new boolean[1];
    Connection current = connections.compute(connection.key, (key, previous) -> {
      if (!connection.isActive() || (previous != null && previous.session == connection.session)) {
        return previous;
      }
      replaced[0] = previous;
      redisUtil.del(key.redisKey());
      retryLegacy[0] = connection.endpoint && retryLegacyOnReconnect.remove(key);
      return connection;
    });
    if (replaced[0] != null) {
      replaced[0].close();
    }
    if (current != connection) {
      return;
    }
    if (connection.legacyDevice) {
      try {
        connection.send(McpProtocolSend.message(new Initialize(null, false, connection.vision),
            LEGACY_DEVICE_REQUEST_ID, false));
        loadTools(connection);
      } catch (IOException e) {
        log.debug("Legacy device MCP warmup failed for {}", connection.key);
      }
    } else if (connection.endpoint && (retryLegacy[0]
        || mcpEndpointConfigService.isLegacyHandshakeEnabled(connection.key.chatId()))) {
      initializeLegacy(connection, Initialize.ENDPOINT_VERSION);
    } else {
      discover(connection);
    }
  }

  private void discover(Connection connection) {
    connection.request(new ServerDiscover(), HANDSHAKE_TIMEOUT_SECONDS)
        .whenCompleteAsync((result, error) -> {
          if (!connection.isActive()) {
            return;
          }
          if (error != null) {
            handleDiscoveryError(connection, error);
            return;
          }
          if (!"complete".equals(result.get("resultType"))
              || !(result.get("supportedVersions")instanceof JSONArray versions)
              || !versions.stream().allMatch(String.class::isInstance)
              || !(result.get("capabilities")instanceof JSONObject capabilities)) {
            log.debug("Invalid MCP discovery result for {}", connection.key);
            return;
          }
          if (!versions.contains(ServerDiscover.VERSION)) {
            selectLegacyVersion(connection, versions);
            return;
          }
          connection.modern = true;
          if (capabilities.get("extensions")instanceof JSONObject extensions
              && extensions.get(ToolCall.VISION_EXTENSION) instanceof JSONObject) {
            connection.visionSupported = true;
          }
          if (capabilities.get("tools") instanceof JSONObject) {
            loadTools(connection);
          } else if (!capabilities.containsKey("tools")) {
            publishTools(connection, List.of());
          }
        });
  }

  private void handleDiscoveryError(Connection connection, Throwable error) {
    // Older MCPHub endpoints silently ignore server/discover.
    if (connection.endpoint && error instanceof TimeoutException) {
      initializeLegacy(connection, Initialize.ENDPOINT_VERSION);
      return;
    }
    if (error instanceof RpcError rpc) {
      if (rpc.code == METHOD_NOT_FOUND) {
        initializeLegacy(connection,
            connection.endpoint ? Initialize.ENDPOINT_VERSION : Initialize.DEVICE_VERSION);
        return;
      }
      if (rpc.code == UNSUPPORTED_PROTOCOL_VERSION) {
        selectLegacyVersion(connection, rpc.supportedVersions);
        return;
      }
    }
    log.debug("MCP discovery failed for {}", connection.key);
  }

  private void selectLegacyVersion(Connection connection, List<?> supportedVersions) {
    if (connection.endpoint && supportedVersions.contains(Initialize.ENDPOINT_VERSION)) {
      initializeLegacy(connection, Initialize.ENDPOINT_VERSION);
    } else if (supportedVersions.contains(Initialize.DEVICE_VERSION)) {
      initializeLegacy(connection, Initialize.DEVICE_VERSION);
    } else {
      log.debug("MCP discovery found no common legacy version for {}", connection.key);
    }
  }

  private void initializeLegacy(Connection connection, String version) {
    CompletableFuture<JSONObject> initialized = connection.request(
        new Initialize(version, connection.endpoint, connection.vision), HANDSHAKE_TIMEOUT_SECONDS);
    initialized.whenCompleteAsync((result, error) -> {
      if (!connection.isActive()) {
        return;
      }
      if (error != null || !(result.get("serverInfo") instanceof JSONObject)
          || !supportsLegacyVersion(connection.endpoint, result.get("protocolVersion"))) {
        log.debug("Legacy MCP initialization failed for {}", connection.key);
        return;
      }
      try {
        if (connection.endpoint) {
          connection.send(McpProtocolSend.initialized());
        }
        loadTools(connection);
      } catch (IOException e) {
        log.debug("Failed to acknowledge MCP endpoint initialization for {}", connection.key);
      }
    });
  }

  private static boolean supportsLegacyVersion(boolean endpoint, Object version) {
    return Initialize.DEVICE_VERSION.equals(version)
        || (endpoint && Initialize.ENDPOINT_VERSION.equals(version));
  }

  private void loadTools(Connection connection) {
    int limit = mcpEndpointConfigService.getToolsLimit(toolsLimit);
    if (limit <= 0) {
      publishTools(connection, List.of());
      return;
    }
    requestToolPage(connection, "", new ToolPages(limit));
  }

  private void requestToolPage(Connection connection, String cursor, ToolPages pages) {
    connection.request(new ToolList(cursor, connection.modern), HANDSHAKE_TIMEOUT_SECONDS)
        .whenCompleteAsync((result, error) -> {
          if (!connection.isActive()) {
            return;
          }
          if (error != null || (connection.modern && !isComplete(result))
              || !(result.get("tools")instanceof JSONArray tools)) {
            log.debug("MCP tools/list failed for {}", connection.key);
            return;
          }
          for (Object value : tools) {
            if (!(value instanceof JSONObject tool) || !pages.add(tool)) {
              log.debug("Invalid MCP tool definition for {}", connection.key);
              return;
            }
            if (pages.tools.size() >= pages.limit) {
              break;
            }
          }
          Object next = result.get("nextCursor");
          if (pages.tools.size() >= pages.limit || next == null || "".equals(next)) {
            publishTools(connection, pages.tools);
          } else if (next instanceof String nextCursor && !tools.isEmpty()
              && pages.cursors.add(nextCursor)) {
            requestToolPage(connection, nextCursor, pages);
          } else {
            log.debug("Invalid or repeated MCP tool cursor for {}", connection.key);
          }
        });
  }

  private static boolean isComplete(JSONObject result) {
    return !result.containsKey("resultType") || "complete".equals(result.get("resultType"));
  }

  private void publishTools(Connection connection, List<Map<String, Object>> tools) {
    connections.computeIfPresent(connection.key, (key, current) -> {
      if (current == connection && connection.isActive()) {
        synchronized (connection) {
          connection.ready = redisUtil.set(key.redisKey(), new ArrayList<>(tools));
        }
      }
      return current;
    });
  }

  public void dealMcp(JSONObject payload, String serverName, String chatId, Session session) {
    Connection connection = connections.get(new ConnectionKey(serverName, chatId));
    if (connection == null || connection.session != session || !connection.isActive()) {
      return;
    }
    if (connection.legacyDevice) {
      // Old devices reuse ID 1 for initialize, listing and calls. Match the result shape.
      if (payload.get("result")instanceof JSONObject result
          && result.containsKey(connection.isReady() ? "content" : "tools")) {
        CompletableFuture<JSONObject> request = connection.pending.remove(LEGACY_DEVICE_REQUEST_ID);
        if (request != null) {
          request.complete(result);
        }
      }
      return;
    }
    if (!"2.0".equals(payload.get("jsonrpc")) || payload.containsKey("method")) {
      return;
    }
    Object id = payload.get("id");
    if (!(id instanceof Integer) && !(id instanceof Long)) {
      return;
    }
    long requestId = ((Number) id).longValue();
    CompletableFuture<JSONObject> request = connection.pending.remove(requestId);
    if (request == null) {
      return;
    }
    if (payload.get("error")instanceof JSONObject error && error.get("code")instanceof Integer code
        && error.get("message") instanceof String && !payload.containsKey("result")) {
      List<?> supportedVersions = List.of();
      if (code == UNSUPPORTED_PROTOCOL_VERSION && error.get("data")instanceof JSONObject data
          && data.get("supported")instanceof JSONArray versions
          && versions.stream().allMatch(String.class::isInstance)) {
        supportedVersions = versions;
      }
      if (code != METHOD_NOT_FOUND) {
        connection.finishEndpointDiscovery(requestId);
      }
      request.completeExceptionally(new RpcError(code, supportedVersions));
    } else {
      connection.finishEndpointDiscovery(requestId);
      if (payload.get("result")instanceof JSONObject result && !payload.containsKey("error")) {
        request.complete(result);
      } else {
        request.completeExceptionally(new IOException("Invalid MCP response"));
      }
    }
  }

  public String callTool(String serverName, String chatId, Session session, String toolName,
      Map<String, Object> arguments, int timeoutSeconds) {
    Connection connection = connections.get(new ConnectionKey(serverName, chatId));
    if (connection == null || connection.session != session || !connection.isActive()
        || !connection.isReady()) {
      return "calling this tool error";
    }
    ToolCall call = new ToolCall(toolName, arguments, connection.modern,
        connection.visionSupported ? connection.vision : Map.of());
    CompletableFuture<JSONObject> request = connection.request(call, timeoutSeconds);
    try {
      JSONObject result = request.get();
      if (Boolean.TRUE.equals(result.get("isError"))
          || (connection.modern && !isComplete(result))) {
        return TOOL_ERROR;
      }
      if (result.get("content")instanceof JSONArray content) {
        return JSON.toJSONString(content);
      }
      if (result.get("structuredContent")instanceof JSONObject structuredContent) {
        return JSON.toJSONString(structuredContent);
      }
      return TOOL_ERROR;
    } catch (ExecutionException e) {
      if (e.getCause() instanceof TimeoutException) {
        return "calling this tool timeout,please try again";
      }
      return TOOL_ERROR;
    } catch (InterruptedException e) {
      request.cancel(false);
      Thread.currentThread().interrupt();
      return "calling this tool error";
    }
  }

  public void destroyMcp(String serverName, String chatId, Session session) {
    closeConnection(serverName, chatId, session, false);
  }

  void endpointDisconnected(String serverName, String chatId, Session session) {
    closeConnection(serverName, chatId, session, true);
  }

  private void closeConnection(String serverName, String chatId, Session session,
      boolean disconnected) {
    ConnectionKey key = new ConnectionKey(serverName, chatId);
    Connection[] removed = new Connection[1];
    connections.compute(key, (ignored, current) -> {
      if (session != null && (current == null || current.session != session)) {
        return current;
      }
      if (disconnected && current != null && current.endpointDiscoveryId != 0) {
        retryLegacyOnReconnect.add(key);
        log.debug("MCP endpoint {} disconnected during discovery, will try legacy on reconnect",
            key);
      } else {
        retryLegacyOnReconnect.remove(key);
      }
      redisUtil.del(key.redisKey(), key.redisKey() + "toolResult");
      removed[0] = current;
      return null;
    });
    if (removed[0] != null) {
      removed[0].close();
    }
  }

  public void destroyMcp(String serverName, String chatId) {
    destroyMcp(serverName, chatId, null);
  }

  private record ConnectionKey(String serverName, String chatId) {
    private String redisKey() {
      return serverName + chatId;
    }
  }

  private static final class ToolPages {
    private final int limit;
    private final List<Map<String, Object>> tools = new ArrayList<>();
    private final Set<String> names = new HashSet<>();
    private final Set<String> cursors = new HashSet<>();

    private ToolPages(int limit) {
      this.limit = limit;
    }

    private boolean add(JSONObject tool) {
      if (!(tool.get("name")instanceof String name) || name.isBlank() || !names.add(name)
          || !(tool.get("inputSchema")instanceof JSONObject schema)) {
        return false;
      }
      Map<String, Object> summary = new LinkedHashMap<>();
      summary.put("name", name);
      summary.put("description", tool.getString("description"));
      summary.put("inputSchema", schema);
      tools.add(summary);
      return true;
    }
  }

  private static final class RpcError extends IOException {
    private final int code;
    private final List<?> supportedVersions;

    private RpcError(int code, List<?> supportedVersions) {
      super("MCP JSON-RPC error " + code);
      this.code = code;
      this.supportedVersions = supportedVersions;
    }
  }

  private static final class Connection {
    private final ConnectionKey key;
    private final Session session;
    private final boolean endpoint;
    private final boolean legacyDevice;
    private final Map<String, String> vision;
    private final BooleanSupplier active;
    private final FrameSender sender;
    private final Map<Long, CompletableFuture<JSONObject>> pending = new ConcurrentHashMap<>();
    private long nextId;
    private volatile long endpointDiscoveryId;
    private volatile boolean closed;
    private volatile boolean modern;
    private volatile boolean visionSupported;
    private boolean ready;

    private Connection(ConnectionKey key, Session session, boolean endpoint, boolean legacyDevice,
        Map<String, String> vision, BooleanSupplier active, FrameSender sender) {
      this.key = key;
      this.session = session;
      this.endpoint = endpoint;
      this.legacyDevice = legacyDevice;
      this.vision = vision;
      this.active = active;
      this.sender = sender;
    }

    private boolean isActive() {
      return !closed && session.isOpen() && active.getAsBoolean();
    }

    private synchronized boolean isReady() {
      return ready;
    }

    private void finishEndpointDiscovery(long id) {
      if (endpointDiscoveryId == id) {
        endpointDiscoveryId = 0;
      }
    }

    private synchronized CompletableFuture<JSONObject> request(McpRequest request,
        int timeoutSeconds) {
      long id = legacyDevice ? LEGACY_DEVICE_REQUEST_ID : ++nextId;
      CompletableFuture<JSONObject> response = new CompletableFuture<>();
      if (pending.putIfAbsent(id, response) != null) {
        return CompletableFuture.failedFuture(new IOException("MCP request already pending"));
      }
      response.whenComplete((result, error) -> pending.remove(id, response));
      if (endpoint && request instanceof ServerDiscover) {
        endpointDiscoveryId = id;
      }
      try {
        send(McpProtocolSend.message(request, id, endpoint));
        if (endpoint && request instanceof Initialize) {
          endpointDiscoveryId = 0;
        }
        response.orTimeout(timeoutSeconds, TimeUnit.SECONDS);
      } catch (IOException | RuntimeException e) {
        response.completeExceptionally(e);
      }
      return response;
    }

    private synchronized void send(String message) throws IOException {
      if (!isActive()) {
        throw new IOException("MCP connection is closed");
      }
      sender.send(message);
    }

    private void close() {
      List<CompletableFuture<JSONObject>> requests;
      synchronized (this) {
        closed = true;
        requests = List.copyOf(pending.values());
        pending.clear();
      }
      requests.forEach(response -> response.completeExceptionally(new IOException("MCP closed")));
    }
  }
}
