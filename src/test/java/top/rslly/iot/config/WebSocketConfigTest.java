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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import jakarta.websocket.server.ServerContainer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.mock.web.MockServletContext;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

class WebSocketConfigTest {

  private static final String SERVER_CONTAINER_ATTR =
      "jakarta.websocket.server.ServerContainer";

  private WebApplicationContextRunner contextRunner(ServerContainer serverContainer) {
    MockServletContext servletContext = new MockServletContext();
    servletContext.setAttribute(SERVER_CONTAINER_ATTR, serverContainer);
    return new WebApplicationContextRunner()
        .withInitializer(ctx -> ctx.setServletContext(servletContext))
        .withUserConfiguration(WebSocketConfig.class);
  }

  @Test
  void appliesReasonableDefaultBufferSizes() {
    ServerContainer serverContainer = mock(ServerContainer.class);

    contextRunner(serverContainer).run(context -> {
      ServletServerContainerFactoryBean factory =
          context.getBean(ServletServerContainerFactoryBean.class);
      assertEquals(WebSocketConfig.DEFAULT_MAX_TEXT_MESSAGE_BUFFER_SIZE,
          factory.getMaxTextMessageBufferSize());
      assertEquals(WebSocketConfig.DEFAULT_MAX_BINARY_MESSAGE_BUFFER_SIZE,
          factory.getMaxBinaryMessageBufferSize());
      assertEquals(WebSocketConfig.DEFAULT_MAX_SESSION_IDLE_TIMEOUT_MS,
          factory.getMaxSessionIdleTimeout());
      verify(serverContainer)
          .setDefaultMaxTextMessageBufferSize(WebSocketConfig.DEFAULT_MAX_TEXT_MESSAGE_BUFFER_SIZE);
      verify(serverContainer).setDefaultMaxBinaryMessageBufferSize(
          WebSocketConfig.DEFAULT_MAX_BINARY_MESSAGE_BUFFER_SIZE);
      verify(serverContainer)
          .setDefaultMaxSessionIdleTimeout(WebSocketConfig.DEFAULT_MAX_SESSION_IDLE_TIMEOUT_MS);
    });
  }

  @Test
  void allowsOverridingBufferSizesViaProperties() {
    ServerContainer serverContainer = mock(ServerContainer.class);

    contextRunner(serverContainer)
        .withPropertyValues(
            "websocket.max-text-message-buffer-size=262144",
            "websocket.max-binary-message-buffer-size=32768",
            "websocket.max-session-idle-timeout-ms=120000")
        .run(context -> {
          ServletServerContainerFactoryBean factory =
              context.getBean(ServletServerContainerFactoryBean.class);
          assertEquals(262144, factory.getMaxTextMessageBufferSize());
          assertEquals(32768, factory.getMaxBinaryMessageBufferSize());
          assertEquals(120000L, factory.getMaxSessionIdleTimeout());
          verify(serverContainer).setDefaultMaxTextMessageBufferSize(262144);
          verify(serverContainer).setDefaultMaxBinaryMessageBufferSize(32768);
          verify(serverContainer).setDefaultMaxSessionIdleTimeout(120000L);
        });
  }

  @Test
  void rejectsInvalidConfigurationValues() {
    WebSocketConfig config = new WebSocketConfig();

    assertThrows(IllegalArgumentException.class,
        () -> config.createWebSocketContainer(0, 65536, 9000000L));
    assertThrows(IllegalArgumentException.class,
        () -> config.createWebSocketContainer(131072, -1, 9000000L));
    assertThrows(IllegalArgumentException.class,
        () -> config.createWebSocketContainer(131072, 65536, -1L));
  }
}
