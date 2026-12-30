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
import top.rslly.iot.param.request.ProductLlmModel;
import top.rslly.iot.param.request.ProductRole;
import top.rslly.iot.param.request.ProductVoiceDiy;
import top.rslly.iot.param.response.OpenApiResponse.AgentView;
import top.rslly.iot.utility.result.JsonResult;

public interface OpenCatalogService {
  JsonResult<?> info(OpenIdentity actor);

  JsonResult<?> usage(OpenIdentity actor);

  JsonResult<?> products(int app, Pageable page);

  JsonResult<?> product(int app, int id);

  JsonResult<?> createProduct(int app, String name);

  JsonResult<?> agents(int app, Pageable page);

  JsonResult<?> agent(int app, int id);

  AgentView loadAgentView(int app, int id);

  JsonResult<?> createAgent(int app, ProductRole request);

  AgentView createAgentView(int app, ProductRole request);

  JsonResult<?> updateAgent(OpenIdentity actor, int id, ProductRole request);

  JsonResult<?> deleteAgent(int app, int id);

  JsonResult<?> voices();

  JsonResult<?> voice(int app, int id, String voice);

  JsonResult<?> settings(int app, int id, ProductVoiceDiy request);

  JsonResult<?> providers(int app);

  JsonResult<?> providerModels(int app, int providerId);

  JsonResult<?> models(int app);

  JsonResult<?> model(int app, int id, ProductLlmModel request);
}
