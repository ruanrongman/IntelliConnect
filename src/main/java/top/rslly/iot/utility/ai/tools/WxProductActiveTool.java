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
package top.rslly.iot.utility.ai.tools;

import com.alibaba.fastjson.JSONObject;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import top.rslly.iot.models.WxProductActiveEntity;
import top.rslly.iot.services.thingsModel.ProductServiceImpl;
import top.rslly.iot.services.wechat.WxProductActiveServiceImpl;
import top.rslly.iot.services.wechat.WxProductBindServiceImpl;
import top.rslly.iot.services.wechat.WxUserServiceImpl;
import top.rslly.iot.utility.ai.LlmDiyUtility;
import top.rslly.iot.utility.ai.ModelMessage;
import top.rslly.iot.utility.ai.ModelMessageRole;
import top.rslly.iot.utility.ai.llm.LLM;
import top.rslly.iot.utility.ai.prompts.WxProductActiveToolPrompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Data
@Component
@Slf4j
public class WxProductActiveTool implements BaseTool<String> {
  @Autowired
  private WxProductActiveToolPrompt wxProductActiveToolPrompt;
  @Autowired
  private ProductServiceImpl productService;
  @Autowired
  private WxProductBindServiceImpl wxProductBindService;
  @Autowired
  private WxProductActiveServiceImpl wxProductActiveService;
  @Autowired
  private WxUserServiceImpl wxUserService;
  @Autowired
  private LlmDiyUtility llmDiyUtility;
  @Value("${ai.wxProductActiveTool-llm}")
  private String llmName;
  private String name = "wxProductActiveTool";
  private String description = """
      Switch the product controlled via WeChat, or list bound products and show the current one.
      A product name is required when switching.
      """;

  public String run(String question) {
    return null;
  }

  @Override
  public String run(String question, Map<String, Object> globalMessage) {
    int productId = (int) globalMessage.get("productId");
    String openid = (String) globalMessage.get("openId");
    if (!globalMessage.containsKey("microappid"))
      return "检测到当前不在微信客服对话环境，该功能无法使用";
    String appid = (String) globalMessage.get("microappid");
    if (wxUserService.findAllByAppidAndOpenid(appid, openid).isEmpty())
      return "检测到当前不在微信客服对话环境，该功能无法使用";
    LLM llm = llmDiyUtility.getDiyLlm(productId, llmName, "7");
    List<ModelMessage> messages = new ArrayList<>();
    ModelMessage systemMessage =
        new ModelMessage(ModelMessageRole.SYSTEM.value(),
            wxProductActiveToolPrompt.getWxProductActiveTool());
    ModelMessage userMessage = new ModelMessage(ModelMessageRole.USER.value(), question);
    messages.add(systemMessage);
    messages.add(userMessage);
    try {
      var obj = llm.jsonChat(question, messages, true).getJSONObject("action");
      return processLlmResult(obj, appid, openid, productId);
    } catch (Exception e) {
      log.error("WxProductActiveTool error{}", e.getMessage());
      return "微信产品查询或切换发生异常，请重试。";
    }
  }

  private String processLlmResult(JSONObject jsonObject, String appid, String openId,
      int currentProductId) {
    if (jsonObject != null && "200".equals(jsonObject.getString("code"))) {
      var operation = jsonObject.getString("operation");
      if ("query".equals(operation)) {
        return describeBoundProducts(appid, openId, currentProductId);
      }
      if (!"switch".equals(operation)) {
        return "请明确要查询还是切换产品。";
      }
      var productName = jsonObject.getString("productName");
      if (productName == null || productName.isBlank()) {
        return "请提供要切换到的产品名称。";
      }
      var answer = jsonObject.getString("answer");
      var productList = productService.findAllByProductName(productName);
      String toolResult;
      if (productList.isEmpty())
        toolResult = "对不起小主人，没有找到" + productName + "产品";
      else {
        if (wxProductBindService
            .findByAppidAndOpenidAndProductId(appid, openId, productList.get(0).getId()).isEmpty())
          toolResult = "对不起小主人，你还没绑定该产品，请先绑定该产品再来设置吧";
        else {
          WxProductActiveEntity wxProductActiveEntity = new WxProductActiveEntity();
          wxProductActiveEntity.setOpenid(openId);
          wxProductActiveEntity.setAppid(appid);
          wxProductActiveEntity.setProductId(productList.get(0).getId());
          if (wxProductActiveService
              .findAllByProductIdAndAppidAndOpenid(wxProductActiveEntity.getProductId(), appid,
                  wxProductActiveEntity.getOpenid())
              .isEmpty()) {
            wxProductActiveService.setUp(wxProductActiveEntity);
            toolResult = answer;
          } else {
            toolResult = "对不起小主人，你当前已经能控制该产品了，无需进行切换";
          }
        }
      }
      return toolResult;
    } else {
      return "请明确要查询还是切换产品。";
    }
  }

  private String describeBoundProducts(String appid, String openId, int currentProductId) {
    var products = wxProductBindService.findBoundProducts(appid, openId);
    if (products.isEmpty()) {
      return "当前还没有绑定产品。";
    }
    String names = products.stream()
        .map(product -> product.getProductName()
            + (product.getId() == currentProductId ? "（当前使用）" : ""))
        .collect(Collectors.joining("、"));
    String result = "已绑定产品：" + names + "。";
    if (products.stream().noneMatch(product -> product.getId() == currentProductId)) {
      return result + "当前没有正在使用的已绑定产品。";
    }
    return result;
  }
}
