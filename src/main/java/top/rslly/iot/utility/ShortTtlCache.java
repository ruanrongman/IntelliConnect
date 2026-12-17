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

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Lightweight, lock-free-read, bounded short-TTL local cache for hot read-only metadata.
 *
 * <p>
 * When {@code ttlMs <= 0}, caching is bypassed completely so direct unit tests that do not inject
 * Spring {@code @Value} properties continue to hit mocked repositories on every call.
 */
public final class ShortTtlCache<K, V> {
  private record CacheEntry<V>(V value,
  long expiresAtNanos)
  {
  }

  private final int maxEntries;
  private final ConcurrentHashMap<K, CacheEntry<V>> entries = new ConcurrentHashMap<>();

  public ShortTtlCache(int maxEntries) {
    this.maxEntries = Math.max(16, maxEntries);
  }

  public V getOrLoad(K key, long ttlMs, Supplier<V> loader) {
    if (key == null || ttlMs <= 0L) {
      return loader.get();
    }
    long now = System.nanoTime();
    CacheEntry<V> cached = entries.get(key);
    if (cached != null && now < cached.expiresAtNanos) {
      return cached.value;
    }
    V loaded = loader.get();
    put(key, loaded, ttlMs);
    return loaded;
  }

  public void put(K key, V value, long ttlMs) {
    if (key == null || ttlMs <= 0L) {
      return;
    }
    long now = System.nanoTime();
    if (entries.size() >= maxEntries && !entries.containsKey(key)) {
      evictExpired(now);
      if (entries.size() >= maxEntries) {
        entries.clear();
      }
    }
    entries.put(key, new CacheEntry<>(value, now + TimeUnit.MILLISECONDS.toNanos(ttlMs)));
  }

  public void invalidate(K key) {
    if (key != null) {
      entries.remove(key);
    }
  }

  public void invalidateIf(Predicate<K> predicate) {
    if (predicate != null) {
      entries.keySet().removeIf(predicate);
    }
  }

  public void invalidateAll() {
    entries.clear();
  }

  private void evictExpired(long now) {
    for (Map.Entry<K, CacheEntry<V>> entry : entries.entrySet()) {
      if (now >= entry.getValue().expiresAtNanos) {
        entries.remove(entry.getKey(), entry.getValue());
      }
    }
  }
}
