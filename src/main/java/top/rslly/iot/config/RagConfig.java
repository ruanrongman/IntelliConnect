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

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.bgesmallzhv15q.BgeSmallZhV15QuantizedEmbeddingModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.chroma.ChromaEmbeddingStore;
import dev.langchain4j.store.embedding.qdrant.QdrantEmbeddingStore;
import io.qdrant.client.QdrantClient;
import io.qdrant.client.QdrantGrpcClient;
import io.qdrant.client.grpc.Collections.Distance;
import io.qdrant.client.grpc.Collections.PayloadSchemaType;
import io.qdrant.client.grpc.Collections.VectorParams;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@Slf4j
public class RagConfig {
  static final List<String> KEYWORD_INDEX_FIELDS =
      List.of("productId", "fileName", "kgProductId", "kgNodeId");

  @Value("${rag.vector_store:qdrant}")
  private String vectorStoreProvider;

  @Value("${rag.embedding_modelName}")
  private String embeddingModelName;

  @Value("${rag.knowledge_chat_embeddingStore_url:http://localhost:8000}")
  private String knowledgeChatEmbeddingStoreUrl;

  @Value("${rag.qdrant.host:localhost}")
  private String qdrantHost;

  @Value("${rag.qdrant.port:6334}")
  private int qdrantPort;

  @Value("${rag.qdrant.api-key:}")
  private String qdrantApiKey;

  @Value("${rag.qdrant.use-tls:false}")
  private boolean qdrantUseTls;

  @Value("${rag.qdrant.collection-name:knowledge_chat}")
  private String qdrantCollectionName;

  @Value("${rag.qdrant.payload-text-key:text_segment}")
  private String qdrantPayloadTextKey;

  @Value("${rag.qdrant.auto-create-collection:true}")
  private boolean qdrantAutoCreateCollection;

  @Value("${ai.siliconFlow-Key:}")
  private String siliconFlowApiKey;

  @Bean
  public EmbeddingModel embeddingModel() {
    if ("bge-small-zh-v1.5-quantized".equals(embeddingModelName)) {
      return new BgeSmallZhV15QuantizedEmbeddingModel();
    } else if ("silicon-qwen-Embedding-0.6B".equals(embeddingModelName)) {
      return OpenAiEmbeddingModel.builder()
          .apiKey(siliconFlowApiKey)
          .baseUrl("https://api.siliconflow.cn/v1")
          .modelName("Qwen/Qwen3-Embedding-0.6B")
          .build();
    } else {
      return null;
    }
  }

  @Bean
  public EmbeddingStore<TextSegment> knowledgeChatEmbeddingStore(EmbeddingModel embeddingModel) {
    String provider = vectorStoreProvider == null
        ? "qdrant"
        : vectorStoreProvider.trim().toLowerCase(Locale.ROOT);
    if ("chroma".equals(provider)) {
      log.info("Initializing ChromaEmbeddingStore: url={}, collection=knowledge_chat",
          knowledgeChatEmbeddingStoreUrl);
      return ChromaEmbeddingStore.builder()
          .baseUrl(knowledgeChatEmbeddingStoreUrl)
          .collectionName("knowledge_chat")
          .logRequests(false)
          .logResponses(false)
          .build();
    }

    QdrantGrpcClient.Builder grpcBuilder =
        QdrantGrpcClient.newBuilder(qdrantHost, qdrantPort, qdrantUseTls);
    if (qdrantApiKey != null && !qdrantApiKey.isBlank()) {
      grpcBuilder.withApiKey(qdrantApiKey);
    }
    QdrantClient client = new QdrantClient(grpcBuilder.build());
    if (qdrantAutoCreateCollection) {
      ensureQdrantCollectionReady(client, embeddingModel);
    }
    log.info("Initializing QdrantEmbeddingStore: host={}, port={}, tls={}, collection={}",
        qdrantHost, qdrantPort, qdrantUseTls, qdrantCollectionName);
    return QdrantEmbeddingStore.builder()
        .client(client)
        .collectionName(qdrantCollectionName)
        .payloadTextKey(qdrantPayloadTextKey)
        .build();
  }

  private void ensureQdrantCollectionReady(QdrantClient client, EmbeddingModel embeddingModel) {
    try {
      boolean exists = Boolean.TRUE.equals(
          client.collectionExistsAsync(qdrantCollectionName).get(5, TimeUnit.SECONDS));
      if (!exists) {
        int dimension = resolveVectorDimension(embeddingModel);
        VectorParams vectorParams = VectorParams.newBuilder()
            .setSize(dimension)
            .setDistance(Distance.Cosine)
            .build();
        client.createCollectionAsync(qdrantCollectionName, vectorParams).get(5, TimeUnit.SECONDS);
        log.info("Created Qdrant collection '{}' (size={}, distance=Cosine)",
            qdrantCollectionName, dimension);
      }
      for (String field : KEYWORD_INDEX_FIELDS) {
        client.createPayloadIndexAsync(qdrantCollectionName, field, PayloadSchemaType.Keyword,
            null, false, null, Duration.ofSeconds(5)).get(5, TimeUnit.SECONDS);
      }
    } catch (Exception e) {
      log.warn("Qdrant collection/index initialization skipped for '{}': {}",
          qdrantCollectionName, e.getMessage());
    }
  }

  int resolveVectorDimension(EmbeddingModel embeddingModel) {
    if (embeddingModel != null) {
      try {
        int dim = embeddingModel.dimension();
        if (dim > 0) {
          return dim;
        }
      } catch (Exception e) {
        log.debug("Failed to read dimension from EmbeddingModel, fallback by model name: {}",
            e.getMessage());
      }
    }
    if ("silicon-qwen-Embedding-0.6B".equals(embeddingModelName)) {
      return 1024;
    }
    return 512;
  }
}
