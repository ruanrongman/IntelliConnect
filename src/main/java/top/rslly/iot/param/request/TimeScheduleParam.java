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

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class TimeScheduleParam {
  @NotBlank(message = "taskName 不能为空")
  @Size(min = 1, max = 255, message = "taskName 长度必须在 1 到 255 之间")
  private String taskName;
  @NotBlank(message = "cron 不能为空")
  @Size(min = 1, max = 255, message = "cron 长度必须在 1 到 255 之间")
  private String cron;
  private Boolean exec;
  private String taskMode;
  @Size(max = 36)
  private String rodakDeviceId;
  @Size(max = 255, message = "execCommand 长度不能超过 255")
  private String execCommand;
  @NotNull
  private Integer productId;
}
