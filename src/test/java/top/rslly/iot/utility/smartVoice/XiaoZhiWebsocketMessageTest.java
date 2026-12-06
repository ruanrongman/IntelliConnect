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
package top.rslly.iot.utility.smartVoice;

import com.alibaba.fastjson.JSON;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.services.McpEndpointConfigService;
import top.rslly.iot.utility.RedisUtil;
import top.rslly.iot.utility.ai.mcp.McpProtocolDeal;
import top.rslly.iot.utility.ai.mcp.McpWebsocket;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class XiaoZhiWebsocketMessageTest {

  @Test
  void buildTtsSentenceStartMessageEscapesText() {
    String text = "Windows \"什么时候\" 才会稳定？路径 C:\\temp\\a\n中文引号“也保留”";

    var json = JSON.parseObject(XiaoZhiWebsocket.buildTtsSentenceStartMessage(text));

    Assertions.assertEquals("tts", json.getString("type"));
    Assertions.assertEquals("sentence_start", json.getString("state"));
    Assertions.assertEquals(text, json.getString("text"));
  }

  @Test
  void buildSttMessageEscapesText() {
    String text = "识别到：\"测试\"\\换行\n“中文引号”";

    var json = JSON.parseObject(XiaoZhiWebsocket.buildSttMessage(text));

    Assertions.assertEquals("stt", json.getString("type"));
    Assertions.assertEquals(text, json.getString("text"));
  }

  @Test
  void voiceAbortAndNextGenerationKeepQueuedMcpFramesInOrder() throws Exception {
    String chatId = "mcp-control-frames-test";
    Session session = mock(Session.class);
    RemoteEndpoint.Basic remote = mock(RemoteEndpoint.Basic.class);
    when(session.isOpen()).thenReturn(true);
    when(session.getBasicRemote()).thenReturn(remote);
    CountDownLatch senderStarted = new CountDownLatch(1);
    CountDownLatch releaseSender = new CountDownLatch(1);
    BlockingQueue<String> sent = new LinkedBlockingQueue<>();
    doAnswer(call -> {
      String frame = call.getArgument(0);
      if ("in-flight".equals(frame)) {
        senderStarted.countDown();
        releaseSender.await(3, TimeUnit.SECONDS);
      } else {
        sent.add(frame);
      }
      return null;
    }).when(remote).sendText(anyString());
    XiaoZhiWebsocket.clients.put(chatId, session);
    XiaoZhiWebsocket.initSendContext(chatId);
    try {
      XiaoZhiWebsocket.enqueueText(chatId, "in-flight");
      Assertions.assertTrue(senderStarted.await(2, TimeUnit.SECONDS));
      XiaoZhiWebsocket.enqueueControlText(chatId, session, "server/discover");
      XiaoZhiWebsocket.enqueueText(chatId, "discarded speech");
      XiaoZhiWebsocket.abortCurrentOutput(chatId);
      XiaoZhiWebsocket.enqueueControlText(chatId, session, "tools/list");
      XiaoZhiWebsocket.nextGeneration(chatId);
      releaseSender.countDown();
      Assertions.assertEquals("server/discover", sent.poll(2, TimeUnit.SECONDS));
      Assertions.assertEquals("tools/list", sent.poll(2, TimeUnit.SECONDS));
      Assertions.assertNull(sent.poll(200, TimeUnit.MILLISECONDS));
    } finally {
      releaseSender.countDown();
      XiaoZhiWebsocket.clients.remove(chatId, session);
      XiaoZhiWebsocket.closeSendContext(chatId);
      XiaoZhiWebsocket.isAbort.remove(chatId);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void deviceHelloCanDiscoverMcpAndForwardRpcErrors(boolean advertisesModern) throws Exception {
    String chatId = "mcp-device-hello-test";
    Session session = mock(Session.class);
    RemoteEndpoint.Basic remote = mock(RemoteEndpoint.Basic.class);
    McpProtocolDeal protocol = mock(McpProtocolDeal.class);
    XiaoZhiUtil xiaoZhiUtil = new XiaoZhiUtil();
    ReflectionTestUtils.setField(xiaoZhiUtil, "mcpProtocolDeal", protocol);
    ReflectionTestUtils.setField(xiaoZhiUtil, "visionExplainUrl",
        "https://vision.example/describe");
    when(session.isOpen()).thenReturn(true);
    when(session.getBasicRemote()).thenReturn(remote);
    XiaoZhiWebsocket.clients.put(chatId, session);
    XiaoZhiWebsocket.initSendContext(chatId);
    try {
      var hello = JSON.parseObject(advertisesModern
          ? "{\"type\":\"hello\",\"features\":{\"mcp\":true,\"mcp_20260728\":true}}"
          : "{\"type\":\"hello\"}");
      if (advertisesModern) {
        xiaoZhiUtil.dealHello(chatId, hello, "device-token", mock(Session.class));
        verifyNoInteractions(protocol);
      }
      xiaoZhiUtil.dealHello(chatId, hello, "device-token", session);
      if (advertisesModern) {
        verify(protocol).startDevice(eq(McpWebsocket.DEVICE_SERVER_NAME), eq(chatId), same(session),
            eq(false), eq("https://vision.example/describe"), eq("device-token"), any(), any());
      } else {
        verifyNoInteractions(protocol);
      }
      var envelope = JSON.parseObject("""
          {"type":"mcp","payload":{"jsonrpc":"2.0","id":1,
            "error":{"code":-32601,"message":"Method not found"}}}
          """);
      xiaoZhiUtil.dealMcp(chatId, envelope, session);
      verify(protocol).dealMcp(envelope.getJSONObject("payload"), McpWebsocket.DEVICE_SERVER_NAME,
          chatId, session);
    } finally {
      XiaoZhiWebsocket.clients.remove(chatId, session);
      XiaoZhiWebsocket.closeSendContext(chatId);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void legacyMcpHelloKeepsOriginalEnvelopeAndUsesDistinctRequestIds(boolean registering)
      throws Exception {
    String chatId = registering ? "register-mcp-test" : "bound-legacy-mcp-test";
    Session session = mock(Session.class);
    RemoteEndpoint.Basic remote = mock(RemoteEndpoint.Basic.class);
    RedisUtil redis = mock(RedisUtil.class);
    McpEndpointConfigService config = mock(McpEndpointConfigService.class);
    when(config.getToolsLimit(anyInt())).thenReturn(10);
    String serverName = McpWebsocket.DEVICE_SERVER_NAME;
    when(redis.set(eq(serverName + chatId), any())).thenReturn(true);
    McpProtocolDeal protocol = new McpProtocolDeal(redis, config);
    XiaoZhiUtil xiaoZhiUtil = new XiaoZhiUtil();
    ReflectionTestUtils.setField(xiaoZhiUtil, "mcpProtocolDeal", protocol);
    ReflectionTestUtils.setField(xiaoZhiUtil, "visionExplainUrl", "https://vision.example/explain");
    when(session.isOpen()).thenReturn(true);
    when(session.getBasicRemote()).thenReturn(remote);
    when(session.getUserProperties()).thenReturn(Map.of("Authorization", "Bearer test-token"));
    XiaoZhiWebsocket endpoint = new XiaoZhiWebsocket();
    ReflectionTestUtils.setField(endpoint, "chatId", chatId);
    Object previousUtil = ReflectionTestUtils.getField(XiaoZhiWebsocket.class, "xiaoZhiUtil");
    ReflectionTestUtils.setField(XiaoZhiWebsocket.class, "xiaoZhiUtil", xiaoZhiUtil);
    BlockingQueue<String> frames = new LinkedBlockingQueue<>();
    doAnswer(call -> {
      frames.add(call.getArgument(0));
      return null;
    }).when(remote).sendText(anyString());
    XiaoZhiWebsocket.clients.put(chatId, session);
    XiaoZhiWebsocket.initSendContext(chatId);
    try {
      Session source = registering ? session : mock(Session.class);
      endpoint.onMessage("""
          {"type":"hello","features":{"mcp":true}}
          """, source);
      Assertions.assertEquals("hello", JSON.parseObject(frames.poll(2, TimeUnit.SECONDS))
          .getString("type"));
      if (registering) {
        Assertions.assertNull(frames.poll(200, TimeUnit.MILLISECONDS));
        return;
      }
      Assertions.assertEquals(JSON.parseObject("""
          {"type":"mcp","payload":{"jsonrpc":"2.0","id":1,"method":"initialize","params":{
            "capabilities":{"vision":{"url":"https://vision.example/explain",
              "token":"Bearer test-token"}}}}}
          """), JSON.parseObject(frames.poll(2, TimeUnit.SECONDS)));
      var list = JSON.parseObject(frames.poll(2, TimeUnit.SECONDS));
      int listId = list.getJSONObject("payload").getIntValue("id");
      Assertions.assertTrue(listId > 1);
      String expectedList =
          """
              {"type":"mcp","payload":{"jsonrpc":"2.0","id":%d,"method":"tools/list","params":{"cursor":""}}}
              """
              .formatted(listId);
      Assertions.assertEquals(JSON.parseObject(expectedList), list);
      endpoint.onMessage("""
          {"type":"mcp","payload":{"jsonrpc":"2.0","id":1,"result":{
            "protocolVersion":"2024-11-05","serverInfo":{"name":"legacy-device"}}}}
          """, session);
      endpoint.onMessage("""
          {"type":"mcp","payload":{"jsonrpc":"2.0","id":%d,"result":{
            "tools":[{"name":"legacy-tool","inputSchema":{"type":"object"}}]}}}
          """.formatted(listId), session);
      verify(redis, timeout(2000)).set(eq(serverName + chatId), any());
      var result = CompletableFuture.supplyAsync(
          () -> protocol.callTool(serverName, chatId, session, "legacy-tool", Map.of(), 3));
      var call = JSON.parseObject(frames.poll(2, TimeUnit.SECONDS)).getJSONObject("payload");
      Assertions.assertEquals("tools/call", call.getString("method"));
      int callId = call.getIntValue("id");
      Assertions.assertTrue(callId > listId);
      endpoint.onMessage("""
          {"type":"mcp","payload":{"jsonrpc":"2.0","id":%d,
            "result":{"content":[{"type":"text","text":"legacy-ok"}]}}}
          """.formatted(callId), session);
      Assertions.assertTrue(result.get(2, TimeUnit.SECONDS).contains("legacy-ok"));
    } finally {
      XiaoZhiWebsocket.clients.remove(chatId, session);
      protocol.destroyMcp(McpWebsocket.DEVICE_SERVER_NAME, chatId, session);
      XiaoZhiWebsocket.closeSendContext(chatId);
      ReflectionTestUtils.setField(XiaoZhiWebsocket.class, "xiaoZhiUtil", previousUtil);
    }
  }

  @Test
  void registrationClosesDirectlyAndRetainsLegacyPromptOrder() throws Exception {
    String chatId = "register-legacy-device-test";
    Session session = mock(Session.class);
    RemoteEndpoint.Basic remote = mock(RemoteEndpoint.Basic.class);
    RedisUtil redis = mock(RedisUtil.class);
    McpProtocolDeal protocol = mock(McpProtocolDeal.class);
    XiaoZhiUtil xiaoZhiUtil = new XiaoZhiUtil();
    ReflectionTestUtils.setField(xiaoZhiUtil, "redisUtil", redis);
    ReflectionTestUtils.setField(xiaoZhiUtil, "mcpProtocolDeal", protocol);
    XiaoZhiWebsocket endpoint = new XiaoZhiWebsocket();
    ReflectionTestUtils.setField(endpoint, "chatId", chatId);
    Object previousUtil = ReflectionTestUtils.getField(XiaoZhiWebsocket.class, "xiaoZhiUtil");
    ReflectionTestUtils.setField(XiaoZhiWebsocket.class, "xiaoZhiUtil", xiaoZhiUtil);
    // Keep the mock open after close() so the test can inspect the queued frames.
    when(session.isOpen()).thenReturn(true);
    when(session.getBasicRemote()).thenReturn(remote);
    when(session.getUserProperties())
        .thenReturn(Map.of("Authorization", "Bearer test-token", "Device-Id", "test-device"));
    CountDownLatch helloStarted = new CountDownLatch(1);
    CountDownLatch releaseHello = new CountDownLatch(1);
    BlockingQueue<String> sent = new LinkedBlockingQueue<>();
    doAnswer(call -> {
      String frame = call.getArgument(0);
      if ("hello".equals(JSON.parseObject(frame).getString("type"))) {
        helloStarted.countDown();
        releaseHello.await(5, TimeUnit.SECONDS);
      }
      sent.add(frame);
      return null;
    }).when(remote).sendText(anyString());
    XiaoZhiWebsocket.clients.put(chatId, session);
    XiaoZhiWebsocket.initSendContext(chatId);
    try {
      endpoint.onMessage("""
          {"type":"hello","transport":"websocket"}
          """, session);
      Assertions.assertTrue(helloStarted.await(2, TimeUnit.SECONDS));
      endpoint.onMessage("""
          {"type":"listen","state":"start","mode":"realtime"}
          """, session);
      verify(session).close();
      Assertions.assertEquals(Boolean.TRUE, ReflectionTestUtils.getField(endpoint, "isRealTime"));
      releaseHello.countDown();
      Assertions.assertEquals(JSON.parseObject("""
          {"type":"hello","transport":"websocket","audio_params":{
            "format":"opus","sample_rate":16000,"download_sample_rate":16000,
            "channels":1,"frame_duration":60}}
          """), JSON.parseObject(sent.poll(2, TimeUnit.SECONDS)));
      Assertions.assertEquals("stop", JSON.parseObject(sent.poll(2, TimeUnit.SECONDS))
          .getString("state"));
      var prompt = JSON.parseObject(sent.poll(2, TimeUnit.SECONDS));
      Assertions.assertEquals("sentence_start", prompt.getString("state"));
      String text = prompt.getString("text");
      String code = text.substring(text.length() - 6);
      Assertions.assertTrue(code.matches("[0-9]{6}"));
      verify(redis).set(code, "test-device", 300L);
      Assertions.assertEquals("start", JSON.parseObject(sent.poll(2, TimeUnit.SECONDS))
          .getString("state"));
      verifyNoInteractions(protocol);
    } finally {
      releaseHello.countDown();
      XiaoZhiWebsocket.clients.remove(chatId, session);
      XiaoZhiWebsocket.closeSendContext(chatId);
      ReflectionTestUtils.setField(XiaoZhiWebsocket.class, "xiaoZhiUtil", previousUtil);
    }
  }

  @Test
  void queuedVoiceTextFollowsChatIdWhileMcpFramesStayOnTheirConnection() throws Exception {
    String chatId = "mcp-device-reconnect-test";
    Session oldSession = mock(Session.class);
    Session newSession = mock(Session.class);
    RemoteEndpoint.Basic oldRemote = mock(RemoteEndpoint.Basic.class);
    RemoteEndpoint.Basic newRemote = mock(RemoteEndpoint.Basic.class);
    when(oldSession.isOpen()).thenReturn(true);
    when(oldSession.getBasicRemote()).thenReturn(oldRemote);
    when(newSession.isOpen()).thenReturn(true);
    when(newSession.getBasicRemote()).thenReturn(newRemote);
    CountDownLatch sendStarted = new CountDownLatch(1);
    CountDownLatch releaseSend = new CountDownLatch(1);
    doAnswer(call -> {
      sendStarted.countDown();
      releaseSend.await(5, TimeUnit.SECONDS);
      return null;
    }).when(oldRemote).sendText("in-flight");
    BlockingQueue<String> sent = new LinkedBlockingQueue<>();
    doAnswer(call -> {
      sent.add(call.getArgument(0));
      return null;
    }).when(newRemote).sendText(anyString());
    XiaoZhiWebsocket.clients.put(chatId, oldSession);
    XiaoZhiWebsocket.initSendContext(chatId);
    try {
      XiaoZhiWebsocket.enqueueText(chatId, "in-flight");
      Assertions.assertTrue(sendStarted.await(2, TimeUnit.SECONDS));
      XiaoZhiWebsocket.enqueueControlText(chatId, oldSession, "old-discovery");
      XiaoZhiWebsocket.enqueueText(chatId, "queued voice text");
      XiaoZhiWebsocket.clients.put(chatId, newSession);
      Assertions.assertThrows(IOException.class,
          () -> XiaoZhiWebsocket.enqueueControlText(chatId, oldSession, "stale"));
      XiaoZhiWebsocket.enqueueControlText(chatId, newSession, "server/discover");
      releaseSend.countDown();
      Assertions.assertEquals("queued voice text", sent.poll(2, TimeUnit.SECONDS));
      Assertions.assertEquals("server/discover", sent.poll(2, TimeUnit.SECONDS));
      verify(oldRemote, never()).sendText("old-discovery");
    } finally {
      releaseSend.countDown();
      XiaoZhiWebsocket.clients.remove(chatId);
      XiaoZhiWebsocket.closeSendContext(chatId);
    }
  }
}
