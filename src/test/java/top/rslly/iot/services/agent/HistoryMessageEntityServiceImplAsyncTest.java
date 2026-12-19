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
package top.rslly.iot.services.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.dao.HistoryMessageRepository;
import top.rslly.iot.dao.ProductRepository;
import top.rslly.iot.models.HistoryMessageEntity;
import top.rslly.iot.services.UserConfigServiceImpl;
import top.rslly.iot.services.thingsModel.ProductServiceImpl;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class HistoryMessageEntityServiceImplAsyncTest {
  @Mock
  private HistoryMessageRepository historyMessageRepository;
  @Mock
  private UserConfigServiceImpl userConfigService;
  @Mock
  private ProductServiceImpl productServiceImpl;
  @Mock
  private ProductRepository productRepository;

  @InjectMocks
  private HistoryMessageEntityServiceImpl service;

  @Test
  void recordHistoryMessagePersistsSynchronouslyByDefaultInUnitTests() {
    service.recordHistoryMessage("chatProduct1debug1", "req-1", "hi", "hello");
    verify(historyMessageRepository).saveAll(anyList());
  }

  @Test
  void recordHistoryMessagePersistsAsynchronouslyWhenEnabled() throws Exception {
    ReflectionTestUtils.setField(service, "asyncPersist", true);
    CountDownLatch saved = new CountDownLatch(1);
    when(historyMessageRepository.saveAll(anyList())).thenAnswer(invocation -> {
      saved.countDown();
      return invocation.<List<HistoryMessageEntity>>getArgument(0);
    });

    service.recordHistoryMessage("chatProduct1debug2", "req-2", "hi", "hello");

    assertTrue(saved.await(3, TimeUnit.SECONDS), "async history save should complete");
    verify(historyMessageRepository).saveAll(anyList());
  }
}
