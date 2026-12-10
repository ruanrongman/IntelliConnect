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
package top.rslly.iot.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import top.rslly.iot.utility.ai.voice.SlieroVadListener;

/**
 * 服务启动就绪后预热 Silero VAD ONNX 共享会话池，消除首台小智设备建连时的冷启动卡顿。
 */
@Component
@Slf4j
public class VadWarmupRunner {

  @Value("${ai.vad.warmup-enabled:true}")
  private boolean warmupEnabled;

  @Value("${ai.vad.warmup-async:true}")
  private boolean warmupAsync;

  @EventListener(ApplicationReadyEvent.class)
  public void onApplicationReady() {
    if (!warmupEnabled) {
      log.info("Silero VAD 启动预热已禁用");
      return;
    }
    if (warmupAsync) {
      Thread.ofVirtual().name("silero-vad-warmup").start(SlieroVadListener::warmUp);
    } else {
      SlieroVadListener.warmUp();
    }
  }
}
