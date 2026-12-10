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
package top.rslly.iot.services.knowledgeGraphic;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import java.util.Collections;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.dao.KnowledgeGraphicNodeRepository;
import top.rslly.iot.dao.UserConfigRepository;

class KnowledgeGraphicCircuitBreakerTest {

  private KnowledgeGraphicServiceImpl service;
  private KnowledgeGraphicNodeRepository nodeRepository;
  private EmbeddingModel embeddingModel;
  private EmbeddingStore<TextSegment> embeddingStore;
  private UserConfigRepository userConfigRepository;

  @BeforeEach
  @SuppressWarnings("unchecked")
  void setUp() {
    service = new KnowledgeGraphicServiceImpl();
    nodeRepository = mock(KnowledgeGraphicNodeRepository.class);
    embeddingModel = mock(EmbeddingModel.class);
    embeddingStore = mock(EmbeddingStore.class);
    userConfigRepository = mock(UserConfigRepository.class);

    ReflectionTestUtils.setField(service, "knowledgeGraphicNodeRepository", nodeRepository);
    ReflectionTestUtils.setField(service, "embeddingModel", embeddingModel);
    ReflectionTestUtils.setField(service, "embeddingStore", embeddingStore);
    ReflectionTestUtils.setField(service, "userConfigRepository", userConfigRepository);
    ReflectionTestUtils.setField(service, "queryEnabled", true);
    ReflectionTestUtils.setField(service, "nodeExistsCacheMs", 30_000L);
    ReflectionTestUtils.setField(service, "circuitBreakerFailureThreshold", 2);
    ReflectionTestUtils.setField(service, "circuitBreakerOpenDurationMs", 150L);
  }

  @Test
  void skipsEverythingWhenQueryDisabled() {
    ReflectionTestUtils.setField(service, "queryEnabled", false);

    assertNull(service.queryKnowledgeGraphic("测试问题", 1));
    verifyNoInteractions(nodeRepository, embeddingModel, embeddingStore);
  }

  @Test
  void shortCircuitsAndCachesProductWithoutNodes() {
    when(nodeRepository.existsByProductId(1)).thenReturn(false);

    assertNull(service.queryKnowledgeGraphic("第一轮", 1));
    assertNull(service.queryKnowledgeGraphic("第二轮", 1));

    verify(nodeRepository, times(1)).existsByProductId(1);
    verifyNoInteractions(embeddingModel, embeddingStore);

    // 失效缓存后会重新查询数据库
    service.invalidateProductNodeCache(1);
    assertNull(service.queryKnowledgeGraphic("第三轮", 1));
    verify(nodeRepository, times(2)).existsByProductId(1);
  }

  @Test
  void opensCircuitAfterThresholdFailuresAndRecoversAfterCooldown() throws Exception {
    when(nodeRepository.existsByProductId(1)).thenReturn(true);
    when(embeddingModel.embed(anyString()))
        .thenReturn(Response.from(Embedding.from(new float[] {0.1f})));
    when(embeddingStore.search(any()))
        .thenThrow(new RuntimeException("timeout-1"))
        .thenThrow(new RuntimeException("timeout-2"))
        .thenReturn(new EmbeddingSearchResult<>(Collections.emptyList()));

    // 前 2 次失败达到阈值，触发熔断
    assertNull(service.queryKnowledgeGraphic("q1", 1));
    assertNull(service.queryKnowledgeGraphic("q2", 1));
    // 冷却期内第 3 次直接短路，不再调用 embeddingModel / embeddingStore
    assertNull(service.queryKnowledgeGraphic("q3", 1));
    verify(embeddingStore, times(2)).search(any());

    // 等待冷却时间到期后放行半开探测并恢复
    Thread.sleep(180);
    assertNull(service.queryKnowledgeGraphic("q4", 1));
    verify(embeddingStore, times(3)).search(any());

    // 恢复后再次正常请求不会被熔断
    assertNull(service.queryKnowledgeGraphic("q5", 1));
    verify(embeddingStore, times(4)).search(any());
  }
}
