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
package top.rslly.iot.param.request;

import jakarta.validation.constraints.*;
import java.time.Instant;
import java.util.Set;

public final class OpenApiRequest {
  private OpenApiRequest() {}

  public record Application(@NotBlank @Size(max = 80) String name,
      @Min(1) @Max(10000) Integer productLimit, @Min(1) Integer deviceLimit, @Min(1) Integer dailyLimit) {
    public static final int MAX_APPLICATIONS = 5;
    public static final int MAX_PRODUCTS = 10;
    public static final int MAX_DEVICES = 100;
    public static final int MAX_DAILY_REQUESTS = 10000;

    public Application {
      if (productLimit == null) productLimit = MAX_PRODUCTS;
      if (deviceLimit == null) deviceLimit = MAX_DEVICES;
      if (dailyLimit == null) dailyLimit = MAX_DAILY_REQUESTS;
    }
  }

  public record Key(@NotBlank @Size(max = 80) String name, @NotEmpty Set<@NotBlank String> scopes,
      @Min(1) @Max(100000) int requestsPerMinute, @Future Instant expiresAt) {
    public static final int MAX_ACTIVE_KEYS = 10;
  }

  public record Product(@NotBlank @Size(max = 80) String name) {}

  public record Binding(@Positive int agentId, @Pattern(regexp = "[0-9]{6}") @NotNull String code,
      @NotBlank @Size(max = 80) String nickName) {}

  public record FirmwareRelease(@Positive int productId, @Positive int firmwareId,
      @NotBlank @Size(max = 64) String version) {}

  public record Ticket(@NotBlank @Size(max = 80) String deviceId,
      @Future @NotNull Instant expiresAt) {}

  public record Activation(@NotBlank @Size(max = 80) String deviceId,
      @NotBlank @Size(min = 16, max = 128) String clientId,
      @NotBlank @Size(max = 100) String ticket) {
    @Override
    public String toString() {
      return "Activation[redacted]";
    }
  }
}
