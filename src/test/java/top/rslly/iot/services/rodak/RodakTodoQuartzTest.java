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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.quartz.TriggerKey;
import org.quartz.impl.StdSchedulerFactory;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.utility.QuartzManager;
import top.rslly.iot.utility.SpringBeanUtils;

class RodakTodoQuartzTest {
  @Test
  void restoresOverdueReminderAndRearmsTheSameQuartzJob() throws Exception {
    var config = new Properties();
    config.setProperty("org.quartz.scheduler.instanceName", "rodak-todo-test");
    config.setProperty("org.quartz.threadPool.threadCount", "1");
    config.setProperty("org.quartz.threadPool.class", "org.quartz.simpl.SimpleThreadPool");
    config.setProperty("org.quartz.jobStore.class", "org.quartz.simpl.RAMJobStore");
    var factory = new StdSchedulerFactory(config);
    var quartz = factory.getScheduler();
    var previousFactory = ReflectionTestUtils.getField(QuartzManager.class, "schedulerFactory");
    var previousContext = SpringBeanUtils.getApplicationContext();
    var inbox = mock(RodakInboxService.class);
    var scheduler = new RodakTodoScheduler(inbox);
    var fired = new CountDownLatch(2);
    long due = Instant.now().minusSeconds(60).getEpochSecond();
    long nextDue = Instant.now().plusSeconds(2).getEpochSecond();
    var pending = new AtomicReference<>(due);
    when(inbox.pendingTodoIds()).thenReturn(List.of(42));
    when(inbox.todoWakeAt(42)).thenAnswer(call -> pending.get());
    doAnswer(call -> {
      pending.set(nextDue);
      fired.countDown();
      return null;
    }).when(inbox).fireTodo(42, due);
    doAnswer(call -> {
      pending.set(null);
      fired.countDown();
      return null;
    }).when(inbox).fireTodo(42, nextDue);
    try (var context = new StaticApplicationContext()) {
      context.getBeanFactory().registerSingleton("rodakTodoScheduler", scheduler);
      context.refresh();
      SpringBeanUtils.setApplicationContext(context);
      ReflectionTestUtils.setField(QuartzManager.class, "schedulerFactory", factory);
      scheduler.restore();
      assertTrue(fired.await(8, TimeUnit.SECONDS));
      verify(inbox).fireTodo(42, due);
      verify(inbox).fireTodo(42, nextDue);
      QuartzManager.syncRodakTodo(99, Instant.now().plusSeconds(3600).getEpochSecond());
      assertNotNull(quartz.getTrigger(new TriggerKey("99", "rodak-todo")));
      QuartzManager.syncRodakTodo(99, null);
      assertNull(quartz.getTrigger(new TriggerKey("99", "rodak-todo")));
    } finally {
      scheduler.shutdown();
      quartz.shutdown(true);
      ReflectionTestUtils.setField(QuartzManager.class, "schedulerFactory", previousFactory);
      SpringBeanUtils.setApplicationContext(previousContext);
    }
  }
}
