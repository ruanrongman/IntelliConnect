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
import io.jsonwebtoken.Claims;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.services.McpEndpointConfigService;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.RedisUtil;

import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class McpProtocolDealTest {
  private static final String SERVER = "test-server";
  private static final String CHAT = "test-chat";
  private static final String CATALOG = SERVER + CHAT;
  private static final String MCP_META = "io.modelcontextprotocol/";

  private final RedisUtil redis = mock(RedisUtil.class);
  private final McpEndpointConfigService config = mock(McpEndpointConfigService.class);
  private final McpProtocolDeal protocol = new McpProtocolDeal(redis, config);
  private final BlockingQueue<List<Map<String, Object>>> catalogs = new LinkedBlockingQueue<>();

  @BeforeEach
  void configureCatalog() {
    when(config.getToolsLimit(anyInt())).thenReturn(10);
    when(redis.set(eq(CATALOG), any())).thenAnswer(call -> {
      catalogs.add(call.getArgument(1));
      return true;
    });
  }

  @Test
  void modernDevicePaginatesAndCallsWithPerRequestVision() throws Exception {
    Peer device = new Peer(false);
    device.start();
    JSONObject discover = device.take("server/discover");
    assertModern(discover);
    device.discover(discover, true);
    JSONObject first = device.take("tools/list");
    assertModern(first);
    assertTrue(meta(first).getJSONObject(MCP_META + "clientCapabilities").isEmpty());
    assertEquals("", first.getJSONObject("params").getString("cursor"));
    List<String> visionTools = List.of("self.camera.take_photo", "take_photo", "take_screenshot");
    device.tools(first, visionTools, "opaque 2");
    JSONObject second = device.take("tools/list");
    assertModern(second);
    assertEquals("opaque 2", second.getJSONObject("params").getString("cursor"));
    assertTrue(catalogs.isEmpty());
    String volumeTool = "self.audio_speaker.set_volume";
    device.tools(second, volumeTool, null);
    assertEquals(List.of("self.camera.take_photo", "take_photo", "take_screenshot", volumeTool),
        catalogNames());

    for (String toolName : visionTools) {
      CompletableFuture<String> result = device.call(toolName, 3);
      JSONObject call = device.take("tools/call");
      assertModern(call);
      JSONObject params = call.getJSONObject("params");
      assertEquals(toolName, params.getString("name"));
      assertTrue(params.getJSONObject("arguments").isEmpty());
      JSONObject vision = meta(call).getJSONObject(MCP_META + "clientCapabilities")
          .getJSONObject("extensions").getJSONObject("me.xiaozhi/vision");
      assertEquals("https://vision.example/describe", vision.getString("url"));
      assertEquals("device-test-token", vision.getString("token"));
      device.success(call, "vision-result");
      assertTrue(result.get(2, TimeUnit.SECONDS).contains("vision-result"));
    }

    CompletableFuture<String> volumeResult = device.call(volumeTool, 3);
    JSONObject volumeCall = device.take("tools/call");
    assertModern(volumeCall);
    assertTrue(meta(volumeCall).getJSONObject(MCP_META + "clientCapabilities").isEmpty());
    device.success(volumeCall, "volume-result");
    assertTrue(volumeResult.get(2, TimeUnit.SECONDS).contains("volume-result"));
  }

  @Test
  void modernEndpointUsesBareJsonRpcAndCorrelatesConcurrentCalls() throws Exception {
    Peer endpoint = new Peer(true);
    endpoint.start();
    JSONObject discover = endpoint.take("server/discover");
    assertModern(discover);
    endpoint.discover(discover, false);
    JSONObject list = endpoint.take("tools/list");
    endpoint.tools(list, "tool", null);
    assertEquals(List.of("tool"), catalogNames());

    CompletableFuture<String> first = endpoint.call("first", 3);
    JSONObject firstCall = endpoint.take("tools/call");
    CompletableFuture<String> second = endpoint.call("second", 3);
    JSONObject secondCall = endpoint.take("tools/call");
    assertNotEquals(firstCall.get("id"), secondCall.get("id"));
    assertTrue(meta(firstCall).getJSONObject(MCP_META + "clientCapabilities").isEmpty());
    endpoint.error(secondCall, -32602);
    assertEquals("call tool error", second.get(2, TimeUnit.SECONDS));
    assertFalse(first.isDone());
    endpoint.success(firstCall, "first-result");
    assertTrue(first.get(2, TimeUnit.SECONDS).contains("first-result"));
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void authenticatedEndpointUsesConfiguredHandshakeAndRoutesToolCalls(boolean legacyEnabled)
      throws Exception {
    McpWebsocketEndpoint endpoint = new McpWebsocketEndpoint();
    Peer peer = new Peer(true);
    String username = "mcp901_endpoint1";
    String serverName = McpWebsocket.getEndpointServerName(1);
    when(peer.session.getRequestParameterMap())
        .thenReturn(Map.of("token", List.of("test-endpoint-token")));
    when(config.isValidEndpointIndex(1)).thenReturn(true);
    when(config.isLegacyHandshakeEnabled(username)).thenReturn(legacyEnabled);
    when(redis.set(eq(serverName + username), any())).thenAnswer(call -> {
      catalogs.add(call.getArgument(1));
      return true;
    });
    Object previousProtocol =
        ReflectionTestUtils.getField(McpWebsocketEndpoint.class, "mcpProtocolDeal");
    Object previousConfig =
        ReflectionTestUtils.getField(McpWebsocketEndpoint.class, "mcpEndpointConfigService");
    ReflectionTestUtils.setField(McpWebsocketEndpoint.class, "mcpProtocolDeal", protocol);
    ReflectionTestUtils.setField(McpWebsocketEndpoint.class, "mcpEndpointConfigService", config);
    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.checkJWT("test-endpoint-token")).thenReturn(mock(Claims.class));
      jwt.when(() -> JwtTokenUtil.getUsername("test-endpoint-token")).thenReturn(username);
      endpoint.onOpen(peer.session);
      if (legacyEnabled) {
        JSONObject initialize = peer.take("initialize");
        assertEquals("2025-03-26", initialize.getJSONObject("params").getString("protocolVersion"));
        endpoint.onMessage(response(initialize, "result", Map.of("protocolVersion", "2025-03-26",
            "serverInfo", Map.of("name", "calculator"), "capabilities", Map.of("tools", Map.of()))),
            peer.session);
        assertFalse(peer.take("notifications/initialized").containsKey("id"));
      } else {
        JSONObject discovery = peer.take("server/discover");
        endpoint.onMessage(response(discovery, "result", Map.of("resultType", "complete",
            "supportedVersions", List.of("2026-07-28"), "capabilities", Map.of("tools", Map.of()))),
            peer.session);
      }
      JSONObject list = peer.take("tools/list");
      endpoint.onMessage(response(list, "result", Map.of("tools", List.of(
          Map.of("name", "echo", "inputSchema", Map.of("type", "object"))))), peer.session);
      assertEquals(List.of("echo"), catalogNames());

      var result = CompletableFuture.supplyAsync(
          () -> protocol.callTool(serverName, username, peer.session, "echo", Map.of(), 3));
      JSONObject call = peer.take("tools/call");
      endpoint.onMessage(response(call, "result",
          Map.of("content", List.of(Map.of("type", "text", "text", "endpoint-result")))),
          peer.session);
      assertTrue(result.get(2, TimeUnit.SECONDS).contains("endpoint-result"));
    } finally {
      endpoint.onClose(peer.session);
      ReflectionTestUtils.setField(McpWebsocketEndpoint.class, "mcpProtocolDeal", previousProtocol);
      ReflectionTestUtils.setField(McpWebsocketEndpoint.class, "mcpEndpointConfigService",
          previousConfig);
    }
  }

  @Test
  void endpointFallsBackAndAcknowledgesLegacyInitialization() throws Exception {
    Peer endpoint = new Peer(true);
    endpoint.start();
    JSONObject discover = endpoint.take("server/discover");
    endpoint.error(discover, -32601);
    JSONObject initialize = endpoint.take("initialize");
    assertEquals("2025-03-26", initialize.getJSONObject("params").getString("protocolVersion"));
    endpoint.discover(discover, false);
    endpoint.initialized(initialize, "2025-03-26");
    assertFalse(endpoint.take("notifications/initialized").containsKey("id"));
    JSONObject list = endpoint.take("tools/list");
    assertFalse(list.getJSONObject("params").containsKey("_meta"));
    endpoint.tools(list, "legacy-tool", null);
    assertEquals(List.of("legacy-tool"), catalogNames());
    CompletableFuture<String> result = endpoint.call("legacy-tool", 3);
    JSONObject call = endpoint.take("tools/call");
    endpoint.reply(call, Map.of("isError", true,
        "content", List.of(Map.of("type", "text", "text", "failed"))));
    assertEquals("call tool error", result.get(2, TimeUnit.SECONDS));
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void endpointReconnectTriesLegacyAfterDiscoveryDisconnect(boolean closeCallbackFirst)
      throws Exception {
    McpWebsocketEndpoint original = new McpWebsocketEndpoint();
    McpWebsocketEndpoint retry = new McpWebsocketEndpoint();
    McpWebsocketEndpoint next = new McpWebsocketEndpoint();
    Peer originalPeer = new Peer(true);
    Peer retryPeer = new Peer(true);
    Peer nextPeer = new Peer(true);
    String username = "mcp902_endpoint1";
    String serverName = McpWebsocket.getEndpointServerName(1);
    String token = "reconnect-test-token";
    for (Peer peer : List.of(originalPeer, retryPeer, nextPeer)) {
      when(peer.session.getRequestParameterMap()).thenReturn(Map.of("token", List.of(token)));
    }
    when(config.isValidEndpointIndex(1)).thenReturn(true);
    when(redis.set(eq(serverName + username), any())).thenAnswer(call -> {
      catalogs.add(call.getArgument(1));
      return true;
    });
    Object previousProtocol =
        ReflectionTestUtils.getField(McpWebsocketEndpoint.class, "mcpProtocolDeal");
    Object previousConfig =
        ReflectionTestUtils.getField(McpWebsocketEndpoint.class, "mcpEndpointConfigService");
    ReflectionTestUtils.setField(McpWebsocketEndpoint.class, "mcpProtocolDeal", protocol);
    ReflectionTestUtils.setField(McpWebsocketEndpoint.class, "mcpEndpointConfigService", config);
    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.checkJWT(token)).thenReturn(mock(Claims.class));
      jwt.when(() -> JwtTokenUtil.getUsername(token)).thenReturn(username);
      original.onOpen(originalPeer.session);
      originalPeer.take("server/discover");
      when(originalPeer.session.isOpen()).thenReturn(false);
      if (closeCallbackFirst) {
        original.onClose(originalPeer.session);
      }
      retry.onOpen(retryPeer.session);
      JSONObject initialize = retryPeer.take("initialize");
      assertEquals(1, initialize.getIntValue("id"));
      assertEquals("2025-03-26", initialize.getJSONObject("params").getString("protocolVersion"));
      if (!closeCallbackFirst) {
        original.onClose(originalPeer.session);
      }
      retry.onMessage(response(initialize, "result",
          Map.of("protocolVersion", "2025-03-26", "serverInfo", Map.of("name", "legacy"))),
          retryPeer.session);
      retryPeer.take("notifications/initialized");
      JSONObject list = retryPeer.take("tools/list");
      retry.onMessage(response(list, "result", Map.of("tools", List.of(
          Map.of("name", "legacy-tool", "inputSchema", Map.of("type", "object"))))),
          retryPeer.session);
      assertEquals(List.of("legacy-tool"), catalogNames());

      retry.onClose(retryPeer.session);
      next.onOpen(nextPeer.session);
      nextPeer.take("server/discover");
    } finally {
      original.onClose(originalPeer.session);
      retry.onClose(retryPeer.session);
      next.onClose(nextPeer.session);
      protocol.destroyMcp(serverName, username);
      ReflectionTestUtils.setField(McpWebsocketEndpoint.class, "mcpProtocolDeal", previousProtocol);
      ReflectionTestUtils.setField(McpWebsocketEndpoint.class, "mcpEndpointConfigService",
          previousConfig);
    }
  }

  @Test
  void endpointFallsBackWhenLegacyHubSilentlyIgnoresDiscovery() throws Exception {
    Peer endpoint = new Peer(true);
    endpoint.start();
    JSONObject discovery = endpoint.take("server/discover");
    JSONObject initialize = endpoint.take("initialize", 7);
    assertNotEquals(discovery.get("id"), initialize.get("id"));
    assertEquals("2025-03-26", initialize.getJSONObject("params").getString("protocolVersion"));
    endpoint.discover(discovery, false);
    endpoint.initialized(initialize, "2024-11-05");
    assertFalse(endpoint.take("notifications/initialized").containsKey("id"));
    JSONObject list = endpoint.take("tools/list");
    assertFalse(list.getJSONObject("params").containsKey("_meta"));
    endpoint.tools(list, "hub-tool", null);
    assertEquals(List.of("hub-tool"), catalogNames());
    CompletableFuture<String> result = endpoint.call("hub-tool", 3);
    JSONObject call = endpoint.take("tools/call");
    assertFalse(call.getJSONObject("params").containsKey("_meta"));
    endpoint.reply(call, Map.of("content", List.of(Map.of("type", "text", "text", "hub-result"))));
    assertTrue(result.get(2, TimeUnit.SECONDS).contains("hub-result"));
  }

  @Test
  void legacyDeviceUsesExistingInitializeAndPaginatesWithoutModernMetadata() throws Exception {
    Peer device = new Peer(false);
    device.start();
    JSONObject discover = device.take("server/discover");
    assertInstanceOf(Number.class, discover.get("id"));
    device.error(discover, -32601);
    JSONObject init = device.take("initialize");
    assertEquals("2024-11-05", init.getJSONObject("params").getString("protocolVersion"));
    assertEquals("device-test-token",
        init.getJSONObject("params").getJSONObject("capabilities")
            .getJSONObject("vision").getString("token"));
    device.initialized(discover, "2024-11-05");
    assertNull(device.outgoing.poll(250, TimeUnit.MILLISECONDS));
    device.initialized(init, "2024-11-05");
    JSONObject first = device.take("tools/list");
    assertFalse(first.getJSONObject("params").containsKey("_meta"));
    device.tools(first, "one", "next");
    JSONObject second = device.take("tools/list");
    assertFalse(second.getJSONObject("params").containsKey("_meta"));
    device.tools(second, "two", null);
    assertEquals(List.of("one", "two"), catalogNames());
    CompletableFuture<String> result = device.call("one", 3);
    JSONObject call = device.take("tools/call");
    device.reply(call, Map.of("content", List.of(Map.of("type", "text", "text", "legacy"))));
    assertTrue(result.get(2, TimeUnit.SECONDS).contains("legacy"));
  }

  @Test
  void legacyOnlyDeviceMatchesConcurrentCallsByRequestId() throws Exception {
    Peer device = new Peer(false);
    device.start(true);
    JSONObject initialize = device.take("initialize");
    JSONObject list = device.take("tools/list");
    assertNotEquals(initialize.get("id"), list.get("id"));
    assertFalse(list.getJSONObject("params").containsKey("_meta"));

    device.initialized(initialize, "2024-11-05");
    device.tools(list, List.of("first", "second"), null);
    assertEquals(List.of("first", "second"), catalogNames());

    CompletableFuture<String> firstResult = device.call("first", 5);
    JSONObject firstCall = device.take("tools/call");
    CompletableFuture<String> secondResult = device.call("second", 5);
    JSONObject secondCall = device.take("tools/call");
    assertNotEquals(firstCall.get("id"), secondCall.get("id"));

    device.success(secondCall, "second-result");
    assertTrue(secondResult.get(2, TimeUnit.SECONDS).contains("second-result"));
    assertFalse(firstResult.isDone());
    device.success(firstCall, "first-result");
    assertTrue(firstResult.get(2, TimeUnit.SECONDS).contains("first-result"));
  }

  @Test
  void discoveryTimeoutDoesNotFallBackAndLateReplyCannotRestartWarmup() throws Exception {
    Peer device = new Peer(false);
    device.start();
    JSONObject discover = device.take("server/discover");
    assertNull(device.outgoing.poll(6, TimeUnit.SECONDS));
    device.discover(discover, true);
    device.start();
    assertNull(device.outgoing.poll(250, TimeUnit.MILLISECONDS));
    verify(redis, never()).set(eq(CATALOG), any());
  }

  @Test
  void unsupportedVersionUsesExplicitCommonLegacyVersion() throws Exception {
    Peer endpoint = new Peer(true);
    endpoint.start();
    JSONObject discover = endpoint.take("server/discover");
    endpoint.versionError(discover, List.of("2024-11-05"));
    JSONObject init = endpoint.take("initialize");
    assertEquals("2024-11-05", init.getJSONObject("params").getString("protocolVersion"));
    endpoint.initialized(init, "2024-11-05");
    endpoint.take("notifications/initialized");
    assertFalse(endpoint.take("tools/list").getJSONObject("params").containsKey("_meta"));
  }

  @Test
  void unsupportedVersionWithoutCommonVersionLeavesToolsUnavailable() throws Exception {
    Peer device = new Peer(false);
    device.start();
    device.versionError(device.take("server/discover"), List.of("2025-03-26", "2099-01-01"));
    assertNull(device.outgoing.poll(250, TimeUnit.MILLISECONDS));
    verify(redis, never()).set(eq(CATALOG), any());
  }

  @Test
  void discoveryMayExplicitlyOfferLegacyButFailedInitializationDoesNotListTools() throws Exception {
    Peer device = new Peer(false);
    device.start();
    device.reply(device.take("server/discover"), Map.of("resultType", "complete",
        "supportedVersions", List.of("2024-11-05"), "capabilities", Map.of("tools", Map.of())));
    JSONObject init = device.take("initialize");
    device.error(init, -32602);
    assertNull(device.outgoing.poll(250, TimeUnit.MILLISECONDS));
    verify(redis, never()).set(eq(CATALOG), any());
  }

  @Test
  void repeatedCursorNeverPublishesAnIncompleteCatalog() throws Exception {
    Peer device = new Peer(false);
    device.start();
    device.discover(device.take("server/discover"), false);
    device.tools(device.take("tools/list"), "one", "loop");
    device.tools(device.take("tools/list"), "two", "loop");
    assertNull(device.outgoing.poll(300, TimeUnit.MILLISECONDS));
    verify(redis, never()).set(eq(CATALOG), any());
  }

  @Test
  void stopsAtConfiguredToolLimit() throws Exception {
    when(config.getToolsLimit(anyInt())).thenReturn(1);
    Peer device = new Peer(false);
    device.start();
    device.discover(device.take("server/discover"), false);
    device.tools(device.take("tools/list"), "one", "later");
    assertEquals(List.of("one"), catalogNames());
    assertNull(device.outgoing.poll(200, TimeUnit.MILLISECONDS));
  }

  @Test
  void timedOutAndReplacedConnectionsCannotCompleteLaterCalls() throws Exception {
    Peer first = readyEndpoint();
    CompletableFuture<String> expired = first.call("tool", 1);
    JSONObject expiredCall = first.take("tools/call");
    assertTrue(expired.get(2, TimeUnit.SECONDS).contains("timeout"));

    CompletableFuture<String> pending = first.call("tool", 5);
    JSONObject pendingCall = first.take("tools/call");
    first.success(expiredCall, "late-result");
    assertFalse(pending.isDone());

    Peer replacement = readyEndpoint();
    assertEquals("call tool error", pending.get(2, TimeUnit.SECONDS));
    protocol.destroyMcp(SERVER, CHAT, first.session);
    CompletableFuture<String> result = replacement.call("tool", 3);
    JSONObject newCall = replacement.take("tools/call");
    assertEquals(expiredCall.get("id"), newCall.get("id"));
    first.success(newCall, "old-session");
    first.success(pendingCall, "old-request");
    assertFalse(result.isDone());
    replacement.success(newCall, "new-session");
    assertTrue(result.get(2, TimeUnit.SECONDS).contains("new-session"));
  }

  private Peer readyEndpoint() throws Exception {
    Peer endpoint = new Peer(true);
    endpoint.start();
    endpoint.discover(endpoint.take("server/discover"), false);
    endpoint.tools(endpoint.take("tools/list"), "tool", null);
    assertEquals(List.of("tool"), catalogNames());
    return endpoint;
  }

  private List<Object> catalogNames() throws InterruptedException {
    var catalog = catalogs.poll(2, TimeUnit.SECONDS);
    assertNotNull(catalog);
    return catalog.stream().map(tool -> tool.get("name")).toList();
  }

  private static void assertModern(JSONObject message) {
    JSONObject metadata = meta(message);
    assertEquals("2026-07-28", metadata.getString(MCP_META + "protocolVersion"));
    assertEquals("intelliConnect",
        metadata.getJSONObject(MCP_META + "clientInfo").getString("name"));
    assertNotNull(metadata.getJSONObject(MCP_META + "clientCapabilities"));
  }

  private static JSONObject meta(JSONObject message) {
    return message.getJSONObject("params").getJSONObject("_meta");
  }

  private static String response(JSONObject request, String key, Map<String, ?> value) {
    return JSON.toJSONString(Map.of("jsonrpc", "2.0", "id", request.get("id"), key, value));
  }

  private final class Peer {
    private final Session session = mock(Session.class);
    private final BlockingQueue<String> outgoing = new LinkedBlockingQueue<>();
    private final boolean endpoint;

    private Peer(boolean endpoint) throws Exception {
      this.endpoint = endpoint;
      when(session.isOpen()).thenReturn(true);
      if (endpoint) {
        RemoteEndpoint.Basic remote = mock(RemoteEndpoint.Basic.class);
        when(session.getBasicRemote()).thenReturn(remote);
        doAnswer(call -> {
          outgoing.add(call.getArgument(0));
          return null;
        }).when(remote).sendText(anyString());
      }
    }

    private void start() {
      start(false);
    }

    private void start(boolean legacyOnly) {
      if (endpoint) {
        protocol.startEndpoint(SERVER, CHAT, session, () -> true);
      } else {
        protocol.startDevice(SERVER, CHAT, session, legacyOnly,
            "https://vision.example/describe", "Bearer device-test-token", () -> true,
            outgoing::add);
      }
    }

    private JSONObject take(String method) throws InterruptedException {
      return take(method, 2);
    }

    private JSONObject take(String method, int timeoutSeconds) throws InterruptedException {
      String wire = outgoing.poll(timeoutSeconds, TimeUnit.SECONDS);
      assertNotNull(wire, "Expected MCP method " + method);
      JSONObject message = JSON.parseObject(wire);
      if (endpoint) {
        assertFalse(message.containsKey("payload"));
      } else {
        assertEquals("mcp", message.getString("type"));
        message = message.getJSONObject("payload");
      }
      assertEquals("2.0", message.getString("jsonrpc"));
      assertEquals(method, message.getString("method"));
      return message;
    }

    private void discover(JSONObject request, boolean vision) {
      Map<String, ?> capabilities = vision
          ? Map.of("tools", Map.of(), "extensions", Map.of("me.xiaozhi/vision", new JSONObject()))
          : Map.of("tools", Map.of());
      reply(request, Map.of("resultType", "complete", "ttlMs", 60000, "cacheScope", "private",
          "supportedVersions", List.of("2026-07-28", "2024-11-05"), "capabilities", capabilities));
    }

    private void tools(JSONObject request, String name, String cursor) {
      tools(request, List.of(name), cursor);
    }

    private void tools(JSONObject request, List<String> names, String cursor) {
      JSONObject result = new JSONObject();
      result.put("tools", names.stream()
          .map(name -> Map.of("name", name, "description", "Test tool",
              "inputSchema", Map.of("type", "object")))
          .toList());
      result.put("resultType", "complete");
      if (cursor != null) {
        result.put("nextCursor", cursor);
      }
      reply(request, result);
    }

    private CompletableFuture<String> call(String name, int timeout) {
      return CompletableFuture.supplyAsync(
          () -> protocol.callTool(SERVER, CHAT, session, name, Map.of(), timeout));
    }

    private void success(JSONObject request, String result) {
      reply(request, Map.of("resultType", "complete", "isError", false,
          "content", List.of(Map.of("type", "text", "text", result))));
    }

    private void initialized(JSONObject request, String version) {
      reply(request, Map.of("protocolVersion", version, "serverInfo", Map.of("name", "legacy")));
    }

    private void reply(JSONObject request, Map<String, ?> result) {
      respond(request, "result", result);
    }

    private void error(JSONObject request, int code) {
      respond(request, "error", Map.of("code", code, "message", "Test error"));
    }

    private void versionError(JSONObject request, List<String> supported) {
      respond(request, "error", Map.of("code", -32022, "message", "Unsupported protocol version",
          "data", Map.of("supported", supported, "requested", "2026-07-28")));
    }

    private void respond(JSONObject request, String key, Map<String, ?> value) {
      JSONObject reply = JSON.parseObject(response(request, key, value));
      protocol.dealMcp(reply, SERVER, CHAT, session);
    }
  }
}
