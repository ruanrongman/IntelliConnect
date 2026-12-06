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
package top.rslly.iot.services.rodak;

import java.time.Instant;
import java.util.Date;
import org.quartz.CronExpression;
import java.text.ParseException;

record RodakTodoReminder(long dueAt, Long nextCronAt, Long snoozedUntil, boolean done) {
  static Long nextCron(String cron, long after) {
    try {
      var next = new CronExpression(cron).getNextValidTimeAfter(Date.from(Instant.ofEpochSecond(after)));
      return next == null ? null : next.toInstant().getEpochSecond();
    } catch (ParseException e) {
      throw new IllegalArgumentException("Invalid task cron", e);
    }
  }

  Long wakeAt() {
    if (done || nextCronAt == null) {
      return done ? null : snoozedUntil;
    }
    if (snoozedUntil == null) {
      return nextCronAt;
    }
    return Math.min(snoozedUntil, nextCronAt);
  }

  RodakTodoReminder snooze(String cron, long now, int minutes) {
    long until = Math.max(now, dueAt) + minutes * 60L;
    Long next = nextCronAt != null && nextCronAt == dueAt ? nextCron(cron, dueAt) : nextCronAt;
    return new RodakTodoReminder(dueAt, next, until, false);
  }

  RodakTodoReminder complete() {
    return new RodakTodoReminder(dueAt, null, null, true);
  }

  RodakTodoReminder fire(String cron, long expected, long now) {
    Long wake = wakeAt();
    if (wake == null || wake != expected || now < expected) {
      return null;
    }
    if (nextCronAt != null && nextCronAt <= now) {
      // Coalesce overdue reminders and let a new occurrence replace an older snooze.
      return new RodakTodoReminder(nextCronAt, nextCron(cron, now), null, false);
    }
    return new RodakTodoReminder(dueAt, nextCronAt, null, false);
  }
}
