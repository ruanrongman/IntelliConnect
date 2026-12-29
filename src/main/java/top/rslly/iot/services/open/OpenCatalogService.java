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
import static org.springframework.http.HttpStatus.*;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.*;
import top.rslly.iot.param.request.ProductRole;
import top.rslly.iot.param.request.ProductLlmModel;
import top.rslly.iot.param.request.ProductVoiceDiy;
import top.rslly.iot.services.agent.*;
import top.rslly.iot.utility.OpenCredentials;
import top.rslly.iot.utility.ai.voice.VoiceTimbre;
import top.rslly.iot.utility.result.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class OpenCatalogService {
  private final OpenAccessService access;
  private final ApiApplicationRepository applications;
  private final OpenQuota quota;
  private final ProductRepository products;
  private final ProductRoleRepository agents;
  private final ProductRoleServiceImpl roles;
  private final ProductVoiceDiyServiceImpl voices;
  private final ProductLlmModelServiceImpl models;
  @Value("${ai.minimax.tts.enabled:false}")
  private boolean minimax;
  @Value("${open-api.models:}")
  private String allowedModels;

  public record ProductView(int productId, String name) {
    static ProductView of(ProductEntity p) {
      return new ProductView(p.getId(), p.getProductName());
    }
  }

  public record AgentView(int agentId, int productId, String assistantName, String userName,
      String role, String roleIntroduction, String voice) {
    static AgentView of(ProductRoleEntity a) {
      return new AgentView(a.getId(), a.getProductId(), a.getAssistantName(), a.getUserName(),
          a.getRole(), a.getRoleIntroduction(), a.getVoice());
    }
  }

  public Map<String, Object> info(OpenIdentity actor) {
    var app = applications.findById(actor.applicationId())
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    var ids = access.ids(app.getId());
    return Map.of("appId", app.getId(), "appName", app.getName(), "productCount", ids.size(),
        "productLimit", app.getProductLimit(),
        "deviceCount", access.deviceCount(ids), "deviceLimit", app.getDeviceLimit(), "scopes",
        actor.scopes(), "requestsPerMinute", actor.requestsPerMinute());
  }

  public Map<String, Object> usage(OpenIdentity actor) {
    long used = quota.used(actor);
    return Map.of("dailyLimit", actor.dailyLimit(), "used", used, "remaining",
        Math.max(0, actor.dailyLimit() - used));
  }

  public Page<ProductView> products(int app, Pageable page) {
    return products.findAllByIdIn(access.ids(app), page).map(ProductView::of);
  }

  public ProductView product(int app, int id) {
    access.requireProduct(app, id);
    return ProductView.of(products.findAllById(id).stream().findFirst()
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND)));
  }

  @Transactional
  public ProductView createProduct(int app, String name) {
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

  public Page<AgentView> agents(int app, Pageable page) {
    return agents.findAllByProductIdIn(access.ids(app), page).map(AgentView::of);
  }

  public AgentView agent(int app, int id) {
    return AgentView.of(load(app, id));
  }

  private ProductRoleEntity load(int app, int id) {
    var agent = agents.findById(id).orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    access.requireProduct(app, agent.getProductId());
    return agent;
  }

  @Transactional
  public AgentView createAgent(int app, ProductRole request) {
    if (request.getProductId() == 0) {
      request.setProductId(
          createProduct(app, UUID.randomUUID().toString().replace("-", "")).productId());
    } else {
      access.requireProduct(app, request.getProductId());
      if (products.findLockedById(request.getProductId()).isEmpty())
        throw new ResponseStatusException(NOT_FOUND);
    }
    return saved(roles.postProductRole(request));
  }

  @Transactional
  public AgentView updateAgent(OpenIdentity actor, int id, ProductRole request) {
    var current = load(actor.applicationId(), id);
    if (!Objects.equals(request.getVoice(), current.getVoice())
        && !actor.scopes().contains("voice:write"))
      throw new ResponseStatusException(FORBIDDEN);
    request.setProductId(current.getProductId());
    return saved(roles.putProductRole(request));
  }

  private AgentView saved(JsonResult<?> result) {
    if (!result.getSuccess())
      throw new ResponseStatusException(BAD_REQUEST, result.getErrorMsg());
    return AgentView.of((ProductRoleEntity) result.getData());
  }

  public JsonResult<?> deleteAgent(int app, int id) {
    return roles.deleteProductRole(load(app, id).getId());
  }

  public List<Map<String, String>> voices() {
    return VoiceTimbre.stream().filter(v -> minimax || !v.getTimbre().startsWith("minimax-"))
        .map(v -> Map.of("voice", v.getTimbre(), "description", v.getTimbreDescription())).toList();
  }

  public JsonResult<?> voice(int app, int id, String voice) {
    var request = new ProductRole();
    BeanUtils.copyProperties(load(app, id), request);
    request.setVoice(voice);
    return roles.putProductRole(request).getSuccess() ? ResultTool.success()
        : ResultTool.fail(ResultCode.PARAM_NOT_VALID);
  }

  public JsonResult<?> settings(int app, int id, ProductVoiceDiy request) {
    request.setProductId(load(app, id).getProductId());
    return voices.postProductVoiceDiy(request);
  }

  // Only platform-approved provider/model pairs. Do not expose provider records or credentials.
  private record Model(int provider, String name) {}

  private List<Model> catalog() {
    if (allowedModels == null || allowedModels.isBlank())
      return List.of();
    List<Model> result = new ArrayList<>();
    for (String entry : allowedModels.split(",")) {
      String trimmed = entry.strip();
      if (trimmed.isEmpty())
        continue;
      String[] pair = trimmed.split(":", 2);
      if (pair.length < 2) {
        log.warn("Ignoring malformed open-api.models entry: {}", trimmed);
        continue;
      }
      String modelName = pair[1].strip();
      if (modelName.isEmpty()) {
        log.warn("Ignoring open-api.models entry with empty model name: {}", trimmed);
        continue;
      }
      try {
        int providerId = Integer.parseInt(pair[0].strip());
        if (providerId <= 0) {
          log.warn("Ignoring open-api.models entry with non-positive provider id: {}", trimmed);
          continue;
        }
        result.add(new Model(providerId, modelName));
      } catch (NumberFormatException e) {
        log.warn("Ignoring open-api.models entry with invalid provider id: {}", trimmed);
      }
    }
    return result;
  }

  public List<String> models() {
    return catalog().stream().map(Model::name).toList();
  }

  public JsonResult<?> model(int app, int id, ProductLlmModel request) {
    request.setProductId(load(app, id).getProductId());
    var selected =
        catalog().stream().filter(m -> m.name().equals(request.getModelName())).findFirst()
            .orElseThrow(() -> new ResponseStatusException(BAD_REQUEST));
    request.setProviderId(selected.provider());
    return models.postProductLlmModel(request).getSuccess() ? ResultTool.success()
        : ResultTool.fail(ResultCode.PARAM_NOT_VALID);
  }
}
