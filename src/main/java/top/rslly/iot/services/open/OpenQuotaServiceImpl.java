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
package top.rslly.iot.services.open;

import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OpenQuotaServiceImpl implements OpenQuotaService {
  private final StringRedisTemplate redis;

  // Count accepted calls only. Both keys use the same Redis Cluster slot.
  private static final DefaultRedisScript<Long> TAKE = new DefaultRedisScript<>("""
      if tonumber(redis.call('get',KEYS[1]) or '0') >= tonumber(ARGV[1]) then return 0 end
      if tonumber(redis.call('get',KEYS[2]) or '0') >= tonumber(ARGV[2]) then return 0 end
      if redis.call('incr',KEYS[1]) == 1 then redis.call('expire',KEYS[1],65) end
      if redis.call('incr',KEYS[2]) == 1 then redis.call('expire',KEYS[2],86500) end
      return 1
      """, Long.class);

  private static final DefaultRedisScript<Long> TAKE_SINGLE = new DefaultRedisScript<>("""
      if tonumber(redis.call('get',KEYS[1]) or '0') >= tonumber(ARGV[1]) then return 0 end
      if redis.call('incr',KEYS[1]) == 1 then redis.call('expire',KEYS[1],65) end
      return 1
      """, Long.class);

  @Override
  public boolean take(OpenIdentity actor) {
    long now = Instant.now().getEpochSecond();
    String minute = prefix(actor) + "key:" + actor.keyId() + ":" + now / 60;
    Long allowed = redis.execute(TAKE, List.of(minute, day(actor, now)),
        String.valueOf(actor.requestsPerMinute()), String.valueOf(actor.dailyLimit()));
    return Long.valueOf(1).equals(allowed);
  }

  @Override
  public boolean takeActivation(String clientKey) {
    String key = (clientKey == null || clientKey.isBlank()) ? "unknown" : clientKey.strip();
    long minute = Instant.now().getEpochSecond() / 60;
    Long allowed = redis.execute(TAKE_SINGLE,
        List.of("ic:open:activate:" + key + ":" + minute),
        String.valueOf(ACTIVATION_LIMIT_PER_MINUTE));
    return Long.valueOf(1).equals(allowed);
  }

  @Override
  public long used(OpenIdentity actor) {
    String value = redis.opsForValue().get(day(actor, Instant.now().getEpochSecond()));
    return value == null ? 0 : Long.parseLong(value);
  }

  private String prefix(OpenIdentity actor) {
    return "ic:open:{" + actor.applicationId() + "}:";
  }

  private String day(OpenIdentity actor, long now) {
    return prefix(actor) + "day:" + now / 86400;
  }
}
