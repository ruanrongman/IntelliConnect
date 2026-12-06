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
package top.rslly.iot.models;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "rodak_inbox_todo")
@Getter
@Setter
public class RodakInboxTodoEntity {
  @Id
  @Column(name = "task_id")
  private Integer taskId;

  @Column(name = "device_id", nullable = false)
  private long deviceId;
  @Column(name = "binding_version", nullable = false)
  private long bindingVersion;
  @Column(name = "notice_id", nullable = false, length = 64)
  private String noticeId;
  @Column(name = "due_at")
  private long dueAt;
  @Column(name = "next_cron_at")
  private Long nextCronAt;
  @Column(name = "snoozed_until")
  private Long snoozedUntil;
  private boolean done;
}
