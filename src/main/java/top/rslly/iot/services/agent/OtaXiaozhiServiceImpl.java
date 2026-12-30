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

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.serializer.SerializerFeature;
import com.google.common.util.concurrent.Striped;
import lombok.extern.slf4j.Slf4j;
import top.rslly.iot.config.XiaoZhiEndpoints;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.OtaXiaozhiEntity;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.UserProductBindEntity;
import top.rslly.iot.models.WxProductBindEntity;
import top.rslly.iot.models.WxUserEntity;
import top.rslly.iot.param.request.OtaXiaozhi;
import top.rslly.iot.param.response.OtaXiaozhiDeviceResponse;
import top.rslly.iot.param.response.OtaXiaozhiStatsResponse;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.OpenCredentials;
import top.rslly.iot.utility.RedisUtil;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@Slf4j
public class OtaXiaozhiServiceImpl implements OtaXiaozhiService {
  private static final Pattern MAC_PATTERN = Pattern.compile("([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}");
  private static final Pattern BINDING_CODE_PATTERN = Pattern.compile("[0-9]{6}");

  private final Striped<Lock> bindingLocks = Striped.lock(64);

  @Resource
  private PlatformTransactionManager transactionManager;
  @Resource
  private OtaXiaozhiRepository otaXiaozhiRepository;
  @Resource
  private ProductRepository productRepository;
  @Resource
  private WxProductBindRepository wxProductBindRepository;
  @Resource
  private UserProductBindRepository userProductBindRepository;
  @Resource
  private WxUserRepository wxUserRepository;
  @Resource
  private UserRepository userRepository;
  @Autowired
  private RedisUtil redisUtil;
  @Resource
  private DeviceTokenService deviceTokens;
  @Autowired
  private org.springframework.context.ApplicationEventPublisher events;
  @Autowired
  private OtaXiaozhiPassiveRepository otaXiaozhiPassiveRepository;
  @Autowired
  private OtaXiaozhiPassiveServiceImpl otaXiaozhiPassiveService;
  @Autowired
  private XiaoZhiEndpoints endpoints;
  @Value("${ota.xiaozhi.version}")
  private String otaVersion;
  @Value("${ota.xiaozhi.control-url}")
  private String controlUrl;

  public record DeviceUnbound(int productId, String deviceId) {}

  public boolean authorizeDevice(String header, String deviceId, int productId) {
    return deviceTokens.matches(header, deviceId, productId);
  }

  @Override
  public List<OtaXiaozhiEntity> findAllById(int id) {
    return otaXiaozhiRepository.findAllById(id);
  }

  @Override
  public List<OtaXiaozhiEntity> findAllByDeviceId(String deviceId) {
    return otaXiaozhiRepository.findAllByDeviceId(deviceId);
  }

  @Override
  public void updateStatus(String deviceId, String setStatus) {
    otaXiaozhiRepository.updateStatus(deviceId, setStatus);
  }

  @Override
  public void cleanStatus() {
    otaXiaozhiRepository.cleanStatus();
  }

