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
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

public final class OpenApiRequest {
  private OpenApiRequest() {}

  @Data
  @NoArgsConstructor
  public static class Application {
    public static final int MAX_APPLICATIONS = 5;
    public static final int MAX_PRODUCTS = 10;
    public static final int MAX_DEVICES = 100;
    public static final int MAX_DAILY_REQUESTS = 10000;

    @NotBlank
    @Size(max = 80)
    private String name;

    @Min(1)
    @Max(10000)
    private Integer productLimit = MAX_PRODUCTS;

    @Min(1)
    private Integer deviceLimit = MAX_DEVICES;

    @Min(1)
    private Integer dailyLimit = MAX_DAILY_REQUESTS;

    public Application(String name, Integer productLimit, Integer deviceLimit, Integer dailyLimit) {
      this.name = name;
      this.productLimit = productLimit == null ? MAX_PRODUCTS : productLimit;
      this.deviceLimit = deviceLimit == null ? MAX_DEVICES : deviceLimit;
      this.dailyLimit = dailyLimit == null ? MAX_DAILY_REQUESTS : dailyLimit;
    }

    public int resolveProductLimit() {
      return productLimit == null ? MAX_PRODUCTS : productLimit;
    }

    public int resolveDeviceLimit() {
      return deviceLimit == null ? MAX_DEVICES : deviceLimit;
    }

    public int resolveDailyLimit() {
      return dailyLimit == null ? MAX_DAILY_REQUESTS : dailyLimit;
    }
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Key {
    public static final int MAX_ACTIVE_KEYS = 10;

    @NotBlank
    @Size(max = 80)
    private String name;

    @NotEmpty
    private Set<@NotBlank String> scopes;

    @Min(1)
    @Max(100000)
    private int requestsPerMinute;

    @Future
    private Instant expiresAt;
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Product {
    @NotBlank
    @Size(max = 80)
    private String name;
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Binding {
    @Positive
    private int agentId;

    @Pattern(regexp = "[0-9]{6}")
    @NotNull
    private String code;

    @NotBlank
    @Size(max = 80)
    private String nickName;
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class FirmwareRelease {
    @Positive
    private int productId;

    @Positive
    private int firmwareId;

    @NotBlank
    @Size(max = 64)
    private String version;
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Ticket {
    @NotBlank
    @Size(max = 80)
    private String deviceId;

    @Future
    @NotNull
    private Instant expiresAt;
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Activation {
    @NotBlank
    @Size(max = 80)
    private String deviceId;

    @NotBlank
    @Size(min = 16, max = 128)
    private String clientId;

    @NotBlank
    @Size(max = 100)
    private String ticket;

    @Override
    public String toString() {
      return "Activation[redacted]";
    }
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Voice {
    @NotBlank
    @Size(max = 255)
    private String voice;
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Unbind {
    @Positive
    private int id;
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Rename {
    @NotBlank
    @Size(max = 80)
    private String nickName;
  }
}
