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

import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.quartz.SchedulerException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import top.rslly.iot.services.rodak.RodakInboxService.TodoScheduleChanged;
import top.rslly.iot.utility.QuartzManager;

@Component
public class RodakTodoScheduler {
  private static final Logger LOG = LoggerFactory.getLogger(RodakTodoScheduler.class);
  private final RodakInboxService inbox;
  private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(
      Thread.ofPlatform().daemon().name("rodak-todo-scheduler").factory());

  public RodakTodoScheduler(RodakInboxService inbox) {
    this.inbox = inbox;
  }

  public void restore() {
    inbox.pendingTodoIds().forEach(taskId -> enqueue(taskId, 0));
  }

  @TransactionalEventListener
  public void changed(TodoScheduleChanged event) {
    enqueue(event.taskId(), 0);
  }

  public void fire(int taskId, long wakeAt) {
    try {
      inbox.fireTodo(taskId, wakeAt);
      enqueue(taskId, 0);
    } catch (RuntimeException failure) {
      LOG.warn("Failed to fire Rodak todo {}, retrying", taskId, failure);
      enqueue(taskId, 5);
    }
  }

  private void enqueue(int taskId, long delaySeconds) {
    if (!worker.isShutdown()) {
      worker.schedule(() -> sync(taskId), delaySeconds, TimeUnit.SECONDS);
    }
  }

  private void sync(int taskId) {
    try {
      QuartzManager.syncRodakTodo(taskId, inbox.todoWakeAt(taskId));
    } catch (SchedulerException | RuntimeException failure) {
      LOG.warn("Failed to schedule Rodak todo {}, retrying", taskId, failure);
      enqueue(taskId, 5);
    }
  }

  @PreDestroy
  void shutdown() {
    worker.shutdownNow();
  }
}
