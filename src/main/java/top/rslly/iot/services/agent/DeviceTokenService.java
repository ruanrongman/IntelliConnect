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

import java.time.Duration;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Optional;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import top.rslly.iot.dao.OtaXiaozhiRepository;
import top.rslly.iot.models.OtaXiaozhiEntity;
import top.rslly.iot.utility.OpenCredentials;

@Service
@RequiredArgsConstructor
public class DeviceTokenService {
  private final StringRedisTemplate redis;
  private final OtaXiaozhiRepository devices;
  private static final String PREFIX = "ic:device:";

  public String issue(OtaXiaozhiEntity binding) {
    String token = OpenCredentials.generate("ic_dt_");
    redis.opsForValue().set(PREFIX + OpenCredentials.digest(token),
        Integer.toString(binding.getId()), Duration.ofHours(24));
    return token;
  }

  public Optional<OtaXiaozhiEntity> resolve(String authorization) {
    if (authorization == null)
      return Optional.empty();
    String token = authorization.startsWith("Bearer ") ? authorization.substring(7) : authorization;
    if (!token.matches("ic_dt_[A-Za-z0-9_-]{43}"))
      return Optional.empty();
    String id = redis.opsForValue().get(PREFIX + OpenCredentials.digest(token));
    return id == null ? Optional.empty()
        : devices.findAllById(Integer.parseInt(id)).stream().findFirst();
  }

  public boolean matches(String header, String deviceId, int productId) {
    return resolve(header)
        .filter(d -> d.getProductId() == productId && d.getDeviceId().equalsIgnoreCase(deviceId))
        .isPresent();
  }

  // Keep the existing six-digit code protocol. Pin the device's Client-Id on first pairing.
  private static final SecureRandom RANDOM = new SecureRandom();

  public String pair(String deviceId, String clientId) {
    String digest = clientId == null || clientId.isBlank() ? "" : OpenCredentials.digest(clientId);
    for (int i = 0; i < 10; i++) {
      String code = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1000000));
      if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(PREFIX + "pair:" + code,
          deviceId + "|" + digest, Duration.ofMinutes(5))))
        return code;
    }
    throw new IllegalStateException("Cannot allocate pairing code");
  }

  public Optional<Pairing> consume(String code) {
    String pair = redis.opsForValue().getAndDelete(PREFIX + "pair:" + code);
    if (pair == null)
      return Optional.empty();
    int i = pair.lastIndexOf('|');
    return Optional.of(
        new Pairing(pair.substring(0, i), i == pair.length() - 1 ? null : pair.substring(i + 1)));
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Pairing {
    private String deviceId;
    private String clientDigest;
  }
}
