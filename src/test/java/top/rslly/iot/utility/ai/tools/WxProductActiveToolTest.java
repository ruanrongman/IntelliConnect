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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.models.WxProductBindEntity;
import top.rslly.iot.models.WxUserEntity;
import top.rslly.iot.services.thingsModel.ProductServiceImpl;
import top.rslly.iot.services.wechat.WxProductActiveServiceImpl;
import top.rslly.iot.services.wechat.WxProductBindServiceImpl;
import top.rslly.iot.services.wechat.WxUserServiceImpl;
import top.rslly.iot.utility.ai.LlmDiyUtility;
import top.rslly.iot.utility.ai.llm.LLM;
import top.rslly.iot.utility.ai.prompts.WxProductActiveToolPrompt;

class WxProductActiveToolTest {
  private static final String QUERY = """
      {"action":{"code":200,"operation":"query"}}
      """;

  private final ProductServiceImpl products = mock(ProductServiceImpl.class);
  private final WxProductBindServiceImpl bindings = mock(WxProductBindServiceImpl.class);
  private final WxProductActiveServiceImpl active = mock(WxProductActiveServiceImpl.class);
  private final LLM llm = mock(LLM.class);
  private final WxProductActiveTool tool = new WxProductActiveTool();

  @BeforeEach
  void setUp() {
    var users = mock(WxUserServiceImpl.class);
    var factory = mock(LlmDiyUtility.class);
    when(users.findAllByAppidAndOpenid("app", "user")).thenReturn(List.of(new WxUserEntity()));
    when(factory.getDiyLlm(anyInt(), any(), eq("7"))).thenReturn(llm);
    tool.setWxUserService(users);
    tool.setProductService(products);
    tool.setWxProductBindService(bindings);
    tool.setWxProductActiveService(active);
    tool.setWxProductActiveToolPrompt(new WxProductActiveToolPrompt());
    tool.setLlmDiyUtility(factory);
  }

  @Test
  void marksTheCurrentProductAmongTheBoundProductsWithoutSwitching() {
    when(bindings.findBoundProducts("app", "user"))
        .thenReturn(List.of(product(7, "客厅灯"), product(8, "卧室灯")));
    respondWith(QUERY);

    assertEquals("已绑定产品：客厅灯、卧室灯（当前使用）。", run("哪些产品可以切换？", 8));
    verify(bindings).findBoundProducts("app", "user");
    verifyNoMoreInteractions(bindings);
    verifyNoInteractions(products, active);
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 9})
  void reportsNoCurrentBoundProduct(int currentProductId) {
    when(bindings.findBoundProducts("app", "user")).thenReturn(List.of(product(7, "客厅灯")));
    respondWith(QUERY);

    assertEquals("已绑定产品：客厅灯。当前没有正在使用的已绑定产品。",
        run("我现在用的是哪个产品？", currentProductId));
    verifyNoInteractions(active);
  }

  @Test
  void reportsNoBindingsWhenTheChatUsesADefaultProduct() {
    respondWith(QUERY);
    assertEquals("当前还没有绑定产品。", run("哪些产品可以切换？", 9));
    verify(bindings).findBoundProducts("app", "user");
    verifyNoInteractions(products, active);
  }

  @Test
  void requiresExplicitSwitchOperation() {
    respondWith("""
        {"action":{"code":200,"productName":"客厅灯"}}
        """);
    assertEquals("请明确要查询还是切换产品。", run("客厅灯是当前产品吗？", 0));
    verifyNoInteractions(products, bindings, active);
  }

  @Test
  void switchesToABoundProduct() {
    when(products.findAllByProductName("客厅灯")).thenReturn(List.of(product(7, "客厅灯")));
    when(bindings.findByAppidAndOpenidAndProductId("app", "user", 7))
        .thenReturn(List.of(new WxProductBindEntity()));
    respondWith("""
        {"action":{"code":200,"operation":"switch","productName":"客厅灯","answer":"已切换"}}
        """);

    assertEquals("已切换", run("切换到客厅灯", 8));
    verify(active).setUp(argThat(selection -> selection.getProductId() == 7
        && "app".equals(selection.getAppid()) && "user".equals(selection.getOpenid())));
  }

  private ProductEntity product(int id, String name) {
    var product = new ProductEntity();
    product.setId(id);
    product.setProductName(name);
    return product;
  }

  private void respondWith(String json) {
    when(llm.jsonChat(anyString(), anyList(), eq(true))).thenReturn(JSON.parseObject(json));
  }

  private String run(String text, int currentProductId) {
    return tool.run(text, Map.of("productId", currentProductId, "microappid", "app",
        "openId", "user"));
  }
}
