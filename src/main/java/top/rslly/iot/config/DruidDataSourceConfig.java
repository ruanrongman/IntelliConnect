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

import com.alibaba.druid.pool.DruidDataSource;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Explicitly binds {@code spring.datasource.druid.*} pool settings on Spring Boot 3, where legacy
 * {@code druid-spring-boot-starter} 1.x auto-configuration is not loaded and Druid otherwise falls
 * back to its default {@code maxActive=8}.
 */
@Configuration
@ConditionalOnClass(DruidDataSource.class)
public class DruidDataSourceConfig {

  @Bean(initMethod = "init", destroyMethod = "close")
  @ConditionalOnMissingBean(DataSource.class)
  public DataSource dataSource(
      DataSourceProperties properties,
      @Value("${spring.datasource.druid.initial-size:10}") int initialSize,
      @Value("${spring.datasource.druid.min-idle:10}") int minIdle,
      @Value("${spring.datasource.druid.max-active:80}") int maxActive,
      @Value("${spring.datasource.druid.max-wait:60000}") long maxWait,
      @Value("${spring.datasource.druid.time-between-eviction-runs-millis:60000}") long timeBetweenEvictionRunsMillis,
      @Value("${spring.datasource.druid.min-evictable-idle-time-millis:300000}") long minEvictableIdleTimeMillis,
      @Value("${spring.datasource.druid.validation-query:SELECT 1 FROM DUAL}") String validationQuery,
      @Value("${spring.datasource.druid.test-while-idle:true}") boolean testWhileIdle,
      @Value("${spring.datasource.druid.test-on-borrow:false}") boolean testOnBorrow,
      @Value("${spring.datasource.druid.test-on-return:false}") boolean testOnReturn,
      @Value("${spring.datasource.druid.keep-alive:true}") boolean keepAlive,
      @Value("${spring.datasource.druid.pool-prepared-statements:true}") boolean poolPreparedStatements,
      @Value("${spring.datasource.druid.max-pool-prepared-statement-per-connection-size:20}") int maxPoolPreparedStatementPerConnectionSize) {
    DruidDataSource dataSource = properties.initializeDataSourceBuilder()
        .type(DruidDataSource.class)
        .build();
    dataSource.setInitialSize(initialSize);
    dataSource.setMinIdle(minIdle);
    dataSource.setMaxActive(maxActive);
    dataSource.setMaxWait(maxWait);
    dataSource.setTimeBetweenEvictionRunsMillis(timeBetweenEvictionRunsMillis);
    dataSource.setMinEvictableIdleTimeMillis(minEvictableIdleTimeMillis);
    dataSource.setValidationQuery(validationQuery);
    dataSource.setTestWhileIdle(testWhileIdle);
    dataSource.setTestOnBorrow(testOnBorrow);
    dataSource.setTestOnReturn(testOnReturn);
    dataSource.setKeepAlive(keepAlive);
    dataSource.setPoolPreparedStatements(poolPreparedStatements);
    dataSource.setMaxPoolPreparedStatementPerConnectionSize(
        maxPoolPreparedStatementPerConnectionSize);
    return dataSource;
  }
}
