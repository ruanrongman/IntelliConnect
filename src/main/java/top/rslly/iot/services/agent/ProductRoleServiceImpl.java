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

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.ProductRoleEntity;
import top.rslly.iot.models.WxUserEntity;
import top.rslly.iot.models.WxProductBindEntity;
import top.rslly.iot.models.UserProductBindEntity;
import top.rslly.iot.param.prompt.ProductRoleDescription;
import top.rslly.iot.param.request.ProductRole;
import top.rslly.iot.param.response.ProductRoleResponse;
import top.rslly.iot.services.agent.ProductRoleService;
import top.rslly.iot.services.UserConfigServiceImpl;
import top.rslly.iot.services.AdminConfigServiceImpl;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.ShortTtlCache;
import top.rslly.iot.utility.ai.tools.YouthProtectionTool;
import top.rslly.iot.utility.ai.tools.GlobalRoleReviewTool;
import top.rslly.iot.utility.ai.voice.VoiceTimbre;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import jakarta.annotation.Resource;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@Slf4j
public class ProductRoleServiceImpl implements ProductRoleService {
  private static final String YOUTH_PROTECTION_CONFIG_KEY = "youth-protection.enabled";

  @Value("${ai.minimax.tts.enabled:false}")
  private boolean minimaxTtsEnabled;
  @Value("${ai.metadata-cache.ttl-ms:30000}")
  private long metadataCacheTtlMs;
  private final ShortTtlCache<Integer, List<ProductRoleEntity>> productRoleCache =
      new ShortTtlCache<>(1024);

  @Resource
  private ProductRepository productRepository;
  @Resource
  private ProductRoleRepository productRoleRepository;
  @Resource
  private WxProductBindRepository wxProductBindRepository;
  @Resource
  private UserProductBindRepository userProductBindRepository;
  @Resource
  private WxUserRepository wxUserRepository;
  @Resource
  private UserRepository userRepository;
  @Autowired
  private YouthProtectionTool youthProtectionTool;
  @Autowired
  private GlobalRoleReviewTool globalRoleReviewTool;
  @Autowired
  private AdminConfigServiceImpl adminConfigService;
  @Autowired
  private UserConfigServiceImpl userConfigService;

  @Override
  public List<ProductRoleEntity> findAllById(int id) {
    return productRoleRepository.findAllById(id);
  }

  @Override
  public List<ProductRoleEntity> findAllByProductId(int productId) {
    List<ProductRoleEntity> cached = productRoleCache.getOrLoad(productId, metadataCacheTtlMs,
        () -> List.copyOf(productRoleRepository.findAllByProductId(productId)));
    return new ArrayList<>(cached);
  }

  @Override
  public List<ProductRoleEntity> deleteAllByProductId(int productId) {
    List<ProductRoleEntity> deleted = productRoleRepository.deleteAllByProductId(productId);
    productRoleCache.invalidate(productId);
    return deleted;
  }

  @Override
  public List<ProductRoleDescription> getDescription(int productId) {
    var result = findAllByProductId(productId);
    List<ProductRoleDescription> productRoleDescriptionList = new LinkedList<>();
    if (!result.isEmpty()) {
      for (var s : result) {
        ProductRoleDescription productRoleDescription = new ProductRoleDescription();
        productRoleDescription.setRole(s.getRole());
        productRoleDescription.setRoleIntroduction(s.getRoleIntroduction());
        productRoleDescription.setAssistantName(s.getAssistantName());
        productRoleDescription.setUserName(s.getUserName());
        productRoleDescription.setVoice(s.getVoice());
        productRoleDescriptionList.add(productRoleDescription);
      }
    }
    return productRoleDescriptionList;
  }

