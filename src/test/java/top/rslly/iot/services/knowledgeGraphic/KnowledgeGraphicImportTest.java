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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.store.embedding.EmbeddingStore;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.*;
import top.rslly.iot.utility.result.ResultCode;

@SpringJUnitConfig
class KnowledgeGraphicImportTest {
  @Configuration
  @EnableTransactionManagement
  @Import(KnowledgeGraphicServiceImpl.class)
  @EnableJpaRepositories(basePackageClasses = ProductRepository.class,
      includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
          classes = {ProductRepository.class, KnowledgeGraphicNodeRepository.class,
              KnowledgeGraphicRelationRepository.class, KnowledgeGraphicAttributeRepository.class,
              KnowledgeGraphicSearchCountRepository.class}))
  static class Config {
    @Bean
    DataSource dataSource() {
      return new DriverManagerDataSource("jdbc:h2:mem:kgImport;DB_CLOSE_DELAY=-1");
    }

    @Bean
    LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource source) {
      var factory = new LocalContainerEntityManagerFactoryBean();
      factory.setDataSource(source);
      factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
      factory.setManagedTypes(PersistenceManagedTypes.of(ProductEntity.class.getName(),
          KnowledgeGraphicNodeEntity.class.getName(),
          KnowledgeGraphicRelationEntity.class.getName(),
          KnowledgeGraphicAttributeEntity.class.getName(),
          KnowledgeGraphicSearchCountEntity.class.getName()));
      factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-only",
          "hibernate.hbm2ddl.create_namespaces", true, "hibernate.globally_quoted_identifiers",
          true,
          "hibernate.globally_quoted_identifiers_skip_column_definitions", true));
      return factory;
    }

    @Bean
    JpaTransactionManager transactionManager(EntityManagerFactory factory) {
      return new JpaTransactionManager(factory);
    }
  }

  private static final String GRAPH = """
      {"nodes":[{"name":"灯","des":"客厅灯","attributes":["白色","可调光"]},{"name":"客厅"}],
       "relations":[{"name":"位于","from":"灯","to":"客厅"}]}
      """;
  @Autowired
  KnowledgeGraphicService service;
  @Autowired
  ProductRepository products;
  @Autowired
  KnowledgeGraphicNodeRepository nodes;
  @Autowired
  KnowledgeGraphicRelationRepository relations;
  @Autowired
  KnowledgeGraphicAttributeRepository attributes;
  @Autowired
  DataSource source;
  @MockitoBean
  UserConfigRepository userConfig;
  @MockitoBean
  EmbeddingModel model;
  @MockitoBean
  EmbeddingStore<TextSegment> store;
  @MockitoBean(name = "taskExecutor")
  TaskExecutor executor;
  int productId;

  @BeforeEach
  void prepare() {
    productId = products.save(new ProductEntity()).getId();
  }

  private MockMultipartFile file(String content) {
    return new MockMultipartFile("file", "graph.json", "application/json",
        content.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void roundTripAcrossProductsAndReimportAfterClear() {
    assertTrue(service.importKnowledgeGraphic(productId, file(GRAPH)).getSuccess());
    String export = service.getKnowledgeGraphicJSON(productId);
    int other = products.save(new ProductEntity()).getId();
    assertTrue(service.importKnowledgeGraphic(other, file(export)).getSuccess());
    assertEquals(export, service.getKnowledgeGraphicJSON(other));
    var lamp = nodes.findFirstByNameAndProductIdOrderByIdAsc("灯", other);
    assertEquals("客厅灯", lamp.getDes());
    assertEquals(2, attributes.getAllByBelong(lamp.getId()).size());
    var edge = relations.getAllByFrom(lamp.getId()).getFirst();
    assertEquals("位于", edge.getDes());
    assertEquals(nodes.findFirstByNameAndProductIdOrderByIdAsc("客厅", other).getId(), edge.getTo());
    assertTrue(service.deleteNodes(other).getSuccess());
    assertEquals(export, service.getKnowledgeGraphicJSON(productId));
    assertTrue(service.importKnowledgeGraphic(other, file(export)).getSuccess());
    assertEquals(export, service.getKnowledgeGraphicJSON(other));
  }

  @Test
  void existingSingleNodeCannotBeOverwritten() {
    assertTrue(service.importKnowledgeGraphic(productId,
        file("{\"nodes\":[{\"name\":\"灯\",\"des\":\"原描述\"}],\"relations\":[]}")).getSuccess());
    var result = service.importKnowledgeGraphic(productId, file(GRAPH));
    assertEquals(ResultCode.ENTITY_EXIST.getCode(), result.getErrorCode());
    assertEquals("当前知识图谱已有数据，仅支持向空知识图谱导入", result.getErrorMsg());
    var existing = nodes.findAllByProductId(productId);
    assertEquals(1, existing.size());
    assertEquals("原描述", existing.getFirst().getDes());
    verify(executor).execute(any());
  }

  @Test
  void concurrentImportsOnlyCommitOnce() throws Exception {
    var start = new CyclicBarrier(2);
    try (var pool = Executors.newFixedThreadPool(2)) {
      java.util.concurrent.Callable<Integer> attempt = () -> {
        start.await(5, TimeUnit.SECONDS);
        return service.importKnowledgeGraphic(productId, file(GRAPH)).getErrorCode();
      };
      var first = pool.submit(attempt);
      var second = pool.submit(attempt);
      assertEquals(List.of(200, ResultCode.ENTITY_EXIST.getCode()),
          List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)).stream()
              .sorted().toList());
    }
    assertEquals(2, nodes.findAllByProductId(productId).size());
    verify(executor).execute(any());
  }

  @Test
  void failedRelationWriteRollsBackNodesAndAttributes() {
    var sql = new JdbcTemplate(source);
    String table = "ALTER TABLE \"cwliot1.8\".\"knowledge_graphic_relation\" ";
    sql.execute(table + "ADD CONSTRAINT reject_edge CHECK (\"des\" <> '拒绝写入')");
    long before = attributes.count();
    try {
      assertThrows(DataAccessException.class,
          () -> service.importKnowledgeGraphic(productId, file(GRAPH.replace("位于", "拒绝写入"))));
      assertFalse(nodes.existsByProductId(productId));
      assertEquals(before, attributes.count());
      verifyNoInteractions(executor, model, store);
    } finally {
      sql.execute(table + "DROP CONSTRAINT reject_edge");
    }
  }

  @Test
  void schedulesEmbeddingsForCommittedNodes() {
    assertTrue(service.importKnowledgeGraphic(productId, file(GRAPH)).getSuccess());
    var job = ArgumentCaptor.forClass(Runnable.class);
    verify(executor).execute(job.capture());
    verifyNoInteractions(model, store);
    when(model.embed(anyString())).thenReturn(Response.from(Embedding.from(new float[] {1})));
    job.getValue().run();
    verify(model).embed("客厅灯");
    verify(model).embed("客厅");
    verify(store, times(2)).add(any(Embedding.class), any(TextSegment.class));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "not json", "{}", "{\"nodes\":[],\"relations\":[]}",
      "{\"nodes\":[{\"name\":\"A\"},{\"name\":\" A \"}],\"relations\":[]}",
      "{\"nodes\":[{\"name\":\"A\",\"attributes\":[1]}],\"relations\":[]}",
      "{\"nodes\":[{\"name\":\"A\"}],\"relations\":[{\"from\":\"A\",\"to\":\"B\",\"name\":\"x\"}]}"})
  void invalidFileLeavesNoData(String json) {
    var result = service.importKnowledgeGraphic(productId, file(json));
    assertEquals(ResultCode.PARAM_NOT_VALID.getCode(), result.getErrorCode());
    assertFalse(nodes.existsByProductId(productId));
    verifyNoInteractions(executor);
  }

  @Test
  void rejectsDuplicateRelations() {
    String edge = "{\"from\":\"灯\",\"to\":\"客厅\",\"name\":\"位于\"}";
    String duplicate = GRAPH.replace("\"relations\":[", "\"relations\":[" + edge + ",");
    assertFalse(service.importKnowledgeGraphic(productId, file(duplicate)).getSuccess());
    assertFalse(nodes.existsByProductId(productId));
  }

  @Test
  void rejectsWrongFileTypeAndTrailingContent() {
    var wrongExtension = new MockMultipartFile("file", "graph.txt", "text/plain",
        GRAPH.getBytes(StandardCharsets.UTF_8));
    assertFalse(service.importKnowledgeGraphic(productId, wrongExtension).getSuccess());
    assertFalse(service.importKnowledgeGraphic(productId, file(GRAPH + "{}")).getSuccess());
    assertFalse(nodes.existsByProductId(productId));
  }

  @Test
  void rejectsOverlongFieldsInsteadOfTruncating() {
    assertFalse(service.importKnowledgeGraphic(productId,
        file(GRAPH.replace("\"灯\"", "\"" + "字".repeat(51) + "\""))).getSuccess());
    for (String field : List.of("客厅灯", "可调光", "位于")) {
      String json = GRAPH.replace(field, "字".repeat(256));
      assertFalse(service.importKnowledgeGraphic(productId, file(json)).getSuccess());
    }
    assertFalse(nodes.existsByProductId(productId));
  }
}
