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

import com.fasterxml.jackson.databind.JsonNode;
import top.rslly.iot.services.rodak.RodakPairingService.Rejection;

public record RodakInboxAction(String opId, String action, String noticeId, long expectedRevision,
    String targetId, int snoozeMinutes) {
  public static RodakInboxAction parse(JsonNode body) {
    if (body == null || !body.isObject()) {
      throw invalid();
    }
    String opId = id(body, "opId");
    String noticeId = id(body, "noticeId");
    String action = body.path("action").asText("");
    JsonNode revision = body.path("expectedRevision");
    if (!revision.isIntegralNumber() || !revision.canConvertToLong()
        || revision.longValue() < 0 || revision.longValue() > 0xffffffffL) {
      throw invalid();
    }
    String targetId = null;
    int snoozeMinutes = 0;
    switch (action) {
      case "read" -> {
        if (body.size() != 4) {
          throw invalid();
        }
      }
      case "complete" -> {
        targetId = id(body, "taskId");
        if (body.size() != 5) {
          throw invalid();
        }
      }
      case "snooze" -> {
        targetId = id(body, "occurrenceId");
        JsonNode minutes = body.path("snoozeMinutes");
        if (body.size() != 6 || !minutes.isIntegralNumber() || !minutes.canConvertToInt()
            || (minutes.intValue() != 10 && minutes.intValue() != 30 && minutes.intValue() != 60)) {
          throw invalid();
        }
        snoozeMinutes = minutes.intValue();
      }
      default -> throw invalid();
    }
    return new RodakInboxAction(opId, action, noticeId, revision.longValue(), targetId, snoozeMinutes);
  }

  private static String id(JsonNode body, String field) {
    JsonNode value = body.path(field);
    if (!value.isTextual() || !value.textValue().matches("[!-~]{1,64}")) {
      throw invalid();
    }
    return value.textValue();
  }

  private static Rejection invalid() {
    return new Rejection(400, "invalid inbox action");
  }
}
