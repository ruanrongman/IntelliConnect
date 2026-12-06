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
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.dao.ProductRepository;
import top.rslly.iot.dao.RodakDeviceRepository;
import top.rslly.iot.dao.TimeScheduleRepository;
import top.rslly.iot.dao.WxProductActiveRepository;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.RodakDeviceEntity;
import top.rslly.iot.models.TimeScheduleEntity;
import top.rslly.iot.param.request.TimeScheduleParam;
import top.rslly.iot.services.agent.TimeScheduleServiceImpl;

class RodakTodoScheduleTest {
  @Test
  void consoleTargetsTheSelectedBoundDeviceWithoutWechatAndRejectsForeignProducts() {
    var schedules = new TimeScheduleServiceImpl();
    var devices = mock(RodakDeviceRepository.class);
    var repository = mock(TimeScheduleRepository.class);
    var products = mock(ProductRepository.class);
    var inbox = mock(RodakInboxService.class);
    var wechat = mock(WxProductActiveRepository.class);
    ReflectionTestUtils.setField(schedules, "rodakDevices", devices);
    ReflectionTestUtils.setField(schedules, "timeScheduleRepository", repository);
    ReflectionTestUtils.setField(schedules, "productRepository", products);
    ReflectionTestUtils.setField(schedules, "rodakInbox", inbox);
    ReflectionTestUtils.setField(schedules, "wxProductActiveRepository", wechat);
    var device = new RodakDeviceEntity();
    device.setStatus("ACTIVE");
    device.setProductId(7);
    String uuid = device.getDeviceUuid();
    when(devices.findLockedByDeviceUuid(uuid)).thenReturn(Optional.of(device));
    when(products.findAllById(anyInt())).thenReturn(List.of(new ProductEntity()));
    when(inbox.isRecipient(uuid, 7, device.getTokenVersion())).thenReturn(true);
    when(repository.saveAndFlush(any(TimeScheduleEntity.class))).thenAnswer(args -> {
      TimeScheduleEntity row = args.getArgument(0);
      row.setId(42);
      return row;
    });
    var request = new TimeScheduleParam();
    request.setProductId(7);
    request.setTaskName("整理工具");
    request.setCron("0/10 * * * * ?");
    request.setTaskMode("todo");
    request.setRodakDeviceId(uuid);
    assertTrue(schedules.postTimeSchedule(request).getSuccess());
    var row = ArgumentCaptor.forClass(TimeScheduleEntity.class);
    verify(inbox).saveTodo(row.capture(), anyLong());
    assertEquals("todo", row.getValue().getExec());
    assertEquals(uuid, row.getValue().getOpenid());
    assertEquals(RodakConversation.scheduleAppId(device.getTokenVersion()),
        row.getValue().getAppid());

    request.setProductId(9);
    assertFalse(schedules.postTimeSchedule(request).getSuccess());
    verify(repository, times(1)).saveAndFlush(any(TimeScheduleEntity.class));
    verifyNoInteractions(wechat);
  }
}
