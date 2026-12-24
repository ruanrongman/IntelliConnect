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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.dao.ProductRepository;
import top.rslly.iot.dao.TimeScheduleRepository;
import top.rslly.iot.dao.WxProductBindRepository;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.TimeScheduleEntity;
import top.rslly.iot.models.WxProductActiveEntity;
import top.rslly.iot.models.WxProductBindEntity;
import top.rslly.iot.param.request.TimeScheduleParam;
import top.rslly.iot.utility.QuartzManager;
import top.rslly.iot.utility.result.ResultCode;

class TimeScheduleWechatTest {
  @Test
  void productCancellationDoesNotDeleteAnotherProductsTask() {
    var tasks = mock(TimeScheduleRepository.class);
    var schedules = new TimeScheduleServiceImpl();
    ReflectionTestUtils.setField(schedules, "timeScheduleRepository", tasks);
    var other = new TimeScheduleEntity();
    other.setProductId(8);
    when(tasks.findAllLockedByAppidAndOpenidAndTaskName("official", "user", "浇水"))
        .thenReturn(List.of(other));
    assertFalse(schedules.cancelSchedule("official", "user", "浇水", 7));
    verify(tasks, never()).delete(any());
  }

  @Test
  void resolvesOfficialAccountRecipientsPerUserAndReportsConsoleErrors() {
    var source = new DriverManagerDataSource("jdbc:h2:mem:scheduleWx;MODE=MySQL;DB_CLOSE_DELAY=-1");
    var factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(source);
    factory.setManagedTypes(PersistenceManagedTypes.of(WxProductBindEntity.class.getName(),
        WxProductActiveEntity.class.getName()));
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.dialect", "org.hibernate.dialect.MySQLDialect",
        "hibernate.hbm2ddl.auto", "create-drop"));
    factory.afterPropertiesSet();
    try (var em = factory.getObject().createEntityManager();
        var quartz = mockStatic(QuartzManager.class)) {
      var repositories = new JpaRepositoryFactory(em);
      repositories.setBeanFactory(new DefaultListableBeanFactory());
      var bindings = repositories.getRepository(WxProductBindRepository.class);
      var schedules = new TimeScheduleServiceImpl();
      var products = mock(ProductRepository.class);
      var tasks = mock(TimeScheduleRepository.class);
      when(products.findAllById(7)).thenReturn(List.of(new ProductEntity()));
      when(tasks.saveAll(anyList())).thenAnswer(call -> call.getArgument(0));
      ReflectionTestUtils.setField(schedules, "wxProductBindRepository", bindings);
      ReflectionTestUtils.setField(schedules, "wxAppid", "official");
      ReflectionTestUtils.setField(schedules, "productRepository", products);
      ReflectionTestUtils.setField(schedules, "timeScheduleRepository", tasks);
      var request = new TimeScheduleParam();
      request.setProductId(7);
      request.setTaskName("浇水");
      request.setCron("0 30 8 * * ?");
      request.setTaskMode("remind");
      var jdbc = new JdbcTemplate(source);
      jdbc.update("insert into wx_product_bind(appid,openid,product_id) values ('mini','mini',7)");
      jdbc.update(
          "insert into wx_product_active(appid,openid,product_id) values ('official','old',7)");
      assertEquals(ResultCode.SCHEDULE_WECHAT_NOT_BOUND.getMessage(),
          schedules.postTimeSchedule(request).getErrorMsg());

      jdbc.update("""
          insert into wx_product_bind(appid,openid,product_id) values
          ('official','other',7), ('official','other',8),
          ('official','unselected',7), ('official','unselected',8)
          """);
      jdbc.update(
          "insert into wx_product_active(appid,openid,product_id) values ('official','other',8)");
      assertEquals(ResultCode.SCHEDULE_PRODUCT_NOT_ACTIVE.getMessage(),
          schedules.postTimeSchedule(request).getErrorMsg());
      verifyNoInteractions(tasks);
      quartz.verifyNoInteractions();

      jdbc.update("""
          insert into wx_product_bind(appid,openid,product_id) values
          ('official','single',7), ('official','single',7), ('mini','single',8),
          ('official','active',7), ('official','active',8)
          """);
      jdbc.update(
          "insert into wx_product_active(appid,openid,product_id) values ('official','active',7)");
      var result = schedules.postTimeSchedule(request);
      assertTrue(result.getSuccess());
      var rows = (List<TimeScheduleEntity>) result.getData();
      assertEquals(List.of("active", "single"),
          rows.stream().map(TimeScheduleEntity::getOpenid).sorted().toList());
      assertTrue(rows.stream().allMatch(row -> "official".equals(row.getAppid())));
    } finally {
      factory.destroy();
    }
  }
}
