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

public enum ScheduleTaskMode {
  REMIND("remind"),
  EXECUTE("execute"),
  TODO("todo");

  private final String value;

  ScheduleTaskMode(String value) {
    this.value = value;
  }

  public String value() {
    return value;
  }

  public static ScheduleTaskMode resolve(String mode, Boolean legacyExec) {
    if (mode == null) {
      return legacyExec == null ? null : legacyExec ? EXECUTE : REMIND;
    }
    return switch (mode) {
      case "remind" -> REMIND;
      case "execute" -> EXECUTE;
      case "todo" -> TODO;
      default -> null;
    };
  }

  public static ScheduleTaskMode stored(String mode) {
    if ("true".equalsIgnoreCase(mode)) {
      return EXECUTE;
    }
    var parsed = resolve(mode, null);
    return parsed == null ? REMIND : parsed;
  }
}
