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
package top.rslly.iot.utility;

import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Self-pacing micro-batch writer backed by a bounded queue and a single virtual-thread flusher.
 *
 * <p>
 * Under low traffic, items flush immediately as soon as they arrive. Under high concurrency, items
 * arriving while the previous batch is committing accumulate in the queue and are flushed together
 * in one {@code saveAll} transaction, drastically reducing MySQL commit/fsync overhead.
 */
@Slf4j
public final class AsyncBatchWriter<T> {
  private final String name;
  private final int batchSize;
  private final long pollTimeoutMs;
  private final LinkedBlockingQueue<T> queue;
  private final Consumer<List<T>> batchConsumer;
  private final AtomicBoolean started = new AtomicBoolean(false);
  private final AtomicBoolean stopped = new AtomicBoolean(false);
  private final AtomicLong droppedCount = new AtomicLong(0);
  private volatile Thread workerThread;

  public AsyncBatchWriter(String name, int batchSize, long pollTimeoutMs, int maxQueueSize,
      Consumer<List<T>> batchConsumer) {
    this.name = name;
    this.batchSize = Math.max(1, batchSize);
    this.pollTimeoutMs = Math.max(10L, pollTimeoutMs);
    this.queue = new LinkedBlockingQueue<>(Math.max(batchSize, maxQueueSize));
    this.batchConsumer = batchConsumer;
  }

  public boolean enqueue(T item) {
    if (item == null || stopped.get()) {
      return false;
    }
    ensureStarted();
    boolean accepted = queue.offer(item);
    if (!accepted) {
      long dropped = droppedCount.incrementAndGet();
      if (dropped == 1 || dropped % 100 == 0) {
        log.warn("AsyncBatchWriter[{}] queue full, dropped {} items so far", name, dropped);
      }
    }
    return accepted;
  }

  public void enqueueAll(List<T> items) {
    if (items == null || items.isEmpty() || stopped.get()) {
      return;
    }
    ensureStarted();
    for (T item : items) {
      enqueue(item);
    }
  }

  public void shutdown() {
    if (!stopped.compareAndSet(false, true)) {
      return;
    }
    Thread thread = workerThread;
    if (thread != null) {
      thread.interrupt();
      try {
        thread.join(3_000L);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    drainRemaining();
  }

  private void ensureStarted() {
    if (started.compareAndSet(false, true)) {
      workerThread = Thread.ofVirtual().name("batch-writer-" + name).start(this::runLoop);
    }
  }

  private void runLoop() {
    List<T> batch = new ArrayList<>(batchSize);
    while (!stopped.get() || !queue.isEmpty()) {
      try {
        T first = queue.poll(pollTimeoutMs, TimeUnit.MILLISECONDS);
        if (first == null) {
          continue;
        }
        batch.clear();
        batch.add(first);
        if (batchSize > 1) {
          queue.drainTo(batch, batchSize - 1);
        }
        flushBatch(batch);
      } catch (InterruptedException e) {
        if (stopped.get()) {
          break;
        }
      }
    }
    drainRemaining();
  }

  private void drainRemaining() {
    List<T> batch = new ArrayList<>(batchSize);
    while (!queue.isEmpty()) {
      batch.clear();
      queue.drainTo(batch, batchSize);
      if (!batch.isEmpty()) {
        flushBatch(batch);
      }
    }
  }

  private void flushBatch(List<T> batch) {
    try {
      batchConsumer.accept(new ArrayList<>(batch));
    } catch (Exception e) {
      log.warn("AsyncBatchWriter[{}] flush failed for {} items", name, batch.size(), e);
    }
  }
}
