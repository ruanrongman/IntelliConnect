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
package top.rslly.iot.param.response;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import top.rslly.iot.models.LlmProviderInformationEntity;
import top.rslly.iot.models.OtaEntity;
import top.rslly.iot.models.OtaXiaozhiEntity;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.ProductRoleEntity;

public final class OpenApiResponse {
  private OpenApiResponse() {}

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class Issued {
    private int id;
    private String secret;

    @Override
    public String toString() {
      return "Issued[id=" + id + "]";
    }
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class ProductView {
    private int productId;
    private String name;

    public static ProductView of(ProductEntity p) {
      return new ProductView(p.getId(), p.getProductName());
    }
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class AgentView {
    private int agentId;
    private int productId;
    private String assistantName;
    private String userName;
    private String role;
    private String roleIntroduction;
    private String voice;

    public static AgentView of(ProductRoleEntity a) {
      return new AgentView(a.getId(), a.getProductId(), a.getAssistantName(), a.getUserName(),
          a.getRole(), a.getRoleIntroduction(), a.getVoice());
    }
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class DeviceView {
    private int id;
    private int productId;
    private String deviceId;
    private String nickName;
    private String boardType;
    private String boardName;
    private String status;

    public static DeviceView of(OtaXiaozhiEntity d) {
      return new DeviceView(d.getId(), d.getProductId(), d.getDeviceId(), d.getNickName(),
          d.getBoardType(), d.getBoardName(), d.getStatus());
    }
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class FirmwareView {
    private int firmwareId;
    private int productId;
    private String name;

    public static FirmwareView of(OtaEntity f) {
      return new FirmwareView(f.getId(), f.getProductId(), f.getName());
    }
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class ProviderView {
    private int providerId;
    private String providerName;
    private String type;

    public static ProviderView of(LlmProviderInformationEntity p) {
      return new ProviderView(p.getId(), p.getProviderName(), p.getType());
    }
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public static class ProviderModelsView {
    private int providerId;
    private String providerName;
    private String type;
    private List<String> models;
  }
}