  @Override
  public JsonResult<?> otaList(String token) {
    String token_deal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(token_deal);
    String username = JwtTokenUtil.getUsername(token_deal);
    List<OtaXiaozhiEntity> result;
    if (role.equals("ROLE_" + "wx_user")) {
      if (wxUserRepository.findAllByName(username).isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      List<WxUserEntity> wxUserEntityList = wxUserRepository.findAllByName(username);
      String appid = wxUserEntityList.get(0).getAppid();
      String openid = wxUserEntityList.get(0).getOpenid();
      result = new ArrayList<>();
      var wxBindProductResponseList =
          wxProductBindRepository.findAllByAppidAndOpenid(appid, openid);
      if (wxBindProductResponseList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      for (var s : wxBindProductResponseList) {
        List<OtaXiaozhiEntity> otaXiaozhiEntityList =
            otaXiaozhiRepository.findAllByProductId(s.getProductId());
        result.addAll(otaXiaozhiEntityList);
      }
    } else if (!role.equals("[ROLE_admin]")) {
      var userList = userRepository.findAllByUsername(username);
      if (userList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      int userId = userList.get(0).getId();
      result = new ArrayList<>();
      var userProductBindEntityList = userProductBindRepository.findAllByUserId(userId);
      if (userProductBindEntityList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      for (var s : userProductBindEntityList) {
        List<OtaXiaozhiEntity> otaXiaozhiEntityList =
            otaXiaozhiRepository.findAllByProductId(s.getProductId());
        result.addAll(otaXiaozhiEntityList);
      }
    } else {
      result = otaXiaozhiRepository.findAll();
    }
    if (result.isEmpty()) {
      return ResultTool.fail(ResultCode.COMMON_FAIL);
    } else
      return ResultTool.success(result);
  }

  @Override
  @Transactional(readOnly = true)
  public JsonResult<?> otaPage(String token, int pageNum, int pageSize, Integer productId) {
    if (pageNum < 1 || pageSize < 1 || (productId != null && productId < 1)
        || (long) (pageNum - 1) * pageSize > Integer.MAX_VALUE) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    String tokenDeal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(tokenDeal);
    String username = JwtTokenUtil.getUsername(tokenDeal);
    Pageable pageable = PageRequest.of(pageNum - 1, pageSize, Sort.by("id"));
    Page<OtaXiaozhiEntity> devicePage;
    if (role.equals("ROLE_" + "wx_user")) {
      var users = wxUserRepository.findAllByName(username);
      if (users.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      var user = users.getFirst();
      List<Integer> productIds =
          wxProductBindRepository.findAllByAppidAndOpenid(user.getAppid(), user.getOpenid())
              .stream().map(WxProductBindEntity::getProductId).distinct().toList();
      if (productId != null) {
        productIds = productIds.contains(productId) ? List.of(productId) : List.of();
      }
      devicePage = productIds.isEmpty() ? Page.empty(pageable)
          : otaXiaozhiRepository.findAllByProductIdIn(productIds, pageable);
    } else if (!"[ROLE_admin]".equals(role)) {
      var users = userRepository.findAllByUsername(username);
      if (users.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      List<Integer> productIds = userProductBindRepository.findAllByUserId(users.getFirst().getId())
          .stream().map(UserProductBindEntity::getProductId).distinct().toList();
      if (productId != null) {
        productIds = productIds.contains(productId) ? List.of(productId) : List.of();
      }
      devicePage = productIds.isEmpty() ? Page.empty(pageable)
          : otaXiaozhiRepository.findAllByProductIdIn(productIds, pageable);
    } else if (productId == null) {
      devicePage = otaXiaozhiRepository.findAll(pageable);
    } else {
      devicePage = otaXiaozhiRepository.findAllByProductIdIn(List.of(productId), pageable);
    }
    return ResultTool.success(toDeviceResponsePage(devicePage));
  }

  private Page<OtaXiaozhiDeviceResponse> toDeviceResponsePage(Page<OtaXiaozhiEntity> devices) {
    List<Integer> pageProductIds =
        devices.stream().map(OtaXiaozhiEntity::getProductId).distinct().toList();
    Map<Integer, ProductEntity> products = pageProductIds.isEmpty() ? Map.of()
        : productRepository.findAllByIdIn(pageProductIds).stream()
            .collect(Collectors.toMap(ProductEntity::getId, Function.identity()));
    return devices.map(device -> {
      var product = products.get(device.getProductId());
      return new OtaXiaozhiDeviceResponse(device.getId(), device.getProductId(),
          product == null ? null : product.getProductName(), device.getDeviceId(),
          device.getNickName(), device.getBoardType(), device.getBoardName(), device.getUserName(),
          device.getStatus());
    });
  }

  @Override
  public JsonResult<?> otaConfig() {
    return ResultTool.success(Map.of("otaUrl", endpoints.otaUrl()));
  }

  @Override
  @Transactional(readOnly = true)
  public JsonResult<?> otaStats(String token) {
    String tokenDeal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(tokenDeal);
    String username = JwtTokenUtil.getUsername(tokenDeal);
    List<Integer> productIds = List.of();
    long total = 0;
    long connected = 0;
    if (role.equals("ROLE_" + "wx_user")) {
      var users = wxUserRepository.findAllByName(username);
      if (users.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      var user = users.getFirst();
      productIds =
          wxProductBindRepository.findAllByAppidAndOpenid(user.getAppid(), user.getOpenid())
              .stream().map(WxProductBindEntity::getProductId).distinct().toList();
    } else if (!role.equals("[ROLE_admin]")) {
      var users = userRepository.findAllByUsername(username);
      if (users.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      productIds = userProductBindRepository.findAllByUserId(users.getFirst().getId())
          .stream().map(UserProductBindEntity::getProductId).distinct().toList();
    } else {
      total = otaXiaozhiRepository.count();
      connected = otaXiaozhiRepository.countByStatus("connected");
    }
    if (!productIds.isEmpty()) {
      total = otaXiaozhiRepository.countByProductIdIn(productIds);
      connected = otaXiaozhiRepository.countByProductIdInAndStatus(productIds, "connected");
    }
    OtaXiaozhiStatsResponse result =
        new OtaXiaozhiStatsResponse(total, connected, total - connected);
    return ResultTool.success(result);
  }

  @Override
  public JsonResult<?> bindDevice(OtaXiaozhi otaXiaozhi, String token) {
    int productId = otaXiaozhi.getProductId();
    if (productRepository.findAllById(productId).isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    String mac = otaXiaozhi.getMac() == null ? "" : otaXiaozhi.getMac().strip();
    if (!mac.isEmpty()) {
      if (!isValidMac(mac)) {
        return ResultTool.fail(ResultCode.MAC_FORMAT_ERROR);
      }
    } else {
      String code = otaXiaozhi.getCode() == null ? "" : otaXiaozhi.getCode().strip();
      if (!BINDING_CODE_PATTERN.matcher(code).matches()) {
        return ResultTool.fail(ResultCode.USER_CODE_ERROR);
      }
      var pairing = deviceTokens.consume(code);
      if (pairing.isPresent()) {
        mac = pairing.get().getDeviceId();
      } else if (redisUtil.get(code)instanceof String registeredDeviceId
          && !registeredDeviceId.isBlank()) {
        // Codes issued by pre-upgrade servers remain usable for their original five minute TTL.
        mac = registeredDeviceId;
      } else {
        return ResultTool.fail(ResultCode.USER_CODE_ERROR);
      }
    }

    String deviceId = mac;
    var lock = bindingLocks.get(deviceId.toLowerCase(Locale.ROOT));
    var transaction = new TransactionTemplate(transactionManager);
    transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    lock.lock();
    try {
      // Keep concurrent bindings for this device serialized through transaction commit.
      return transaction.execute(status -> saveBinding(otaXiaozhi, deviceId, token));
    } finally {
      lock.unlock();
    }
  }

  private JsonResult<?> saveBinding(OtaXiaozhi otaXiaozhi, String deviceId, String token) {
    String raw = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    return saveBinding(otaXiaozhi, deviceId, entity -> {
      entity.setUserName(JwtTokenUtil.getUsername(raw));
      entity.setRole(JwtTokenUtil.getUserRole(raw));
    });
  }

  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> bindApplication(int appId, int productId, String nickName,
      DeviceTokenService.Pairing device) {
    OtaXiaozhi request = new OtaXiaozhi();
    request.setNickName(nickName);
    request.setProductId(productId);
    return saveBinding(request, device.getDeviceId(), entity -> {
      entity.setUserName("app_" + appId);
      entity.setRole("APPLICATION");
      entity.setClientDigest(device.getClientDigest());
    });
  }

  private JsonResult<?> saveBinding(OtaXiaozhi otaXiaozhi, String deviceId,
      java.util.function.Consumer<OtaXiaozhiEntity> identity) {
    if (!otaXiaozhiRepository.findAllByDeviceId(deviceId).isEmpty()) {
      return ResultTool.fail(ResultCode.ENTITY_EXIST);
    }

    OtaXiaozhiEntity otaXiaozhiEntity = new OtaXiaozhiEntity();
    otaXiaozhiEntity.setDeviceId(deviceId);
    otaXiaozhiEntity.setNickName(otaXiaozhi.getNickName());
    otaXiaozhiEntity.setProductId(otaXiaozhi.getProductId());
    identity.accept(otaXiaozhiEntity);
    otaXiaozhiEntity.setBoardType("未知");
    otaXiaozhiEntity.setBoardName("未知");
    otaXiaozhiEntity.setStatus("disconnected");
    var result = otaXiaozhiRepository.save(otaXiaozhiEntity);
    return ResultTool.success(result);
  }

  static boolean isValidMac(String mac) {
    return MAC_PATTERN.matcher(mac).matches();
  }

  @Override
  public JsonResult<?> otaUpdate(int id, String nickName) {
    List<OtaXiaozhiEntity> otaXiaozhiEntityList = otaXiaozhiRepository.findAllById(id);
    if (!otaXiaozhiEntityList.isEmpty()) {
      otaXiaozhiEntityList.get(0).setNickName(nickName);
    }
    var result = otaXiaozhiRepository.save(otaXiaozhiEntityList.get(0));
    return ResultTool.success(result);
  }

  @Override
  public String otaEnable(HttpServletRequest request) {
    Map<String, Object> response = new HashMap<>();
    try {
      // Retrieve and validate headers
      String activationVersion = request.getHeader("Activation-Version");
      String deviceId = request.getHeader("Device-Id");
      String clientId = request.getHeader("Client-Id");
      if (activationVersion == null || deviceId == null || deviceId.isBlank() || clientId == null) {
        throw new IllegalArgumentException(
            "Required headers missing: Activation-Version, Device-Id or Client-Id");
      }
      var otaXiaozhiEntityList = otaXiaozhiRepository.findAllByDeviceId(deviceId);
      if (!otaXiaozhiEntityList.isEmpty()) {
        var binding = otaXiaozhiEntityList.getFirst();
        if (binding.getClientDigest() != null
            && !binding.getClientDigest().equals(OpenCredentials.digest(clientId))) {
          throw new IllegalArgumentException("Invalid device identity");
        }
      }
      String version = activationVersion;
      log.info("activationVersion: " + activationVersion);
      // Parse JSON body safely
      // {
      // "application": {
      // "version": "1.0.1",
      // "elf_sha256": "c8a8ecb6d6fbcda682494d9675cd1ead240ecf38bdde75282a42365a0e396033"
      // },
      // "board": {
      // "type": "kevin-box",
      // "name": "kevin-box-2",
      // "revision": "ML307R-DL-MBRH0S00",
      // "carrier": "CHINA MOBILE",
      // "csq": "22",
      // "imei": "****",
      // "iccid": "****"
      // }
      // }
      JSONObject body = JSON.parseObject(request.getInputStream(), JSONObject.class);
      if (body == null || !body.containsKey("application")) {
        throw new IllegalArgumentException("Missing 'application' object in request body");
      }
      if (!body.containsKey("board")) {
        throw new IllegalArgumentException("Missing 'board' object in request body");
      }
      JSONObject app = body.getJSONObject("application");
      JSONObject board = body.getJSONObject("board");
      if (board == null) {
        throw new IllegalArgumentException("Missing 'board' object in request body");
      } else {
        String boardType = board.getString("type");
        String boardName = board.getString("name");
        if (boardType != null) {
          otaXiaozhiRepository.updateBoardType(deviceId, boardType);
        }
        if (boardName != null) {
          otaXiaozhiRepository.updateBoardName(deviceId, boardName);
        }
      }
      String appVersion = app.getString("version");
      if (appVersion == null) {
        throw new IllegalArgumentException("Missing 'version' in application object");
      }
      if (body.containsKey("version")) {
        version = body.getString("version");
      }

      // server_time
      Map<String, Object> serverTime = new HashMap<>();
      long timestamp = Instant.now().toEpochMilli();
      ZoneId zone = ZoneId.systemDefault();
      ZoneOffset offset = ZonedDateTime.now(zone).getOffset();
      serverTime.put("timestamp", timestamp);
      serverTime.put("timeZone", zone.toString());
      serverTime.put("timezone_offset", offset.getTotalSeconds() / 60);
      response.put("server_time", serverTime);

      // firmware based on activation status
      Map<String, Object> firmware = new HashMap<>();
      firmware.put("version", otaVersion);
      firmware.put("url", "");
      // websocket
      Map<String, String> websocket = new HashMap<>();
      // nickname
      String nickname = "";
      if (otaXiaozhiEntityList.isEmpty()) {
        websocket.put("url", endpoints.registerUrl());
        String token = JwtTokenUtil.createToken(deviceId, "xiaozhi_ota");
        websocket.put("token", token);
      } else {
        var res = otaXiaozhiEntityList;
        try {
          var otaXiaozhiPassiveEntityList =
              otaXiaozhiPassiveRepository.findAllByProductId(res.get(0).getProductId());
          if (!otaXiaozhiPassiveEntityList.isEmpty()) {
            firmware.put("version", otaXiaozhiPassiveEntityList.get(0).getVersionName());
            firmware.put("url",
                otaXiaozhiPassiveService.otaXiaozhiPassiveEnable(res.get(0).getProductId()));
          }
        } catch (Exception e) {
          log.error(e.getMessage());
        }
        response.put("firmware", firmware);
        nickname = res.getFirst().getNickName();
        websocket.put("url", endpoints.deviceUrl(res.get(0).getProductId()));
        String token = deviceTokens.issue(res.getFirst());
        websocket.put("token", token);
      }
      response.put("nickname", nickname);
      response.put("websocket", websocket);

      // activation info if not yet activated
      if (otaXiaozhiEntityList.isEmpty() && (version.equals("2") || version.equals("2.0.0"))) {
        String code = deviceTokens.pair(deviceId, clientId);
        Map<String, Object> activation = new HashMap<>();
        activation.put("message", controlUrl + "\n" + code);
        activation.put("code", code);
        activation.put("challenge", deviceId);
        activation.put("timeout_ms", 30000);
        response.put("activation", activation);
      }

    } catch (IOException e) {
      response.put("status", "error");
      response.put("message", "Failed to read request: " + e.getMessage());
    } catch (IllegalArgumentException e) {
      response.clear();
      response.put("status", "error");
      response.put("message", e.getMessage());
    } catch (Exception e) {
      response.clear();
      response.put("status", "error");
      response.put("message", "Device configuration unavailable");
    }
    return JSON.toJSONString(response, SerializerFeature.PrettyFormat);
  }

  @Override
  public void otaActivate(HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    JSONObject result = new JSONObject();
    try {
      JSONObject body = JSON.parseObject(request.getInputStream(), JSONObject.class);
      if (body == null) {
        response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        result.put("error", "Request body is missing or malformed JSON");
      } else if (!body.containsKey("Payload")) {
        response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        result.put("error", "Missing Payload in request body");
      } else {
        if (!otaXiaozhiRepository
            .findAllByDeviceId(body.getJSONObject("Payload").getString("challenge")).isEmpty()) {
          response.setStatus(HttpServletResponse.SC_OK);
        } else {
          response.setStatus(HttpServletResponse.SC_ACCEPTED);
        }
      }
    } catch (IOException e) {
      response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
      result.put("error", "Failed to read request: " + e.getMessage());
    } catch (Exception e) {
      response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
      result.put("error", "Unexpected error: " + e.getMessage());
    }
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.getWriter().write(JSON.toJSONString(result, SerializerFeature.PrettyFormat));
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> unbound(int id) {
    var otaXiaozhiEntityList = otaXiaozhiRepository.findAllById(id);
    if (otaXiaozhiEntityList.isEmpty()) {
      return ResultTool.fail(ResultCode.COMMON_FAIL);
    } else {
      var result = otaXiaozhiRepository.deleteAllById(id);
      for (var device : result) {
        events.publishEvent(new DeviceUnbound(device.getProductId(), device.getDeviceId()));
      }
      return ResultTool.success(result);
    }
  }
}
