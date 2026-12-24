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
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.services.agent.LlmProviderInformationServiceImpl;
import top.rslly.iot.services.agent.ProductLlmModelServiceImpl;
import top.rslly.iot.services.thingsModel.ProductServiceImpl;
import top.rslly.iot.services.wechat.WxProductBindServiceImpl;
import top.rslly.iot.services.wechat.WxUserServiceImpl;
import top.rslly.iot.utility.ai.LlmDiyUtility;
import top.rslly.iot.utility.ai.ModelMessage;
import top.rslly.iot.utility.ai.ModelMessageRole;
import top.rslly.iot.utility.ai.llm.LLM;
import top.rslly.iot.utility.ai.llm.LLMFactory;
import top.rslly.iot.utility.ai.prompts.WxBoundProductToolPrompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Data
@Component
@Slf4j
public class WxBoundProductTool implements BaseTool<String> {
  @Autowired
  private WxBoundProductToolPrompt wxBoundProductToolPrompt;
  @Autowired
  private WxUserServiceImpl wxUserService;
  @Autowired
  private WxProductBindServiceImpl wxProductBindService;
  @Autowired
  private ProductServiceImpl productService;
  @Autowired
  private LlmDiyUtility llmDiyUtility;
  @Value("${ai.wxBoundProductTool-llm}")
  private String llmName;
  private String name = "wxBoundProductTool";
  private String description = """
      Bind or unbind a WeChat product, or list the products bound by the current WeChat user.
      A product name and key are required for binding and unbinding.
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
    LLM llm = llmDiyUtility.getDiyLlm(productId, llmName, "6");
    List<ModelMessage> messages = new ArrayList<>();
    ModelMessage systemMessage =
        new ModelMessage(ModelMessageRole.SYSTEM.value(),
            wxBoundProductToolPrompt.getWxProductBoundTool());
    ModelMessage userMessage = new ModelMessage(ModelMessageRole.USER.value(), question);
    messages.add(systemMessage);
    messages.add(userMessage);
    try {
      var obj = llm.jsonChat(question, messages, true).getJSONObject("action");
      return processLlmResult(obj, appid, openid);
    } catch (Exception e) {
      log.error("WxBoundProductTool error{}", e.getMessage());
      return "微信产品绑定操作发生异常，请重试。";
    }
  }

  private String processLlmResult(JSONObject jsonObject, String appid, String openId) {
    if (jsonObject != null && "200".equals(jsonObject.getString("code"))) {
      var operation = jsonObject.getString("operation");
      if ("query".equals(operation)) {
        var products = wxProductBindService.findBoundProducts(appid, openId);
        if (products.isEmpty()) {
          return "当前还没有绑定产品。";
        }
        return "已绑定产品：" + products.stream()
            .map(ProductEntity::getProductName)
            .collect(Collectors.joining("、")) + "。";
      }
      if (!"bind".equals(operation) && !"unbind".equals(operation)) {
        return "请明确要查询、绑定还是解绑产品。";
      }
      var productName = jsonObject.getString("productName");
      var productKey = jsonObject.getString("productKey");
      if (productName == null || productName.isBlank() || productKey == null
          || productKey.isBlank()) {
        return "请提供产品名称和密钥。";
      }
      boolean bind = "bind".equals(operation);
      var answer = jsonObject.getString("answer");
      String toolResult;
      var productList = productService.findAllByProductName(productName);
      if (productList.isEmpty()) {
        toolResult = "对不起小主人，没有找到" + productName + "产品";
      } else {
        if (!wxProductBindService
            .findByAppidAndOpenidAndProductId(appid, openId, productList.get(0).getId())
            .isEmpty()) {
          if (bind) {
            toolResult = "对不起小主人，你已经绑定过该产品了，无需重复绑定";
          } else {
            boolean result =
                wxProductBindService.wxUnBindProduct(appid, openId, productName, productKey);
            if (result)
              toolResult = answer;
            else
              toolResult = "对不起小主人，我解除绑定失败了，请再试一次吧,参考输入格式为解除绑定XXX产品，密钥为XXX";
          }
        } else if (!bind) {
          toolResult = "你尚未绑定该产品，无需重复解绑。";
        } else {
          boolean result =
              wxProductBindService.wxBindProduct(appid, openId, productName, productKey);
          if (result)
            toolResult = answer;
          else
            toolResult = "对不起小主人，我绑定失败了，请再试一次吧,参考输入格式为绑定XXX产品，密钥为XXX";
        }
      }
      return toolResult;

    } else {
      return "请明确要查询、绑定还是解绑产品。";
    }
  }
}
