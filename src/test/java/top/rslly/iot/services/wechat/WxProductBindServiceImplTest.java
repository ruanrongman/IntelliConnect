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
package top.rslly.iot.services.wechat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import jakarta.persistence.EntityManagerFactory;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.*;
import top.rslly.iot.param.request.Product;
import top.rslly.iot.param.request.QuickProduct;
import top.rslly.iot.param.request.WxBindProduct;
import top.rslly.iot.services.thingsModel.ProductServiceImpl;
import top.rslly.iot.utility.JwtTokenUtil;

@SpringJUnitConfig
class WxProductBindServiceImplTest {
  @Configuration
  @EnableTransactionManagement
  @Import(WxProductBindServiceImpl.class)
  @EnableJpaRepositories(basePackageClasses = WxProductBindRepository.class,
      includeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
          classes = {WxProductBindRepository.class, WxProductActiveRepository.class,
              WxUserRepository.class, ProductRepository.class}))
  static class Config {
    @Bean
    DataSource dataSource() {
      return new DriverManagerDataSource("jdbc:h2:mem:wxBinding;MODE=MySQL;DB_CLOSE_DELAY=-1");
    }

    @Bean
    LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource source) {
      var factory = new LocalContainerEntityManagerFactoryBean();
      factory.setDataSource(source);
      factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
      factory.setManagedTypes(PersistenceManagedTypes.of(WxUserEntity.class.getName(),
          WxProductBindEntity.class.getName(), WxProductActiveEntity.class.getName(),
          ProductEntity.class.getName()));
      factory.setJpaPropertyMap(Map.of("hibernate.dialect", "org.hibernate.dialect.MySQLDialect",
          "hibernate.hbm2ddl.auto", "create-drop"));
      return factory;
    }

    @Bean
    JpaTransactionManager transactionManager(EntityManagerFactory factory) {
      return new JpaTransactionManager(factory);
    }
  }

  @Autowired
  private WxProductBindService service;
  @Autowired
  private WxProductBindRepository bindings;
  @Autowired
  private WxProductActiveRepository active;
  @Autowired
  private WxUserRepository users;
  @Autowired
  private ProductRepository products;
  @Autowired
  private JpaTransactionManager transactionManager;
  @Autowired
  private DataSource dataSource;

  @BeforeEach
  void setUp() {
    active.deleteAll();
    bindings.deleteAll();
    users.deleteAll();
    products.deleteAll();
    for (String app : List.of("official", "mini")) {
      var user = new WxUserEntity();
      user.setAppid(app);
      user.setOpenid("user");
      user.setName(app);
      users.save(user);
    }
    for (String name : List.of("A", "B", "C", "D")) {
      var product = new ProductEntity();
      product.setProductName(name);
      product.setKeyvalue("key");
      products.save(product);
    }
  }

  @Test
  void findsOnlyExistingProductsBoundByTheSameAppAndUser() {
    saveBinding("official", "user", id("B"));
    saveBinding("official", "user", id("A"));
    saveBinding("official", "user", id("A"));
    saveBinding("official", "user", Integer.MAX_VALUE);
    saveBinding("mini", "user", id("C"));
    saveBinding("official", "other", id("D"));

    assertEquals(List.of("A", "B"), service.findBoundProducts("official", "user").stream()
        .map(ProductEntity::getProductName).toList());
    assertEquals(List.of("C"), service.findBoundProducts("mini", "user").stream()
        .map(ProductEntity::getProductName).toList());
    assertTrue(service.findBoundProducts("mini", "other").isEmpty());
    assertEquals(6, bindings.count());
    assertTrue(active.findAll().isEmpty());
  }

  @Test
  void activationFailureRollsBackBindingForBothEntryPoints() {
    var jdbc = new JdbcTemplate(dataSource);
    jdbc.execute(
        "alter table wx_product_active add constraint reject_activation check (product_id = 0)");
    try {
      assertThrows(DataIntegrityViolationException.class,
          () -> service.wxBindProduct("official", "user", "A", "key"));
      assertEquals(0, bindings.count());
      var user = users.findAllByName("official").getFirst();
      int productId = id("A");
      assertThrows(DataIntegrityViolationException.class,
          () -> service.bindProductForUser(user, productId));
      assertEquals(0, bindings.count());
      assertEquals(0, active.count());
    } finally {
      jdbc.execute("alter table wx_product_active drop constraint reject_activation");
    }
  }

  @Test
  void firstBindingAndRebindingActivateTheOnlyProduct() {
    assertFalse(service.wxBindProduct("official", "user", "A", "wrong"));
    assertTrue(service.wxUnBindProduct("official", "user", "A", "key"));
    assertTrue(active.findAll().isEmpty());
    bind("A");
    assertActive(id("A"));
    bind("A");
    assertEquals(1, bindings.count());
    unbind("A");
    assertActive(0);
    bind("B");
    assertActive(id("B"));
  }

  @Test
  void concurrentFirstBindingsKeepOneActiveRow() throws Exception {
    var start = new CyclicBarrier(2);
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var first = pool.submit(() -> {
        start.await(5, TimeUnit.SECONDS);
        return service.wxBindProduct("official", "user", "A", "key");
      });
      var second = pool.submit(() -> {
        start.await(5, TimeUnit.SECONDS);
        return service.wxBindProduct("official", "user", "B", "key");
      });
      assertTrue(first.get(10, TimeUnit.SECONDS));
      assertTrue(second.get(10, TimeUnit.SECONDS));
    }
    assertEquals(2, bindings.count());
    var rows = active.findAllByAppidAndOpenid("official", "user");
    assertEquals(1, rows.size());
    assertTrue(List.of(id("A"), id("B")).contains(rows.getFirst().getProductId()));
  }

  @Test
  void unbindingTheLastLegacyProductCreatesAnExplicitZero() {
    var row = new WxProductBindEntity();
    row.setAppid("official");
    row.setOpenid("user");
    row.setProductId(id("A"));
    bindings.save(row);
    unbind("A");
    assertActive(0);
  }

  @Test
  void preservesSelectionUntilItIsRemovedThenUsesTheRemainingProductCount() {
    bind("A");
    bind("B");
    assertActive(id("A"));
    active.updateProperty("official", "user", id("B"));
    bind("C");
    bind("D");
    unbind("A");
    assertActive(id("B"));
    unbind("B");
    assertActive(0);
    bind("A");
    assertActive(0);
    unbind("A");
    unbind("D");
    assertActive(id("C"));
    bind("B");
    unbind("C");
    assertActive(id("B"));
    unbind("B");
    assertActive(0);
  }

  @Test
  void preservesLegacySingleBindingWhenAddingAnotherProductAndSeparatesApps() {
    var old = new WxProductBindEntity();
    old.setAppid("official");
    old.setOpenid("user");
    old.setProductId(id("A"));
    bindings.save(old);
    assertTrue(service.wxBindProduct("mini", "user", "C", "key"));
    bind("B");
    assertActive(id("A"));
    assertEquals(id("C"), active.findAllByAppidAndOpenid("mini", "user").getFirst().getProductId());
    assertTrue(bindings.findScheduleBindings(id("A"), "official").getFirst().isSelected());
    assertFalse(bindings.findScheduleBindings(id("B"), "official").getFirst().isSelected());
  }

  @Test
  void tokenBindingAndUnbindingUpdateTheSameActiveRow() {
    var request = new WxBindProduct();
    request.setProductName("A");
    request.setProductKey("key");
    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("ROLE_wx_user");
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("official");
      assertTrue(service.wxBindProduct(request, "token").getSuccess());
      assertActive(id("A"));
      assertTrue(service.wxUnBindProduct(request, "token").getSuccess());
      assertActive(0);
    }
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void productCreationAlsoActivatesTheFirstBinding(boolean quick) {
    var creation = new ProductServiceImpl();
    ReflectionTestUtils.setField(creation, "productRepository", products);
    ReflectionTestUtils.setField(creation, "wxUserRepository", users);
    ReflectionTestUtils.setField(creation, "wxProductBindRepository", bindings);
    ReflectionTestUtils.setField(creation, "wxProductBindService", service);
    ReflectionTestUtils.setField(creation, "productRoleRepository",
        mock(ProductRoleRepository.class));
    ReflectionTestUtils.setField(creation, "agentLongMemoryRepository",
        mock(AgentLongMemoryRepository.class));
    var product = new Product();
    product.setProductName("created");
    product.setKeyvalue("key");
    try (var jwt = mockStatic(JwtTokenUtil.class)) {
      jwt.when(() -> JwtTokenUtil.getUserRole("token")).thenReturn("ROLE_wx_user");
      jwt.when(() -> JwtTokenUtil.getUsername("token")).thenReturn("official");
      var result = new TransactionTemplate(transactionManager)
          .execute(status -> quick ? creation.quickCreateProductAndRole(new QuickProduct(), "token")
              : creation.postProduct(product, "token"));
      assertTrue(result.getSuccess());
      assertActive(((ProductEntity) result.getData()).getId());
    }
  }

  private void saveBinding(String appid, String openid, int productId) {
    var binding = new WxProductBindEntity();
    binding.setAppid(appid);
    binding.setOpenid(openid);
    binding.setProductId(productId);
    bindings.save(binding);
  }

  private void bind(String name) {
    assertTrue(service.wxBindProduct("official", "user", name, "key"));
  }

  private void unbind(String name) {
    assertTrue(service.wxUnBindProduct("official", "user", name, "key"));
  }

  private int id(String name) {
    return products.findAllByProductName(name).getFirst().getId();
  }

  private void assertActive(int productId) {
    var rows = active.findAllByAppidAndOpenid("official", "user");
    assertEquals(1, rows.size());
    assertEquals(productId, rows.getFirst().getProductId());
  }
}
