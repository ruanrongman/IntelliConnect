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

import static org.springframework.http.HttpStatus.*;

import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.*;
import top.rslly.iot.param.request.ProductLlmModel;
import top.rslly.iot.param.request.ProductRole;
import top.rslly.iot.param.request.ProductVoiceDiy;
import top.rslly.iot.param.response.OpenApiResponse.AgentView;
import top.rslly.iot.param.response.OpenApiResponse.ProductView;
import top.rslly.iot.param.response.OpenApiResponse.ProviderModelsView;
import top.rslly.iot.param.response.OpenApiResponse.ProviderView;
import top.rslly.iot.services.agent.*;
import top.rslly.iot.utility.OpenCredentials;
import top.rslly.iot.utility.ai.voice.VoiceTimbre;
import top.rslly.iot.utility.result.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class OpenCatalogServiceImpl implements OpenCatalogService {
  private final OpenAccessService access;
  private final ApiApplicationRepository applications;
  private final OpenQuotaService quota;
  private final ProductRepository products;
  private final ProductRoleRepository agents;
  private final ProductRoleService roles;
  private final ProductVoiceDiyService voices;
  private final ProductLlmModelService models;
  private final LlmProviderInformationService llmProviders;
  @Value("${ai.minimax.tts.enabled:false}")
  private boolean minimax;

  @Override
  public JsonResult<?> info(OpenIdentity actor) {
    var app = applications.findById(actor.applicationId())
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    var ids = access.ids(app.getId());
    return ResultTool.success(Map.of("appId", app.getId(), "appName", app.getName(),
        "productCount", ids.size(), "productLimit", app.getProductLimit(),
        "deviceCount", access.deviceCount(ids), "deviceLimit", app.getDeviceLimit(),
        "scopes", actor.scopes(), "requestsPerMinute", actor.requestsPerMinute()));
  }

  @Override
  public JsonResult<?> usage(OpenIdentity actor) {
    long used = quota.used(actor);
    return ResultTool.success(Map.of("dailyLimit", actor.dailyLimit(), "used", used, "remaining",
        Math.max(0, actor.dailyLimit() - used)));
  }

  @Override
  public JsonResult<?> products(int app, Pageable page) {
    return ResultTool.success(
        products.findAllByIdIn(access.ids(app), page).map(ProductView::of));
  }

  @Override
  public JsonResult<?> product(int app, int id) {
    access.requireProduct(app, id);
    return ResultTool.success(ProductView.of(products.findAllById(id).stream().findFirst()
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND))));
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> createProduct(int app, String name) {
    return ResultTool.success(createProductView(app, name));
  }

  private ProductView createProductView(int app, String name) {
    var application = access.lock(app);
    if (access.ids(app).size() >= application.getProductLimit())
      throw new ResponseStatusException(CONFLICT, "产品数量已达上限");
    if (!products.findAllByProductName(name.strip()).isEmpty())
      throw new ResponseStatusException(CONFLICT, "产品名称已存在");
    var product = new ProductEntity();
    product.setProductName(name.strip());
    product.setRegister(1);
    product.setKeyvalue(OpenCredentials.generate("").substring(0, 32));
    try {
      product = products.saveAndFlush(product);
    } catch (DataIntegrityViolationException e) {
      throw new ResponseStatusException(CONFLICT, "产品名称已存在");
    }
    access.grantNewProduct(application, product.getId());
    return ProductView.of(product);
  }

  @Override
  public JsonResult<?> agents(int app, Pageable page) {
    return ResultTool.success(
        agents.findAllByProductIdIn(access.ids(app), page).map(AgentView::of));
  }

  @Override
  public JsonResult<?> agent(int app, int id) {
    return ResultTool.success(loadAgentView(app, id));
  }

  @Override
  public AgentView loadAgentView(int app, int id) {
    return AgentView.of(load(app, id));
  }

  private ProductRoleEntity load(int app, int id) {
    var agent = agents.findById(id).orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    access.requireProduct(app, agent.getProductId());
    return agent;
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> createAgent(int app, ProductRole request) {
    return ResultTool.success(createAgentView(app, request));
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public AgentView createAgentView(int app, ProductRole request) {
    if (request.getProductId() == 0) {
      request.setProductId(
          createProductView(app, UUID.randomUUID().toString().replace("-", "")).getProductId());
    } else {
      access.requireProduct(app, request.getProductId());
      if (products.findLockedById(request.getProductId()).isEmpty())
        throw new ResponseStatusException(NOT_FOUND);
    }
    return saved(roles.postProductRole(request));
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> updateAgent(OpenIdentity actor, int id, ProductRole request) {
    var current = load(actor.applicationId(), id);
    if (!Objects.equals(request.getVoice(), current.getVoice())
        && !actor.scopes().contains("voice:write"))
      throw new ResponseStatusException(FORBIDDEN);
    request.setProductId(current.getProductId());
    return ResultTool.success(saved(roles.putProductRole(request)));
  }

  private AgentView saved(JsonResult<?> result) {
    if (!result.getSuccess())
      throw new ResponseStatusException(BAD_REQUEST, result.getErrorMsg());
    return AgentView.of((ProductRoleEntity) result.getData());
  }

  @Override
  public JsonResult<?> deleteAgent(int app, int id) {
    return roles.deleteProductRole(load(app, id).getId());
  }

  @Override
  public JsonResult<?> voices() {
    var list = VoiceTimbre.stream().filter(v -> minimax || !v.getTimbre().startsWith("minimax-"))
        .map(v -> Map.of("voice", v.getTimbre(), "description", v.getTimbreDescription())).toList();
    return ResultTool.success(list);
  }

  @Override
  public JsonResult<?> voice(int app, int id, String voice) {
    var request = new ProductRole();
    BeanUtils.copyProperties(load(app, id), request);
    request.setVoice(voice);
    return roles.putProductRole(request).getSuccess() ? ResultTool.success()
        : ResultTool.fail(ResultCode.PARAM_NOT_VALID);
  }

  @Override
  public JsonResult<?> settings(int app, int id, ProductVoiceDiy request) {
    request.setProductId(load(app, id).getProductId());
    return voices.postProductVoiceDiy(request);
  }

  @Override
  public JsonResult<?> providers(int app) {
    return ResultTool.success(access.authorizedProviders(app));
  }

  @Override
  public JsonResult<?> providerModels(int app, int providerId) {
    access.requireProvider(app, providerId);
    ProviderView provider = access.authorizedProviders(app).stream()
        .filter(p -> p.getProviderId() == providerId).findFirst()
        .orElseThrow(() -> new ResponseStatusException(FORBIDDEN, "供应商未授权或无权访问"));
    List<String> modelNames = fetchProviderModelNames(providerId, true);
    return ResultTool.success(new ProviderModelsView(provider.getProviderId(),
        provider.getProviderName(), provider.getType(), modelNames));
  }

  @Override
  public JsonResult<?> models(int app) {
    List<ProviderView> authorized = access.authorizedProviders(app);
    List<ProviderModelsView> result = new ArrayList<>();
    for (ProviderView provider : authorized) {
      List<String> modelNames = fetchProviderModelNames(provider.getProviderId(), false);
      result.add(new ProviderModelsView(provider.getProviderId(), provider.getProviderName(),
          provider.getType(), modelNames));
    }
    return ResultTool.success(result);
  }

  @Override
  public JsonResult<?> model(int app, int id, ProductLlmModel request) {
    var agent = load(app, id);
    if (request.getProviderId() <= 0)
      throw new ResponseStatusException(BAD_REQUEST, "请指定有效的供应商 ID");
    access.requireProvider(app, request.getProviderId());
    List<String> available = fetchProviderModelNames(request.getProviderId(), true);
    if (!available.contains(request.getModelName()))
      throw new ResponseStatusException(BAD_REQUEST, "模型不属于已授权供应商");
    request.setProductId(agent.getProductId());
    return models.postProductLlmModel(request).getSuccess() ? ResultTool.success()
        : ResultTool.fail(ResultCode.PARAM_NOT_VALID);
  }

  private List<String> fetchProviderModelNames(int providerId, boolean strict) {
    JsonResult<?> res = llmProviders.getLLmProviderModelList(providerId);
    if (res == null || !Boolean.TRUE.equals(res.getSuccess())
        || !(res.getData()instanceof Collection<?> items)) {
      if (strict)
        throw new ResponseStatusException(BAD_REQUEST, "无法获取该供应商的可用模型列表");
      log.warn("Failed to load model list for authorized provider {}", providerId);
      return List.of();
    }
    List<String> names = new ArrayList<>(items.size());
    for (Object item : items) {
      if (item instanceof String name && !name.isBlank()) {
        names.add(name);
      }
    }
    return names;
  }
}
