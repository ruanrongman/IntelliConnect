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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.chroma.ChromaEmbeddingStore;
import dev.langchain4j.store.embedding.qdrant.QdrantEmbeddingStore;
import io.qdrant.client.grpc.JsonWithInt.Value;
import io.qdrant.client.grpc.Points.ScoredPoint;
import io.qdrant.client.grpc.Points.SearchResponse;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class RagConfigTest {

  @Test
  void parsesQdrantSearchResponseWithPayload() throws Exception {
    ScoredPoint point = ScoredPoint.newBuilder()
        .putPayload("text_segment", Value.newBuilder().setStringValue("document text").build())
        .build();
    byte[] response = SearchResponse.newBuilder().addResult(point).build().toByteArray();

    assertEquals("document text", SearchResponse.parseFrom(response).getResult(0)
        .getPayloadOrThrow("text_segment").getStringValue());
  }

  @Test
  void buildsQdrantEmbeddingStoreByDefault() {
    RagConfig config = new RagConfig();
    ReflectionTestUtils.setField(config, "vectorStoreProvider", "qdrant");
    ReflectionTestUtils.setField(config, "qdrantHost", "127.0.0.1");
    ReflectionTestUtils.setField(config, "qdrantPort", 6334);
    ReflectionTestUtils.setField(config, "qdrantUseTls", false);
    ReflectionTestUtils.setField(config, "qdrantCollectionName", "knowledge_chat");
    ReflectionTestUtils.setField(config, "qdrantPayloadTextKey", "text_segment");
    ReflectionTestUtils.setField(config, "qdrantAutoCreateCollection", false);

    EmbeddingModel model = mock(EmbeddingModel.class);
    EmbeddingStore<TextSegment> store = config.knowledgeChatEmbeddingStore(model);
    assertInstanceOf(QdrantEmbeddingStore.class, store);
  }

  @Test
  void fallsBackToChromaWhenConfigured() {
    RagConfig config = new RagConfig();
    ReflectionTestUtils.setField(config, "vectorStoreProvider", "chroma");
    ReflectionTestUtils.setField(config, "knowledgeChatEmbeddingStoreUrl", "http://127.0.0.1:8000");

    EmbeddingModel model = mock(EmbeddingModel.class);
    EmbeddingStore<TextSegment> store = config.knowledgeChatEmbeddingStore(model);
    assertInstanceOf(ChromaEmbeddingStore.class, store);
  }

  @Test
  void resolvesVectorDimensionFromModelOrFallback() {
    RagConfig config = new RagConfig();
    ReflectionTestUtils.setField(config, "embeddingModelName", "bge-small-zh-v1.5-quantized");
    EmbeddingModel model = mock(EmbeddingModel.class);
    when(model.dimension()).thenReturn(768);
    assertEquals(768, config.resolveVectorDimension(model));

    when(model.dimension()).thenReturn(0);
    assertEquals(512, config.resolveVectorDimension(model));

    ReflectionTestUtils.setField(config, "embeddingModelName", "silicon-qwen-Embedding-0.6B");
    assertEquals(1024, config.resolveVectorDimension(null));
  }
}
