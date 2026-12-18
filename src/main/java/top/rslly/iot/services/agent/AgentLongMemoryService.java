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
package top.rslly.iot.services.agent;

import top.rslly.iot.models.AgentLongMemoryEntity;
import top.rslly.iot.param.prompt.AgentLongMemoryDescription;
import top.rslly.iot.param.request.AgentLongMemory;
import top.rslly.iot.param.request.AgentLongMemoryFastInitParam;
import top.rslly.iot.param.request.AgentLongMemoryToolParam;
import top.rslly.iot.utility.result.JsonResult;

import java.util.List;

public interface AgentLongMemoryService {
  List<AgentLongMemoryEntity> findAllById(int id);

  List<AgentLongMemoryEntity> findAllByProductId(int productId);

  JsonResult<?> getLongMemory(String token);

  JsonResult<?> getLongMemoryPage(String token, int pageNum, int pageSize, Integer productId);

  JsonResult<?> getLongMemoryByProductId(int productId);

  List<AgentLongMemoryDescription> getDescription(int productId);

  JsonResult<?> postLongMemory(AgentLongMemory agentLongMemory);

  JsonResult<?> fastInitLongMemory(AgentLongMemoryFastInitParam agentLongMemoryFastInitParam);

  Boolean updateLongMemory(AgentLongMemoryToolParam agentLongMemoryToolParam);

  JsonResult<?> deleteLongMemory(int id);
}
