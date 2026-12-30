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

import top.rslly.iot.models.ApiApplicationEntity;
import top.rslly.iot.param.request.OpenApiRequest.Application;
import top.rslly.iot.param.request.OpenApiRequest.Key;
import top.rslly.iot.param.request.OpenApiRequest.Ticket;
import top.rslly.iot.param.response.OpenApiResponse.Issued;
import top.rslly.iot.utility.result.JsonResult;

public interface ApiApplicationService {
  enum State {
    ENABLE,
    DISABLE,
    REVOKE
  }

  JsonResult<?> applications(int page, int size);

  JsonResult<?> details(int id);

  JsonResult<?> logs(int id, int page, int size);

  JsonResult<?> create(Application request);

  JsonResult<?> enable(int id, boolean enabled);

  JsonResult<?> grant(int id, int productId);

  JsonResult<?> revokeGrant(int id, int productId);

  JsonResult<?> grantProvider(int id, int providerId);

  JsonResult<?> revokeProviderGrant(int id, int providerId);

  JsonResult<?> issue(int id, Key request);

  JsonResult<?> change(int id, int keyId, State state);

  JsonResult<?> ticket(Ticket request, String admin);

  ApiApplicationEntity createHardwareApplication(Application request, String creator);

  Issued issueHardwareKey(ApiApplicationEntity app, Key request);
}
