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
package top.rslly.iot.services;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import top.rslly.iot.dao.ProductKnowledgeGraphicPromptRepository;
import top.rslly.iot.models.*;
import top.rslly.iot.services.agent.*;
import top.rslly.iot.services.iot.AlarmEventServiceImpl;
import top.rslly.iot.services.iot.OtaPassiveServiceImpl;
import top.rslly.iot.services.iot.OtaServiceImpl;
import top.rslly.iot.services.knowledgeGraphic.KnowledgeGraphicService;
import top.rslly.iot.services.rodak.RodakConversation;
import top.rslly.iot.services.thingsModel.*;
import top.rslly.iot.services.wechat.WxProductBindServiceImpl;
import top.rslly.iot.services.wechat.WxUserServiceImpl;
import top.rslly.iot.utility.JwtTokenUtil;

import java.util.List;

@Service
@Slf4j
public class SafetyServiceImpl implements SafetyService {
  @Autowired
  private WxProductBindServiceImpl wxProductBindService;
  @Autowired
  private ProductModelServiceImpl productModelService;
  @Autowired
  private ProductDeviceServiceImpl productDeviceService;
  @Autowired
  private ProductEventServiceImpl productEventService;
  @Autowired
  private UserProductBindServiceImpl userProductBindService;
  @Autowired
  private ProductFunctionServiceImpl productFunctionService;
  @Autowired
  private EventDataServiceImpl eventDataService;
  @Autowired
  private ProductDataServiceImpl productDataService;
  @Autowired
  private ProductRoleServiceImpl productRoleService;
  @Autowired
  private AlarmEventServiceImpl alarmEventService;
  @Autowired
  private UserServiceImpl userService;
  @Autowired
  private WxUserServiceImpl wxUserService;
  @Autowired
  private McpServerServiceImpl mcpServerService;
  @Autowired
  private OtaServiceImpl otaService;
  @Autowired
  private OtaXiaozhiServiceImpl otaXiaozhiService;
  @Autowired
  private OtaPassiveServiceImpl otaPassiveService;
  @Autowired
  private KnowledgeChatServiceImpl knowledgeChatService;
  @Autowired
  private ProductRouterSetServiceImpl productRouterSetService;
  @Autowired
  private OtaXiaozhiPassiveServiceImpl otaXiaozhiPassiveService;
  @Autowired
  private AgentLongMemoryServiceImpl agentLongMemoryService;
  @Autowired
  private ProductVoiceDiyServiceImpl productVoiceDiyService;
  @Autowired
  private ProductKnowledgeGraphicPromptRepository productKnowledgeGraphicPromptRepository;
  @Autowired
  private AgentMemoryServiceImpl agentMemoryService;
  @Autowired
  private CodingAgentDeviceServiceImpl codingAgentDeviceService;
  @Autowired
  private CodingAgentSessionServiceImpl codingAgentSessionService;
  @Autowired
  private KnowledgeGraphicService knowledgeGraphicService;
  @Autowired
  private LlmProviderInformationServiceImpl llmProviderInformationService;
  @Autowired
  private ProductLlmModelServiceImpl productLlmModelService;
  @Autowired
  private ProductSkillsServiceImpl productSkillsService;
  @Autowired
  private TimeScheduleServiceImpl timeScheduleService;
  @Autowired
  private ProductAsrServiceImpl productAsrService;
  @Autowired
  private HistoryMessageEntityServiceImpl historyMessageService;

