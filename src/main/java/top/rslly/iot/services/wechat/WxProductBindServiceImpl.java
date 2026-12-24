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
package top.rslly.iot.services.wechat;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import top.rslly.iot.dao.ProductRepository;
import top.rslly.iot.dao.WxProductActiveRepository;
import top.rslly.iot.dao.WxProductBindRepository;
import top.rslly.iot.dao.WxUserRepository;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.WxProductActiveEntity;
import top.rslly.iot.models.WxProductBindEntity;
import top.rslly.iot.models.WxUserEntity;
import top.rslly.iot.param.request.WxBindProduct;
import top.rslly.iot.param.response.WxBindProductResponse;
import top.rslly.iot.services.wechat.WxProductBindService;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import jakarta.annotation.Resource;
import java.util.Comparator;
import java.util.List;

@Service
public class WxProductBindServiceImpl implements WxProductBindService {
  @Resource
  private WxProductBindRepository wxProductBindRepository;
  @Resource
  private WxProductActiveRepository wxProductActiveRepository;
  @Resource
  private WxUserRepository wxUserRepository;
  @Resource
  private ProductRepository productRepository;

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> wxBindProduct(WxProductBindEntity binding) {
    if (wxUserRepository.findLockedByAppidAndOpenid(binding.getAppid(), binding.getOpenid())
        .isEmpty()
        || productRepository.findAllById(binding.getProductId()).isEmpty())
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    return ResultTool.success(saveBinding(binding));
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public void bindProductForUser(WxUserEntity user, int productId) {
    saveBinding(user, productId);
  }

  private void saveBinding(WxUserEntity user, int productId) {
    var binding = new WxProductBindEntity();
    binding.setAppid(user.getAppid());
    binding.setOpenid(user.getOpenid());
    binding.setProductId(productId);
    saveBinding(binding);
  }

  private WxProductBindEntity saveBinding(WxProductBindEntity binding) {
    String appid = binding.getAppid();
    String openid = binding.getOpenid();
    var bindings = wxProductBindRepository.findAllByAppidAndOpenid(appid, openid);
    var existing = bindings.stream().filter(row -> row.getProductId() == binding.getProductId())
        .findFirst();
    var result = existing.orElseGet(() -> wxProductBindRepository.save(binding));
    // 老用户可能只绑定了一个产品但没有激活记录，新增产品时保留原来的选择。
    if (bindings.isEmpty()) {
      setActiveProduct(appid, openid, binding.getProductId());
    } else {
      int first = bindings.getFirst().getProductId();
      if (bindings.stream().allMatch(row -> row.getProductId() == first)) {
        setActiveProduct(appid, openid, first);
      }
    }
    return result;
  }

  @Override
  public JsonResult<?> wxGetBindProduct(String token) {
    String token_deal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(token_deal);
    String wx_username = JwtTokenUtil.getUsername(token_deal);
    var wxUsers = wxUserRepository.findAllByName(wx_username);
    if (!role.equals("ROLE_" + "wx_user") || wxUsers.isEmpty())
      return ResultTool.fail(ResultCode.USER_ACCOUNT_NOT_EXIST);
    List<WxBindProductResponse> wxBindProductResponses =
        wxProductBindRepository.findProductIdByAppidAndOpenid(wxUsers.get(0).getAppid(),
            wxUsers.get(0).getOpenid());
    if (wxBindProductResponses.isEmpty())
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    else {
      return ResultTool.success(wxBindProductResponses);
    }
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> wxBindProduct(WxBindProduct wxBindProduct, String token) {
    String token_deal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(token_deal);
    String wx_username = JwtTokenUtil.getUsername(token_deal);
    if (!role.equals("ROLE_" + "wx_user"))
      return ResultTool.fail(ResultCode.USER_ACCOUNT_NOT_EXIST);
    var wxUsers = wxUserRepository.findLockedByName(wx_username);
    if (wxUsers.isEmpty())
      return ResultTool.fail(ResultCode.USER_ACCOUNT_NOT_EXIST);
    var res = bindProduct(wxUsers.getFirst(),
        wxBindProduct.getProductName(), wxBindProduct.getProductKey());
    if (res)
      return ResultTool.success();
    else
      return ResultTool.fail(ResultCode.USER_CREDENTIALS_ERROR);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> wxUnBindProduct(WxBindProduct wxBindProduct, String token) {
    String token_deal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(token_deal);
    String wx_username = JwtTokenUtil.getUsername(token_deal);
    if (!role.equals("ROLE_" + "wx_user"))
      return ResultTool.fail(ResultCode.USER_ACCOUNT_NOT_EXIST);
    var wxUsers = wxUserRepository.findLockedByName(wx_username);
    if (wxUsers.isEmpty())
      return ResultTool.fail(ResultCode.USER_ACCOUNT_NOT_EXIST);
    var res = unbindProduct(wxUsers.getFirst(),
        wxBindProduct.getProductName(), wxBindProduct.getProductKey());
    if (res)
      return ResultTool.success();
    else
      return ResultTool.fail(ResultCode.USER_CREDENTIALS_ERROR);
  }


  @Override
  @Transactional(rollbackFor = Exception.class)
  public boolean wxBindProduct(String appid, String openid, String productName, String productKey) {
    if (productName == null || productKey == null)
      return false;
    var users = wxUserRepository.findLockedByAppidAndOpenid(appid, openid);
    return !users.isEmpty() && bindProduct(users.getFirst(), productName, productKey);
  }

  private boolean bindProduct(WxUserEntity user, String productName, String productKey) {
    var productList = productRepository.findAllByProductNameAndKeyvalue(productName, productKey);
    if (productList.isEmpty())
      return false;
    saveBinding(user, productList.getFirst().getId());
    return true;
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public boolean wxUnBindProduct(String appid, String openid, String productName,
      String productKey) {
    if (productName == null || productKey == null)
      return false;
    var users = wxUserRepository.findLockedByAppidAndOpenid(appid, openid);
    return !users.isEmpty() && unbindProduct(users.getFirst(), productName, productKey);
  }

  private boolean unbindProduct(WxUserEntity user, String productName, String productKey) {
    var productList = productRepository.findAllByProductNameAndKeyvalue(productName, productKey);
    if (productList.isEmpty())
      return false;
    String appid = user.getAppid();
    String openid = user.getOpenid();
    int productId = productList.getFirst().getId();
    var removed =
        wxProductBindRepository.deleteByAppidAndOpenidAndProductId(appid, openid, productId);
    if (removed.isEmpty()) {
      return true;
    }
    var remaining = wxProductBindRepository.findAllByAppidAndOpenid(appid, openid).stream()
        .map(WxProductBindEntity::getProductId).distinct().toList();
    if (remaining.size() == 1) {
      setActiveProduct(appid, openid, remaining.getFirst());
    } else if (remaining.isEmpty()) {
      // 主动解绑后保留 0，避免微信对话回退到系统默认产品。
      setActiveProduct(appid, openid, 0);
    } else {
      wxProductActiveRepository.resetIfActive(appid, openid, productId);
    }
    return true;
  }

  private void setActiveProduct(String appid, String openid, int productId) {
    var active = wxProductActiveRepository.findAllByAppidAndOpenid(appid, openid);
    if (active.isEmpty()) {
      var row = new WxProductActiveEntity();
      row.setAppid(appid);
      row.setOpenid(openid);
      row.setProductId(productId);
      wxProductActiveRepository.save(row);
    } else {
      active.forEach(row -> row.setProductId(productId));
    }
  }

  @Override
  public List<WxProductBindEntity> findByAppidAndOpenidAndProductId(String appid, String openid,
      int productId) {
    return wxProductBindRepository.findByAppidAndOpenidAndProductId(appid, openid, productId);
  }

  @Override
  public List<WxProductBindEntity> findAllByAppidAndOpenid(String appid, String openid) {
    return wxProductBindRepository.findAllByAppidAndOpenid(appid, openid);
  }

  @Override
  @Transactional(readOnly = true)
  public List<ProductEntity> findBoundProducts(String appid, String openid) {
    var productIds = wxProductBindRepository.findProductIdByAppidAndOpenid(appid, openid).stream()
        .map(WxBindProductResponse::getProductId)
        .distinct()
        .toList();
    if (productIds.isEmpty()) {
      return List.of();
    }
    return productRepository.findAllByIdIn(productIds).stream()
        .sorted(Comparator.comparingInt(ProductEntity::getId))
        .toList();
  }

  @Override
  public JsonResult<?> getWxProductBind() {
    return ResultTool.success(wxProductBindRepository.findAll());
  }

}