  @Override
  @Transactional(readOnly = true)
  public JsonResult<?> getProductRole(String token) {
    String tokenDeal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(tokenDeal);
    String username = JwtTokenUtil.getUsername(tokenDeal);
    Pageable pageable = Pageable.unpaged();
    Page<ProductRoleEntity> result;
    if (role.equals("ROLE_" + "wx_user")) {
      List<WxUserEntity> wxUserEntityList = wxUserRepository.findAllByName(username);
      if (wxUserEntityList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      String appid = wxUserEntityList.getFirst().getAppid();
      String openid = wxUserEntityList.getFirst().getOpenid();
      List<Integer> productIdList = wxProductBindRepository.findAllByAppidAndOpenid(appid, openid)
          .stream()
          .map(WxProductBindEntity::getProductId)
          .distinct()
          .toList();
      result = productIdList.isEmpty() ? Page.empty(pageable)
          : productRoleRepository.findAllByProductIdIn(productIdList, pageable);
    } else if (!role.equals("[ROLE_admin]")) {
      var userList = userRepository.findAllByUsername(username);
      if (userList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      int userId = userList.getFirst().getId();
      List<Integer> productIdList = userProductBindRepository.findAllByUserId(userId)
          .stream()
          .map(UserProductBindEntity::getProductId)
          .distinct()
          .toList();
      result = productIdList.isEmpty() ? Page.empty(pageable)
          : productRoleRepository.findAllByProductIdIn(productIdList, pageable);
    } else {
      result = productRoleRepository.findAll(pageable);
    }
    if (result.isEmpty()) {
      return ResultTool.success(List.of());
    }
    return ResultTool.success(productRoleResponsePage(result).getContent());
  }

  @Override
  public JsonResult<?> getProductRolePage(String token, int pageNum, int pageSize,
      Integer productId) {
    if (pageNum < 1 || pageSize < 1 || productId != null && productId < 1
        || (long) (pageNum - 1) * pageSize > Integer.MAX_VALUE) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    String tokenDeal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(tokenDeal);
    String username = JwtTokenUtil.getUsername(tokenDeal);
    Pageable pageable = PageRequest.of(pageNum - 1, pageSize, Sort.by(Sort.Direction.ASC, "id"));
    Page<ProductRoleResponse> result;
    if (role.equals("ROLE_" + "wx_user")) {
      List<WxUserEntity> wxUserEntityList = wxUserRepository.findAllByName(username);
      if (wxUserEntityList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      String appid = wxUserEntityList.getFirst().getAppid();
      String openid = wxUserEntityList.getFirst().getOpenid();
      List<Integer> productIdList = wxProductBindRepository.findAllByAppidAndOpenid(appid, openid)
          .stream()
          .map(WxProductBindEntity::getProductId)
          .distinct()
          .toList();
      if (productId != null) {
        productIdList = productIdList.contains(productId) ? List.of(productId) : List.of();
      }
      if (productIdList.isEmpty()) {
        result = emptyProductRolePage(pageable);
      } else {
        Page<ProductRoleEntity> productRoleEntityList =
            productRoleRepository.findAllByProductIdIn(productIdList, pageable);
        result = productRoleResponsePage(productRoleEntityList);
      }
    } else if (!role.equals("[ROLE_admin]")) {
      var userList = userRepository.findAllByUsername(username);
      if (userList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      int userId = userList.getFirst().getId();
      List<Integer> productIdList = userProductBindRepository.findAllByUserId(userId)
          .stream()
          .map(UserProductBindEntity::getProductId)
          .distinct()
          .toList();
      if (productId != null) {
        productIdList = productIdList.contains(productId) ? List.of(productId) : List.of();
      }
      if (productIdList.isEmpty()) {
        result = emptyProductRolePage(pageable);
      } else {
        Page<ProductRoleEntity> productRoleEntityList =
            productRoleRepository.findAllByProductIdIn(productIdList, pageable);
        result = productRoleResponsePage(productRoleEntityList);
      }
    } else {
      Page<ProductRoleEntity> productRoleEntityList;
      if (productId == null) {
        productRoleEntityList = productRoleRepository.findAll(pageable);
      } else {
        productRoleEntityList =
            productRoleRepository.findAllByProductId(productId, pageable);
      }
      result = productRoleResponsePage(productRoleEntityList);
    }
    return ResultTool.success(result);
  }

  private Page<ProductRoleResponse> productRoleResponsePage(
      Page<ProductRoleEntity> productRoleEntityList) {
    List<Integer> productIdList = productRoleEntityList.stream()
        .map(ProductRoleEntity::getProductId)
        .distinct()
        .toList();
    Map<Integer, String> productIdMap = productIdList.isEmpty() ? Map.of()
        : productRepository.findAllByIdIn(productIdList).stream()
            .filter(product -> product.getProductName() != null)
            .collect(Collectors.toMap(ProductEntity::getId, ProductEntity::getProductName));
    return productRoleEntityList.map(productRoleEntity -> new ProductRoleResponse(
        productRoleEntity.getId(),
        productRoleEntity.getProductId(),
        productIdMap.get(productRoleEntity.getProductId()),
        productRoleEntity.getAssistantName(),
        productRoleEntity.getUserName(),
        productRoleEntity.getRole(),
        productRoleEntity.getRoleIntroduction(),
        productRoleEntity.getVoice()));
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> postProductRole(ProductRole productRole) {
    ProductRoleEntity productRoleEntity = new ProductRoleEntity();
    BeanUtils.copyProperties(productRole, productRoleEntity);
    List<ProductEntity> result = productRepository.findAllById(productRole.getProductId());
    List<ProductRoleEntity> p1 = productRoleRepository
        .findAllByProductId(productRole.getProductId());
    // 校验声音voice是否在VoiceTimbre enum中
    if (!VoiceTimbre.isValidVoice(productRole.getVoice())) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    // 校验 MiniMax 音色是否启用
    if (!minimaxTtsEnabled && productRole.getVoice().startsWith("minimax-")) {
      log.warn("MiniMax TTS is not enabled, cannot set minimax voice: {}", productRole.getVoice());
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    if (result.isEmpty() || !p1.isEmpty())
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    if (isGlobalRoleReviewEnabled()
        && !globalRoleReviewTool.run(buildRoleSafetyContent(productRole))) {
      return ResultTool.fail(ResultCode.ROLE_REVIEW_REJECTED);
    }
    if (isYouthProtectionEnabled(productRole.getProductId())
        && !youthProtectionTool.run(buildRoleSafetyContent(productRole))) {
      return ResultTool.fail(ResultCode.YOUTH_HARMFUL);
    }
    ProductRoleEntity productRoleEntity1 = productRoleRepository.save(productRoleEntity);
    productRoleCache.invalidate(productRole.getProductId());
    return ResultTool.success(productRoleEntity1);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> putProductRole(ProductRole productRole) {
    List<ProductRoleEntity> productRoleEntityList =
        productRoleRepository.findAllByProductId(productRole.getProductId());
    // 校验声音voice是否在VoiceTimbre enum中
    if (!VoiceTimbre.isValidVoice(productRole.getVoice())) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    // 校验 MiniMax 音色是否启用
    if (!minimaxTtsEnabled && productRole.getVoice().startsWith("minimax-")) {
      log.warn("MiniMax TTS is not enabled, cannot set minimax voice: {}", productRole.getVoice());
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    if (productRoleEntityList.isEmpty())
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    if (isGlobalRoleReviewEnabled()
        && !globalRoleReviewTool.run(buildRoleSafetyContent(productRole))) {
      return ResultTool.fail(ResultCode.ROLE_REVIEW_REJECTED);
    }
    if (isYouthProtectionEnabled(productRole.getProductId())
        && !youthProtectionTool.run(buildRoleSafetyContent(productRole))) {
      return ResultTool.fail(ResultCode.YOUTH_HARMFUL);
    }
    ProductRoleEntity productRoleEntity = new ProductRoleEntity();
    BeanUtils.copyProperties(productRole, productRoleEntity);
    productRoleEntity.setId(productRoleEntityList.get(0).getId());
    ProductRoleEntity result = productRoleRepository.save(productRoleEntity);
    productRoleCache.invalidate(productRole.getProductId());
    return ResultTool.success(result);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteProductRole(int id) {
    List<ProductRoleEntity> productRoleEntityList = productRoleRepository.findAllById(id);
    if (productRoleEntityList.isEmpty())
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    else {
      List<ProductRoleEntity> result = productRoleRepository.deleteById(id);
      productRoleCache.invalidate(productRoleEntityList.get(0).getProductId());
      return ResultTool.success(result);
    }
  }

  private boolean isYouthProtectionEnabled(int productId) {
    try {
      String value = userConfigService.getConfigValue(productId, YOUTH_PROTECTION_CONFIG_KEY);
      return value != null && "true".equals(value.trim());
    } catch (RuntimeException e) {
      log.warn("读取青少年模式配置失败，按关闭处理，productId={}", productId, e);
      return false;
    }
  }

  private boolean isGlobalRoleReviewEnabled() {
    try {
      var configs = adminConfigService.findAllBySetKey(
          AdminConfigServiceImpl.GLOBAL_ROLE_REVIEW_ENABLED);
      return !configs.isEmpty() && "true".equalsIgnoreCase(configs.get(0).getSetValue().trim());
    } catch (RuntimeException e) {
      log.warn("读取全局角色审核开关失败，按关闭处理", e);
      return false;
    }
  }

  private String buildRoleSafetyContent(ProductRole productRole) {
    return "Role: " + productRole.getRole()
        + "\nRole introduction: " + productRole.getRoleIntroduction();
  }

  private Page<ProductRoleResponse> emptyProductRolePage(Pageable pageable) {
    return new PageImpl<>(List.of(), pageable, 0);
  }
}
