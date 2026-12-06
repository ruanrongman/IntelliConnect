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
package top.rslly.iot.services.rodak;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import top.rslly.iot.dao.RodakInboxNoticeRepository;
import top.rslly.iot.dao.RodakInboxOperationRepository;
import top.rslly.iot.dao.RodakInboxStateRepository;
import top.rslly.iot.dao.RodakInboxTodoRepository;
import top.rslly.iot.dao.TimeScheduleRepository;

class RodakInboxJpaRepositoryTest {
  @Test
  void bootsMappingsAndValidatesJpaQueriesWithMySqlDialect() {
    var factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(mock(DataSource.class));
    factory.setPackagesToScan("top.rslly.iot.models");
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.dialect", "org.hibernate.dialect.MySQLDialect",
        "hibernate.boot.allow_jdbc_metadata_access", false, "hibernate.hbm2ddl.auto", "none"));
    factory.afterPropertiesSet();
    try (var entityManager = factory.getObject().createEntityManager()) {
      var repositories = new JpaRepositoryFactory(entityManager);
      repositories.setBeanFactory(new DefaultListableBeanFactory());
      for (Class<?> repository : List.of(RodakInboxNoticeRepository.class,
          RodakInboxOperationRepository.class, RodakInboxStateRepository.class,
          RodakInboxTodoRepository.class, TimeScheduleRepository.class)) {
        assertNotNull(repositories.getRepository(repository));
      }
    } finally {
      factory.destroy();
    }
  }
}
