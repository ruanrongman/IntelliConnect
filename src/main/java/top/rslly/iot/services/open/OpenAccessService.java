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

import java.util.List;
import java.util.Optional;
import top.rslly.iot.models.ApiApplicationEntity;
import top.rslly.iot.models.UserEntity;
import top.rslly.iot.param.response.OpenApiResponse.ProductView;
import top.rslly.iot.param.response.OpenApiResponse.ProviderView;

public interface OpenAccessService {
  Optional<OpenIdentity> authenticate(String header);

  void log(OpenIdentity actor, String method, String route, int status, long duration);

  List<Integer> ids(int appId);

  long deviceCount(List<Integer> ids);

  void requireProduct(int appId, int productId);

  ApiApplicationEntity lock(int id);

  void checkCapacity(ApiApplicationEntity app, int additionalDevices);

  List<ProductView> choices(UserEntity owner);

  void grantNewProduct(ApiApplicationEntity app, int productId);

  void grant(ApiApplicationEntity app, UserEntity account, int productId);

  void revokeGrant(int appId, int productId);

  List<Integer> providerIds(int appId);

  void requireProvider(int appId, int providerId);

  List<ProviderView> authorizedProviders(int appId);

  List<ProviderView> providerChoices(UserEntity account);

  void grantProvider(ApiApplicationEntity app, UserEntity account, int providerId);

  void revokeProviderGrant(int appId, int providerId);
}
