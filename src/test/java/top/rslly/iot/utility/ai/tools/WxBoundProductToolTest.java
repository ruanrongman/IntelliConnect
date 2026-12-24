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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.alibaba.fastjson.JSON;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.WxProductBindEntity;
import top.rslly.iot.models.WxUserEntity;
import top.rslly.iot.services.thingsModel.ProductServiceImpl;
import top.rslly.iot.services.wechat.WxProductBindServiceImpl;
import top.rslly.iot.services.wechat.WxUserServiceImpl;
import top.rslly.iot.utility.ai.LlmDiyUtility;
import top.rslly.iot.utility.ai.llm.LLM;
import top.rslly.iot.utility.ai.prompts.WxBoundProductToolPrompt;

class WxBoundProductToolTest {
  private static final Map<String, Object> CONTEXT =
      Map.of("productId", 0, "microappid", "app", "openId", "user");

  private final WxUserServiceImpl users = mock(WxUserServiceImpl.class);
  private final ProductServiceImpl products = mock(ProductServiceImpl.class);
  private final WxProductBindServiceImpl bindings = mock(WxProductBindServiceImpl.class);
  private final LLM llm = mock(LLM.class);
  private final WxBoundProductTool tool = new WxBoundProductTool();

  @BeforeEach
  void setUp() {
    var factory = mock(LlmDiyUtility.class);
    when(users.findAllByAppidAndOpenid("app", "user")).thenReturn(List.of(new WxUserEntity()));
    when(factory.getDiyLlm(eq(0), any(), eq("6"))).thenReturn(llm);
    tool.setWxUserService(users);
    tool.setProductService(products);
    tool.setWxProductBindService(bindings);
    tool.setWxBoundProductToolPrompt(new WxBoundProductToolPrompt());
    tool.setLlmDiyUtility(factory);
  }

  @Test
  void listsOnlyProductNamesWithoutBindingOrUnbinding() {
    var product = new ProductEntity();
    product.setProductName("客厅灯");
    product.setKeyvalue("private-key");
    when(bindings.findBoundProducts("app", "user")).thenReturn(List.of(product));
    respondWith("""
        {"action":{"code":200,"operation":"query"}}
        """);

    assertEquals("已绑定产品：客厅灯。", tool.run("我绑定了哪些产品？", CONTEXT));
    verify(bindings).findBoundProducts("app", "user");
    verifyNoMoreInteractions(bindings);
    verifyNoInteractions(products);
  }

  @Test
  void reportsNoBindings() {
    respondWith("""
        {"action":{"code":"200","operation":"query"}}
        """);
    assertEquals("当前还没有绑定产品。", tool.run("列出已绑定产品", CONTEXT));
    verify(bindings).findBoundProducts("app", "user");
    verifyNoMoreInteractions(bindings);
  }

  @Test
  void rejectsNonWechatContextBeforeReadingBindings() {
    assertTrue(tool.run("我绑定了哪些产品？", Map.of("productId", 0)).contains("微信客服"));
    verifyNoInteractions(users, llm, bindings);
  }

  @Test
  void stillBindsAndUnbindsWithAnExplicitOperation() {
    var product = new ProductEntity();
    product.setId(7);
    when(products.findAllByProductName("A")).thenReturn(List.of(product));
    when(bindings.wxBindProduct("app", "user", "A", "key")).thenReturn(true);
    respondWith(
        """
            {"action":{"code":200,"operation":"bind","productName":"A","productKey":"key","answer":"已绑定"}}
            """);
    assertEquals("已绑定", tool.run("绑定 A，密钥 key", CONTEXT));
    verify(bindings).wxBindProduct("app", "user", "A", "key");

    when(bindings.findByAppidAndOpenidAndProductId("app", "user", 7))
        .thenReturn(List.of(new WxProductBindEntity()));
    when(bindings.wxUnBindProduct("app", "user", "A", "key")).thenReturn(true);
    respondWith(
        """
            {"action":{"code":200,"operation":"unbind","productName":"A","productKey":"key","answer":"已解绑"}}
            """);
    assertEquals("已解绑", tool.run("解绑 A，密钥 key", CONTEXT));
    verify(bindings).wxUnBindProduct("app", "user", "A", "key");
  }

  @Test
  void repeatedUnbindNeverRebindsTheProduct() {
    var product = new ProductEntity();
    product.setId(7);
    when(products.findAllByProductName("A")).thenReturn(List.of(product));
    respondWith("""
        {"action":{"code":200,"operation":"unbind","productName":"A","productKey":"key"}}
        """);
    var answer = tool.run("解绑 A", CONTEXT);
    assertTrue(answer.contains("尚未绑定"));
    verify(bindings).findByAppidAndOpenidAndProductId("app", "user", 7);
    verifyNoMoreInteractions(bindings);
  }

  private void respondWith(String json) {
    when(llm.jsonChat(anyString(), anyList(), eq(true))).thenReturn(JSON.parseObject(json));
  }
}
