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

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ShortTtlCacheTest {

  @Test
  void getOrLoadCachesWithinTtlAndInvalidatesOnDemand() {
    ShortTtlCache<String, String> cache = new ShortTtlCache<>(32);
    AtomicInteger loads = new AtomicInteger();

    String first = cache.getOrLoad("k1", 5_000L, () -> "v" + loads.incrementAndGet());
    String second = cache.getOrLoad("k1", 5_000L, () -> "v" + loads.incrementAndGet());

    assertEquals("v1", first);
    assertEquals("v1", second);
    assertEquals(1, loads.get());

    cache.invalidate("k1");
    String third = cache.getOrLoad("k1", 5_000L, () -> "v" + loads.incrementAndGet());
    assertEquals("v2", third);
    assertEquals(2, loads.get());
  }

  @Test
  void getOrLoadBypassesCacheWhenTtlIsZeroOrNegative() {
    ShortTtlCache<String, String> cache = new ShortTtlCache<>(32);
    AtomicInteger loads = new AtomicInteger();

    assertEquals("v1", cache.getOrLoad("k1", 0L, () -> "v" + loads.incrementAndGet()));
    assertEquals("v2", cache.getOrLoad("k1", 0L, () -> "v" + loads.incrementAndGet()));
    assertEquals(2, loads.get());
  }

  @Test
  void invalidateIfRemovesMatchingPrefixEntries() {
    ShortTtlCache<String, String> cache = new ShortTtlCache<>(32);
    AtomicInteger loads = new AtomicInteger();

    cache.getOrLoad("1:a", 5_000L, () -> "v" + loads.incrementAndGet());
    cache.getOrLoad("1:b", 5_000L, () -> "v" + loads.incrementAndGet());
    cache.getOrLoad("2:a", 5_000L, () -> "v" + loads.incrementAndGet());

    cache.invalidateIf(key -> key.startsWith("1:"));

    assertEquals("v4", cache.getOrLoad("1:a", 5_000L, () -> "v" + loads.incrementAndGet()));
    assertEquals("v3", cache.getOrLoad("2:a", 5_000L, () -> "v" + loads.incrementAndGet()));
  }
}
