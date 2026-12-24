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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.services.McpEndpointConfigService;
import top.rslly.iot.services.agent.McpServerServiceImpl;
import top.rslly.iot.services.agent.ProductSkillsServiceImpl;
import top.rslly.iot.services.agent.ProductToolsBanServiceImpl;
import top.rslly.iot.utility.ai.llm.FunctionToolSpec;
import top.rslly.iot.utility.ai.mcp.McpWebsocket;
import top.rslly.iot.utility.ai.sandbox.SandboxService;

class FunctionCallingRouterKnowledgeRouteTest {
  private FunctionCallingRouterTool routerTool;
  private KnowledgeTool knowledgeTool;
  private ProductToolsBanServiceImpl productToolsBanService;
  private KnowledgeGraphicAgentTool graphTool;

  @BeforeEach
  void setUp() {
    routerTool = new FunctionCallingRouterTool();
    knowledgeTool = Mockito.mock(KnowledgeTool.class);
    graphTool = Mockito.mock(KnowledgeGraphicAgentTool.class);
    ReflectionTestUtils.setField(routerTool, "knowledgeGraphicAgentTool", graphTool);
    productToolsBanService = Mockito.mock(ProductToolsBanServiceImpl.class);
    ReflectionTestUtils.setField(routerTool, "knowledgeTool", knowledgeTool);
    ReflectionTestUtils.setField(routerTool, "productToolsBanService", productToolsBanService);
    ReflectionTestUtils.setField(routerTool, "mcpServerService",
        Mockito.mock(McpServerServiceImpl.class));
    ReflectionTestUtils.setField(routerTool, "productSkillsService",
        Mockito.mock(ProductSkillsServiceImpl.class));
    ReflectionTestUtils.setField(routerTool, "mcpWebsocket", Mockito.mock(McpWebsocket.class));
    ReflectionTestUtils.setField(routerTool, "mcpEndpointConfigService",
        Mockito.mock(McpEndpointConfigService.class));
    ReflectionTestUtils.setField(routerTool, "sandboxService",
        Mockito.mock(SandboxService.class));
  }

  @Test
  void addsKnowledgeCoverageToAgentRouteWhenAvailable() {
    when(productToolsBanService.getProductToolsBanList(12)).thenReturn(List.of());
    when(knowledgeTool.getRoutingDescription(12)).thenReturn("knowledge coverage");

    List<FunctionToolSpec> specs = ReflectionTestUtils.invokeMethod(routerTool,
        "buildToolSpecs", 12, "chatProduct12");

    FunctionToolSpec agentRoute = specs.stream()
        .filter(spec -> spec.name().equals("route_agent"))
        .findFirst().orElseThrow();
    assertTrue(agentRoute.description().contains("knowledge coverage"));
    assertTrue(agentRoute.description().contains("workspaceTool"));
    assertTrue(agentRoute.description()
        .contains("List/read/write/edit/delete work even when the sandbox is disabled"));
  }

  @Test
  void advertisesWechatQueriesUnderTheExistingFunctions() {
    when(knowledgeTool.getRoutingDescription(12)).thenReturn("");
    List<FunctionToolSpec> specs = ReflectionTestUtils.invokeMethod(routerTool,
        "buildToolSpecs", 12, "appUser");

    assertTrue(specs.stream().anyMatch(spec -> spec.name().equals("route_bind_product")
        && spec.description().contains("我绑定了哪些产品？")));
    assertTrue(specs.stream().anyMatch(spec -> spec.name().equals("route_switch_product")
        && spec.description().contains("我现在用的是哪个产品？")
        && spec.description().contains("有哪些产品可以切换？")));
  }

  @Test
  void keepsAgentRouteFreeOfKnowledgeCoverageWhenUnavailable() {
    when(productToolsBanService.getProductToolsBanList(12)).thenReturn(List.of("knowledge"));
    when(knowledgeTool.getRoutingDescription(12)).thenReturn("");

    List<FunctionToolSpec> specs = ReflectionTestUtils.invokeMethod(routerTool,
        "buildToolSpecs", 12, "chatProduct12");

    FunctionToolSpec agentRoute = specs.stream()
        .filter(spec -> spec.name().equals("route_agent"))
        .findFirst().orElseThrow();
    assertFalse(agentRoute.description().contains("knowledge coverage"));
  }

  @Test
  void keepsGraphRouteAndExplainsDisabledSwitch() {
    when(knowledgeTool.getRoutingDescription(12)).thenReturn("");
    when(graphTool.getRoutingDescription(12)).thenReturn("knowledgeGraphicAgentTool switch ON");
    List<FunctionToolSpec> specs = ReflectionTestUtils.invokeMethod(routerTool,
        "buildToolSpecs", 12, "chatProduct12");
    assertTrue(specs.stream().filter(s -> s.name().equals("route_agent"))
        .findFirst().orElseThrow().description().contains("knowledgeGraphicAgentTool"));
    when(graphTool.getRoutingDescription(12)).thenReturn("knowledgeGraphicAgentTool switch OFF");
    specs = ReflectionTestUtils.invokeMethod(routerTool, "buildToolSpecs", 12, "chatProduct12");
    String disabled = specs.stream().filter(s -> s.name().equals("route_agent"))
        .findFirst().orElseThrow().description();
    assertTrue(disabled.contains("knowledgeGraphicAgentTool"));
    assertTrue(disabled.contains("switch OFF"));
  }
}
