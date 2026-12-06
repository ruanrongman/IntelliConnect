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

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import top.rslly.iot.models.ScheduleTaskMode;

class RodakTodoReminderTest {
  private static final String EVERY_TEN_MINUTES = "0 0/10 * * * ?";
  private static final long DUE = RodakTodoReminder.nextCron(EVERY_TEN_MINUTES,
      Instant.parse("2026-11-30T09:59:59Z").getEpochSecond());

  @Test
  void legacyTaskTypesStillResolve() {
    assertEquals(ScheduleTaskMode.REMIND, ScheduleTaskMode.stored("false"));
    assertEquals(ScheduleTaskMode.EXECUTE, ScheduleTaskMode.stored("true"));
    assertEquals(ScheduleTaskMode.EXECUTE, ScheduleTaskMode.resolve(null, true));
    assertEquals(ScheduleTaskMode.TODO, ScheduleTaskMode.resolve("todo", false));
  }

  @Test
  void earlySnoozeDoesNotMoveTheNextRegularReminder() {
    var reminder = new RodakTodoReminder(DUE, DUE, null, false);
    var delayed = reminder.snooze(EVERY_TEN_MINUTES, DUE - 180, 30);
    assertEquals(DUE + 1800, delayed.snoozedUntil());
    assertEquals(DUE + 600, delayed.wakeAt());
    assertNull(delayed.fire(EVERY_TEN_MINUTES, DUE, DUE));
    var next = delayed.fire(EVERY_TEN_MINUTES, DUE + 600, DUE + 600);
    assertEquals(DUE + 600, next.dueAt());
    assertNull(next.snoozedUntil());
    assertEquals(DUE + 1200, next.wakeAt());
  }

  @Test
  void restartCoalescesMissedOccurrencesAndDuplicateFireDoesNothing() {
    var saved = new RodakTodoReminder(DUE, DUE + 600, DUE + 300, false);
    var next = saved.fire(EVERY_TEN_MINUTES, saved.wakeAt(), DUE + 1790);
    assertEquals(DUE + 600, next.dueAt());
    assertEquals(DUE + 1800, next.wakeAt());
    assertNull(next.snoozedUntil());
    assertNull(next.fire(EVERY_TEN_MINUTES, saved.wakeAt(), DUE + 1790));
  }

  @Test
  void singleReminderCanBeSnoozedAndCompleted() {
    var pending = new RodakTodoReminder(DUE, null, null, false);
    var delayed = pending.snooze(EVERY_TEN_MINUTES, DUE + 10, 10);
    long wake = DUE + 610;
    assertEquals(wake, delayed.wakeAt());
    var recalled = delayed.fire(EVERY_TEN_MINUTES, wake, wake);
    assertEquals(DUE, recalled.dueAt());
    assertNull(recalled.wakeAt());
    assertNull(delayed.complete().fire(EVERY_TEN_MINUTES, wake, wake));
  }
}
