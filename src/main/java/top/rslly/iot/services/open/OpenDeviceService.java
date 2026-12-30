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
package top.rslly.iot.services.open;

import org.springframework.data.domain.Pageable;
import top.rslly.iot.param.request.OpenApiRequest.Activation;
import top.rslly.iot.param.request.OpenApiRequest.Binding;
import top.rslly.iot.utility.result.JsonResult;

public interface OpenDeviceService {
  JsonResult<?> devices(int app, Pageable page);

  JsonResult<?> device(int app, int id);

  JsonResult<?> stats(int app);

  JsonResult<?> bind(int app, Binding request);

  JsonResult<?> unbind(int app, int id);

  JsonResult<?> rename(int app, int id, String nickName);

  JsonResult<?> activate(Activation request);
}