  @Override
  public boolean controlAuthorizeModel(String token, int modelId) {
    List<ProductModelEntity> productModelEntityList = productModelService.findAllById(modelId);
    if (productModelEntityList.isEmpty())
      throw new NullPointerException("modelId not found!");
    return this.controlAuthorizeProduct(token,
        productModelEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeDevice(String token, int deviceId) {
    List<ProductDeviceEntity> productDeviceEntityList = productDeviceService.findAllById(deviceId);
    if (productDeviceEntityList.isEmpty())
      throw new NullPointerException("deviceId not found!");
    return this.controlAuthorizeModel(token,
        productDeviceEntityList.get(0).getModelId());
  }

  @Override
  public boolean controlAuthorizeDevice(String token, String deviceName) {
    List<ProductDeviceEntity> productDeviceEntityList =
        productDeviceService.findAllByName(deviceName);
    if (productDeviceEntityList.isEmpty())
      throw new NullPointerException("deviceName not found!");
    return this.controlAuthorizeModel(token,
        productDeviceEntityList.get(0).getModelId());
  }

  @Override
  public boolean controlAuthorizeFunction(String token, int functionId) {
    List<ProductFunctionEntity> productFunctionEntityList =
        productFunctionService.findAllById(functionId);
    if (productFunctionEntityList.isEmpty())
      throw new NullPointerException("functionId not found!");
    return this.controlAuthorizeModel(token,
        productFunctionEntityList.get(0).getModelId());
  }

  @Override
  public boolean controlAuthorizeEvent(String token, int eventId) {
    List<ProductEventEntity> productEventEntityList = productEventService.findAllById(eventId);
    if (productEventEntityList.isEmpty())
      throw new NullPointerException("eventId not found!");
    return this.controlAuthorizeModel(token,
        productEventEntityList.get(0).getModelId());
  }

  @Override
  public boolean controlAuthorizeAlarmEvent(String token, int alarmEventId) {
    List<AlarmEventEntity> alarmEventEntityList = alarmEventService.findAllById(alarmEventId);
    if (alarmEventEntityList.isEmpty())
      throw new NullPointerException("alarmEventId not found!");
    return this.controlAuthorizeEvent(token,
        alarmEventEntityList.get(0).getEventId());
  }

  @Override
  public boolean controlAuthorizeEventData(String token, int eventDataId) {
    List<EventDataEntity> eventDataEntityList = eventDataService.findAllById(eventDataId);
    if (eventDataEntityList.isEmpty())
      throw new NullPointerException("eventDataId not found!");
    return this.controlAuthorizeModel(token,
        eventDataEntityList.get(0).getModelId());
  }

  @Override
  public boolean controlAuthorizeProductData(String token, int productDataId) {
    List<ProductDataEntity> productDataEntityList = productDataService.findAllById(productDataId);
    if (productDataEntityList.isEmpty())
      throw new NullPointerException("productDataId not found!");
    return this.controlAuthorizeModel(token,
        productDataEntityList.get(0).getModelId());
  }

  @Override
  public boolean controlAuthorizeProductRole(String token, int productRoleId) {
    List<ProductRoleEntity> productRoleEntityList = productRoleService.findAllById(productRoleId);
    if (productRoleEntityList.isEmpty())
      throw new NullPointerException("productRoleId not found!");
    return this.controlAuthorizeProduct(token,
        productRoleEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeMcpServer(String token, int mcpServerId) {
    List<McpServerEntity> mcpServerEntityList = mcpServerService.findALLById(mcpServerId);
    if (mcpServerEntityList.isEmpty())
      throw new NullPointerException("mcpServerId not found!");
    return this.controlAuthorizeProduct(token,
        mcpServerEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeOta(String token, int id) {
    List<OtaEntity> otaEntityList = otaService.findAllById(id);
    if (otaEntityList.isEmpty())
      throw new NullPointerException("otaId not found!");
    return this.controlAuthorizeProduct(token,
        otaEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeOtaXiaoZhi(String token, int id) {
    List<OtaXiaozhiEntity> otaXiaozhiEntityList = otaXiaozhiService.findAllById(id);
    if (otaXiaozhiEntityList.isEmpty())
      throw new NullPointerException("otaXiaozhiId not found!");
    return this.controlAuthorizeProduct(token,
        otaXiaozhiEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeOta(String token, String name, String deviceName) {
    var productDeviceEntityList = productDeviceService.findAllByName(deviceName);
    if (productDeviceEntityList.isEmpty())
      throw new NullPointerException("deviceName not found!");
    int modelId = productDeviceEntityList.get(0).getModelId();
    int productId = productModelService.findAllById(modelId).get(0).getProductId();
    List<OtaEntity> otaEntityList = otaService.findAllByProductIdAndName(productId, name);
    if (otaEntityList.isEmpty())
      throw new NullPointerException("otaName not found!");
    return this.controlAuthorizeProduct(token, productId);
  }

  @Override
  public boolean controlAuthorizeXiaoZhiOtaPassive(String token, int id) {
    List<OtaXiaozhiPassiveEntity> otaXiaozhiPassiveEntityList =
        otaXiaozhiPassiveService.findAllById(id);
    if (otaXiaozhiPassiveEntityList.isEmpty())
      throw new NullPointerException("otaXiaozhiPassiveId not found!");
    return this.controlAuthorizeProduct(token,
        otaXiaozhiPassiveEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeOtaPassive(String token, int id) {
    List<OtaPassiveEntity> otaPassiveEntityList = otaPassiveService.findAllById(id);
    if (otaPassiveEntityList.isEmpty())
      throw new NullPointerException("otaPassiveId not found!");
    return this.controlAuthorizeDevice(token,
        otaPassiveEntityList.get(0).getDeviceId());
  }

  @Override
  public boolean controlAuthorizeKnowledgeChat(String token, int id) {
    List<KnowledgeChatEntity> knowledgeChatEntityList = knowledgeChatService.findAllById(id);
    if (knowledgeChatEntityList.isEmpty())
      throw new NullPointerException("knowledgeChatId not found!");
    return this.controlAuthorizeProduct(token,
        knowledgeChatEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeKnowledgeGraphicNode(String token, int id) {
    List<KnowledgeGraphicNodeEntity> knowledgeGraphicNodeEntities =
        knowledgeGraphicService.getNodesById(id);
    if (knowledgeGraphicNodeEntities.isEmpty())
      throw new NullPointerException("knowledgeGraphicNodeId not found!");
    return this.controlAuthorizeProduct(token,
        knowledgeGraphicNodeEntities.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeProductRouterSet(String token, int id) {
    List<ProductRouterSetEntity> productRouterSetEntityList =
        productRouterSetService.findAllById(id);
    if (productRouterSetEntityList.isEmpty())
      throw new NullPointerException("productRouterSetId not found!");
    return this.controlAuthorizeProduct(token,
        productRouterSetEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeAgentLongMemory(String token, int id) {
    List<AgentLongMemoryEntity> agentLongMemoryEntityList =
        agentLongMemoryService.findAllById(id);
    if (agentLongMemoryEntityList.isEmpty())
      throw new NullPointerException("agentLongMemoryId not found!");
    return this.controlAuthorizeProduct(token,
        agentLongMemoryEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeProductVoiceDiy(String token, int id) {
    List<ProductVoiceDiyEntity> productVoiceDiyEntityList =
        productVoiceDiyService.findAllById(id);
    if (productVoiceDiyEntityList.isEmpty())
      throw new NullPointerException("productVoiceDiyId not found!");
    return this.controlAuthorizeProduct(token,
        productVoiceDiyEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeProductKnowledgeGraphicPrompt(String token, int id) {
    List<ProductKnowledgeGraphicPromptEntity> productKnowledgeGraphicPromptEntityList =
        productKnowledgeGraphicPromptRepository.findAllById(id);
    if (productKnowledgeGraphicPromptEntityList.isEmpty())
      throw new NullPointerException("productKnowledgeGraphicPromptId not found!");
    return this.controlAuthorizeProduct(token,
        productKnowledgeGraphicPromptEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeAgentMemory(String token, int id) {
    String token_deal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(token_deal);
    String username = JwtTokenUtil.getUsername(token_deal);
    List<AgentMemoryEntity> agentMemoryEntityList = agentMemoryService.findAllById(id);
    if (agentMemoryEntityList.isEmpty())
      throw new NullPointerException("agentMemoryId not found!");
    String memoryChatId = agentMemoryEntityList.get(0).getChatId();
    if (role.equals("ROLE_" + "wx_user")) {
      if (wxUserService.findAllByName(username).isEmpty()) {
        return false;
      }
      List<WxUserEntity> wxUserEntityList = wxUserService.findAllByName(username);
      String appid = wxUserEntityList.get(0).getAppid();
      String openid = wxUserEntityList.get(0).getOpenid();
      if (memoryChatId.equals(appid + openid)) {
        return true;
      }
      List<WxProductBindEntity> wxProductBindEntityList =
          wxProductBindService.findAllByAppidAndOpenid(appid, openid);
      for (WxProductBindEntity bind : wxProductBindEntityList) {
        if (memoryChatId.startsWith("chatProduct" + bind.getProductId())
            || RodakConversation.belongsToProduct(memoryChatId, bind.getProductId())) {
          return true;
        }
      }
      return false;
    } else if (!role.equals("[ROLE_admin]")) {
      var userList = userService.findAllByUsername(username);
      if (userList.isEmpty())
        return false;
      int userId = userList.get(0).getId();
      List<UserProductBindEntity> userProductBindEntityList =
          userProductBindService.findAllByUserId(userId);
      for (UserProductBindEntity bind : userProductBindEntityList) {
        if (memoryChatId.startsWith("chatProduct" + bind.getProductId())
            || RodakConversation.belongsToProduct(memoryChatId, bind.getProductId())) {
          return true;
        }
      }
      return false;
    }
    return true;
  }

  @Override
  public boolean controlAuthorizeAgentMemory(String token, String chatId) {
    List<AgentMemoryEntity> agentMemoryEntityList = agentMemoryService.findAllByChatId(chatId);
    if (agentMemoryEntityList.isEmpty())
      throw new NullPointerException("chatId not found!");
    return this.controlAuthorizeAgentMemory(token,
        agentMemoryEntityList.get(0).getId());
  }

  @Override
  public boolean controlAuthorizeCodingAgentDevice(String token, int id) {
    List<CodingAgentDeviceEntity> codingAgentDeviceEntityList =
        codingAgentDeviceService.findAllById(id);
    if (codingAgentDeviceEntityList.isEmpty())
      throw new NullPointerException("codingAgentDeviceId not found!");
    return this.controlAuthorizeProduct(token,
        codingAgentDeviceEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeCodingAgentSession(String token, int id) {
    List<CodingAgentSession> codingAgentSessionList = codingAgentSessionService.findAllById(id);
    if (codingAgentSessionList.isEmpty())
      throw new NullPointerException("codingAgentSessionId not found!");
    return this.controlAuthorizeCodingAgentDevice(token,
        codingAgentSessionList.get(0).getAgentId());
  }

  @Override
  public boolean controlAuthorizeLlmProviderInformation(String token, int id) {
    String token_deal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(token_deal);
    String username = JwtTokenUtil.getUsername(token_deal);
    if (role.equals("[ROLE_admin]"))
      return true;
    else {
      List<LlmProviderInformationEntity> llmProviderInformationEntityList =
          llmProviderInformationService.findAllById(id);
      if (llmProviderInformationEntityList.isEmpty()) {
        throw new NullPointerException("llmProviderInformationId not found!");
      } else {
        return username.equals(llmProviderInformationEntityList.get(0).getUserName());
      }
    }
  }

  @Override
  public boolean controlAuthorizeProductLlmModel(String token, int id) {
    List<ProductLlmModelEntity> productLlmModelEntityList = productLlmModelService.findAllById(id);
    if (productLlmModelEntityList.isEmpty())
      throw new NullPointerException("productLlmModelId not found!");
    return this.controlAuthorizeProduct(token,
        productLlmModelEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeProductSkills(String token, int productSkillsId) {
    List<ProductSkillsEntity> productSkillsEntityList =
        productSkillsService.findAllById(productSkillsId);
    if (productSkillsEntityList.isEmpty())
      throw new NullPointerException("productSkillsId not found!");
    return this.controlAuthorizeProduct(token,
        productSkillsEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeTimeSchedule(String token, int timeScheduleId) {
    List<TimeScheduleEntity> timeScheduleEntityList =
        timeScheduleService.findAllById(timeScheduleId);
    if (timeScheduleEntityList.isEmpty())
      throw new NullPointerException("timeScheduleId not found!");
    return this.controlAuthorizeProduct(token,
        timeScheduleEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeProductAsr(String token, int id) {
    List<ProductAsrEntity> productAsrEntityList = productAsrService.findAllById(id);
    if (productAsrEntityList.isEmpty())
      throw new NullPointerException("productAsrId not found!");
    return this.controlAuthorizeProduct(token,
        productAsrEntityList.get(0).getProductId());
  }

  @Override
  public boolean controlAuthorizeHistoryMessage(String token, int id) {
    String token_deal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(token_deal);
    String username = JwtTokenUtil.getUsername(token_deal);
    List<HistoryMessageEntity> historyMessageEntityList = historyMessageService.findAllById(id);
    if (historyMessageEntityList.isEmpty())
      throw new NullPointerException("historyMessageId not found!");
    String memoryChatId = historyMessageEntityList.get(0).getChatId();
    if (role.equals("ROLE_" + "wx_user")) {
      if (wxUserService.findAllByName(username).isEmpty()) {
        return false;
      }
      List<WxUserEntity> wxUserEntityList = wxUserService.findAllByName(username);
      String appid = wxUserEntityList.get(0).getAppid();
      String openid = wxUserEntityList.get(0).getOpenid();
      if (memoryChatId.equals(appid + openid)) {
        return true;
      }
      List<WxProductBindEntity> wxProductBindEntityList =
          wxProductBindService.findAllByAppidAndOpenid(appid, openid);
      for (WxProductBindEntity bind : wxProductBindEntityList) {
        if (memoryChatId.startsWith("chatProduct" + bind.getProductId())
            || RodakConversation.belongsToProduct(memoryChatId, bind.getProductId())) {
          return true;
        }
      }
      return false;
    } else if (!role.equals("[ROLE_admin]")) {
      var userList = userService.findAllByUsername(username);
      if (userList.isEmpty())
        return false;
      int userId = userList.get(0).getId();
      List<UserProductBindEntity> userProductBindEntityList =
          userProductBindService.findAllByUserId(userId);
      for (UserProductBindEntity bind : userProductBindEntityList) {
        if (memoryChatId.startsWith("chatProduct" + bind.getProductId())
            || RodakConversation.belongsToProduct(memoryChatId, bind.getProductId())) {
          return true;
        }
      }
      return false;
    }
    return true;
  }

  @Override
  public boolean controlAuthorizeProduct(String token, int productId) {
    String token_deal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(token_deal);
    String username = JwtTokenUtil.getUsername(token_deal);
    if (role.equals("ROLE_" + "wx_user")) {
      if (wxUserService.findAllByName(username).isEmpty()) {
        return false;
      }
      List<WxUserEntity> wxUserEntityList = wxUserService.findAllByName(username);
      String appid = wxUserEntityList.get(0).getAppid();
      String openid = wxUserEntityList.get(0).getOpenid();
      // log.info("productId{}",productId);
      return !wxProductBindService.findByAppidAndOpenidAndProductId(appid, openid, productId)
          .isEmpty();
    } else if (!role.equals("[ROLE_admin]")) {
      var userList = userService.findAllByUsername(username);
      if (userList.isEmpty())
        return false;
      int userId = userList.get(0).getId();
      return !userProductBindService.findAllByUserIdAndProductId(userId, productId).isEmpty();
    }
    return true;
  }
}
