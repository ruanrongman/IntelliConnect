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
package top.rslly.iot.utility.ai.llm;

import com.openai.core.JsonValue;
import com.openai.models.ReasoningEffort;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import com.openai.models.chat.completions.ChatCompletionMessageFunctionToolCall;
import com.openai.models.chat.completions.ChatCompletionMessageToolCall;
import com.openai.models.chat.completions.ChatCompletionMessageParam;
import org.springframework.test.util.ReflectionTestUtils;
import top.rslly.iot.utility.ai.ConversationHistoryCodec;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import top.rslly.iot.utility.ai.ModelMessage;
import top.rslly.iot.utility.ai.ModelMessageRole;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

class DeepSeekTest {

  @Test
  void nonStreamingToolResultKeepsProviderIdRawArgumentsAndAssistantContent() {
    DeepSeek deepSeek =
        new DeepSeek("https://api.deepseek.com", "deepseek-chat", "test-key", false, 128);
    String arguments = "{\"args\":\" untouched \"}";
    var toolCall =
        ChatCompletionMessageToolCall.ofFunction(ChatCompletionMessageFunctionToolCall.builder()
            .id("real-provider-call-id")
            .function(ChatCompletionMessageFunctionToolCall.Function.builder()
                .name("route_weather").arguments(arguments).build())
            .build());

    FunctionResult result = ReflectionTestUtils.invokeMethod(deepSeek, "toToolCallResult", toolCall,
        "assistant preamble", "reasoning content");

    Assertions.assertEquals("real-provider-call-id", result.getToolCallId());
    Assertions.assertEquals("route_weather", result.getFunctionName());
    Assertions.assertEquals(arguments, result.getArguments());
    Assertions.assertEquals("assistant preamble", result.getReply());
    Assertions.assertEquals("reasoning content", result.getReasoningContent());
  }

  @Test
  void restoredProtocolBecomesMatchedLlmMessagesAndRetainsFinalAnswer() {
    DeepSeek deepSeek =
        new DeepSeek("https://api.deepseek.com", "deepseek-chat", "test-key", false, 128);
    List<ModelMessage> restored = ConversationHistoryCodec.restoreCache(List.of(
        Map.of("role", "user", "content", "question"),
        Map.of("role", "assistant", "content",
            Map.of("toolCallId", "real-id", "functionName", "route_weather", "arguments", "{}")),
        Map.of("role", "tool", "content", Map.of("toolCallId", "real-id", "content", "sunny")),
        Map.of("role", "assistant", "content", "visible final answer")));

    List<ChatCompletionMessageParam> messages =
        ReflectionTestUtils.invokeMethod(deepSeek, "toMessageParams", restored);

    Assertions.assertEquals(4, messages.size());
    Assertions.assertEquals("real-id",
        messages.get(1).asAssistant().toolCalls().orElseThrow().getFirst().asFunction().id());
    Assertions.assertEquals("real-id", messages.get(2).asTool().toolCallId());
    Assertions.assertEquals("visible final answer",
        messages.get(3).asAssistant().content().orElseThrow().asText());
  }

  @Test
  void officialDeepSeekDisablesThinkingWithOfficialParameter() throws Exception {
    ChatCompletionCreateParams params = buildTextParams(
        new DeepSeek("https://api.deepseek.com", "deepseek-v3.1", "test-key", false, 128));

    Map<String, JsonValue> additionalBody = params._additionalBodyProperties();
    Assertions.assertFalse(additionalBody.containsKey("enable_thinking"));
    Assertions.assertEquals("disabled",
        additionalBody.get("thinking").convert(Map.class).get("type"));
  }

  @Test
  void compatibleProviderKeepsLegacyDisableThinkingParameter() throws Exception {
    ChatCompletionCreateParams params = buildTextParams(
        new DeepSeek("https://dashscope.aliyuncs.com/compatible-mode", "deepseek-v4-flash",
            "test-key", false, 128));

    Map<String, JsonValue> additionalBody = params._additionalBodyProperties();
    Assertions.assertEquals(Boolean.FALSE,
        additionalBody.get("enable_thinking").convert(Boolean.class));
    Assertions.assertFalse(additionalBody.containsKey("thinking"));
  }

  @Test
  void officialDeepSeekEnablesThinkingWithOfficialParameter() throws Exception {
    ChatCompletionCreateParams params = buildTextParams(
        new DeepSeek("https://api.deepseek.com", "deepseek-chat", "test-key", true, 256));

    Map<String, JsonValue> additionalBody = params._additionalBodyProperties();
    Assertions.assertFalse(additionalBody.containsKey("enable_thinking"));
    Assertions.assertFalse(additionalBody.containsKey("thinking_budget"));
    Assertions.assertEquals("enabled",
        additionalBody.get("thinking").convert(Map.class).get("type"));
  }

  @Test
  void compatibleProviderEnableThinkingKeepsExistingThinkingBudgetParameters() throws Exception {
    ChatCompletionCreateParams params = buildTextParams(
        new DeepSeek("https://dashscope.aliyuncs.com/compatible-mode", "deepseek-chat",
            "test-key", true, 256));

    Map<String, JsonValue> additionalBody = params._additionalBodyProperties();
    Assertions.assertEquals(Boolean.TRUE,
        additionalBody.get("enable_thinking").convert(Boolean.class));
    Assertions.assertEquals(256,
        additionalBody.get("thinking_budget").convert(Integer.class));
    Assertions.assertFalse(additionalBody.containsKey("thinking"));
  }

  @Test
  void dashScopeSearchParameterIsAddedOnlyWhenRequestedAndEnabled() throws Exception {
    DeepSeek enabled = new DeepSeek("https://dashscope.aliyuncs.com/compatible-mode",
        "qwen-plus", "test-key", false, 128, 0.6, 0.85, true);
    DeepSeek disabled = new DeepSeek("https://dashscope.aliyuncs.com/compatible-mode",
        "qwen-plus", "test-key", false, 128, 0.6, 0.85, false);

    Map<String, JsonValue> enabledBody = buildTextParams(enabled, true)._additionalBodyProperties();
    Assertions.assertEquals(Boolean.TRUE, enabledBody.get("enable_search").convert(Boolean.class));
    Assertions.assertFalse(buildTextParams(enabled, false)._additionalBodyProperties()
        .containsKey("enable_search"));
    Assertions.assertFalse(buildTextParams(disabled, true)._additionalBodyProperties()
        .containsKey("enable_search"));
  }

  @Test
  void legacyConstructorsAndFactoryCallsDefaultToSearchDisabled() throws Exception {
    DeepSeek deepSeek = new DeepSeek("https://dashscope.aliyuncs.com/compatible-mode",
        "qwen-plus", "test-key", false, 128);
    Assertions.assertFalse(buildTextParams(deepSeek, true)._additionalBodyProperties()
        .containsKey("enable_search"));

    LLM factoryLlm = LLMFactory.getLLM("factory-default-search-model",
        "https://dashscope.aliyuncs.com/compatible-mode", "test-key", false, 128);
    Assertions.assertFalse(buildTextParams((DeepSeek) factoryLlm, true)
        ._additionalBodyProperties().containsKey("enable_search"));
  }

  @Test
  void nonDashScopeProviderDoesNotReceiveDashScopeSearchParameter() throws Exception {
    DeepSeek siliconFlow = new DeepSeek("https://api.siliconflow.cn", "qwen-plus", "test-key",
        false, 128, 0.6, 0.85, true);

    Assertions.assertFalse(buildTextParams(siliconFlow, true)._additionalBodyProperties()
        .containsKey("enable_search"));
  }

  @Test
  void maasProviderReceivesDashScopeSearchParameter() throws Exception {
    DeepSeek maas = new DeepSeek("https://tenant.maas.aliyuncs.com/v1", "qwen-plus", "test-key",
        false, 128, 0.6, 0.85, true);

    Assertions.assertEquals(Boolean.TRUE,
        buildTextParams(maas, true)._additionalBodyProperties().get("enable_search")
            .convert(Boolean.class));
  }

  @Test
  void regionalDashScopeHostIsDetectedAsDashScopeProvider() throws Exception {
    DeepSeek intl = new DeepSeek("https://dashscope-intl.aliyuncs.com/compatible-mode", "qwen-plus",
        "test-key", false, 128, 0.6, 0.85, true);

    Assertions.assertEquals(Boolean.TRUE,
        buildTextParams(intl, true)._additionalBodyProperties().get("enable_search")
            .convert(Boolean.class));
  }

  @Test
  void explicitDashScopeFlagWorksForCustomBaseUrl() throws Exception {
    DeepSeek proxied = new DeepSeek("https://dashscope-proxy.example.com", "qwen-plus", "test-key",
        false, 128, 0.6, 0.85, true, true);
    DeepSeek notDashScope = new DeepSeek("https://dashscope-proxy.example.com", "qwen-plus",
        "test-key", false, 128, 0.6, 0.85, true);

    Assertions.assertEquals(Boolean.TRUE,
        buildTextParams(proxied, true)._additionalBodyProperties().get("enable_search")
            .convert(Boolean.class));
    Assertions.assertFalse(buildTextParams(notDashScope, true)._additionalBodyProperties()
        .containsKey("enable_search"));
  }

  @Test
  void factoryDashScopeBranchUsesConfiguredBaseUrl() throws Exception {
    LLMFactory factory = new LLMFactory();
    factory.setDashScopeApiKey("test-key");
    factory.setDashScopeBaseUrl("https://dashscope-proxy.example.com/compatible-mode");
    try {
      LLM llm = LLMFactory.getLLM("dashscope-factory-custom-url-model", true);
      Assertions.assertInstanceOf(DeepSeek.class, llm);
      Assertions.assertEquals(Boolean.TRUE,
          buildTextParams((DeepSeek) llm, true)._additionalBodyProperties().get("enable_search")
              .convert(Boolean.class));
    } finally {
      factory.setDashScopeBaseUrl(LLMFactory.DEFAULT_DASHSCOPE_BASE_URL);
    }
  }

  @Test
  void factoryAiApiBranchUsesItsOwnAddressAndModelName() throws Exception {
    LLMFactory factory = new LLMFactory();
    factory.setAiApiNetworkKey("test-key");
    try {
      LLM llm = LLMFactory.getLLM("aiapi-glm-5.3-flash", true);

      Assertions.assertInstanceOf(DeepSeek.class, llm);
      Assertions.assertEquals("https://api.aiapi.network/v1",
          ReflectionTestUtils.getField(llm, "baseUrl"));
      ChatCompletionCreateParams params = buildTextParams((DeepSeek) llm, true);
      Assertions.assertEquals("glm-5.3-flash", params.model().asString());
      Assertions.assertFalse(params._additionalBodyProperties().containsKey("enable_search"));
    } finally {
      factory.setAiApiNetworkKey(null);
    }
  }

  @Test
  void functionParamsCarrySearchParameterAndKeepRouterTools() throws Exception {
    DeepSeek deepSeek = new DeepSeek("https://dashscope.aliyuncs.com/compatible-mode",
        "qwen-plus", "test-key", false, 128, 0.6, 0.85, true);
    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", "object");
    FunctionToolSpec toolSpec = new FunctionToolSpec("route_weather", "weather", schema);

    ChatCompletionCreateParams params = buildFunctionParams(deepSeek, List.of(toolSpec), true);

    Assertions.assertEquals(Boolean.TRUE,
        params._additionalBodyProperties().get("enable_search").convert(Boolean.class));
    Assertions.assertEquals(1, params.tools().orElseThrow().size());

    ChatCompletionCreateParams disabledParams =
        buildFunctionParams(deepSeek, List.of(toolSpec), false);
    Assertions.assertFalse(disabledParams._additionalBodyProperties().containsKey("enable_search"));
    Assertions.assertEquals(1, disabledParams.tools().orElseThrow().size());
  }

  @Test
  void customFactoryUsesConfiguredThinkingAndBudget() throws Exception {
    String baseUrl = "https://dashscope.aliyuncs.com/compatible-mode";
    LLM enabled = LLMFactory.getLLM("factory-enabled-model", baseUrl, "factory-test-key", true, 0);
    LLM disabled =
        LLMFactory.getLLM("factory-disabled-model", baseUrl, "factory-test-key", false, 8192);

    Assertions.assertInstanceOf(DeepSeek.class, enabled);
    Assertions.assertInstanceOf(DeepSeek.class, disabled);
    Assertions.assertNotSame(enabled, disabled);
    Assertions.assertSame(enabled,
        LLMFactory.getLLM("factory-enabled-model", baseUrl, "factory-test-key", true, 0));

    Map<String, JsonValue> enabledBody =
        buildTextParams((DeepSeek) enabled)._additionalBodyProperties();
    Assertions.assertEquals(Boolean.TRUE,
        enabledBody.get("enable_thinking").convert(Boolean.class));
    Assertions.assertEquals(0,
        enabledBody.get("thinking_budget").convert(Integer.class));

    Map<String, JsonValue> disabledBody =
        buildTextParams((DeepSeek) disabled)._additionalBodyProperties();
    Assertions.assertEquals(Boolean.FALSE,
        disabledBody.get("enable_thinking").convert(Boolean.class));
    Assertions.assertFalse(disabledBody.containsKey("thinking_budget"));
  }

  @Test
  void customFactoryUpdatesReasoningEffortAndRestoresProviderDefaultsWhenCleared()
      throws Exception {
    String model = "qwen4-max";
    String baseUrl = "https://dashscope.aliyuncs.com/compatible-mode";
    String apiKey = "reasoning-test-key";
    DeepSeek low = (DeepSeek) LLMFactory.getLLM(model, baseUrl, apiKey, true, 256, false, "low");
    DeepSeek high = (DeepSeek) LLMFactory.getLLM(model, baseUrl, apiKey, true, 256, false, "high");
    DeepSeek off = (DeepSeek) LLMFactory.getLLM(model, baseUrl, apiKey, false, 256, false, "high");
    DeepSeek cleared = (DeepSeek) LLMFactory.getLLM(model, baseUrl, apiKey, true, 256, false, null);

    Assertions.assertNotSame(low, high);
    Assertions.assertSame(high,
        LLMFactory.getLLM(model, baseUrl, apiKey, true, 256, false, "high"));
    Assertions.assertEquals(ReasoningEffort.LOW,
        buildTextParams(low).reasoningEffort().orElseThrow());
    ChatCompletionCreateParams highParams = buildFunctionParams(high, List.of(), false);
    Assertions.assertEquals(ReasoningEffort.HIGH, highParams.reasoningEffort().orElseThrow());
    Assertions.assertTrue(highParams.temperature().isEmpty());
    Assertions.assertTrue(highParams.topP().isEmpty());
    Assertions.assertFalse(highParams._additionalBodyProperties().containsKey("enable_thinking"));
    Assertions.assertFalse(highParams._additionalBodyProperties().containsKey("thinking_budget"));
    Assertions.assertEquals(ReasoningEffort.NONE,
        buildTextParams(off).reasoningEffort().orElseThrow());

    ChatCompletionCreateParams legacy = buildTextParams(cleared);
    Assertions.assertTrue(legacy.reasoningEffort().isEmpty());
    Assertions.assertTrue(legacy.temperature().isPresent());
    Assertions.assertTrue(legacy.topP().isPresent());
    Assertions.assertEquals(Boolean.TRUE,
        legacy._additionalBodyProperties().get("enable_thinking").convert(Boolean.class));
    Assertions.assertEquals(256,
        legacy._additionalBodyProperties().get("thinking_budget").convert(Integer.class));
  }

  @Test
  void standardReasoningEffortReplacesOfficialDeepSeekThinkingObject() throws Exception {
    DeepSeek model = (DeepSeek) LLMFactory.getLLM("deepseek-v4-pro",
        "https://api.deepseek.com", "reasoning-test-key", false, 256, false, "high");

    ChatCompletionCreateParams params = buildTextParams(model);
    Assertions.assertEquals(ReasoningEffort.NONE, params.reasoningEffort().orElseThrow());
    Assertions.assertFalse(params._additionalBodyProperties().containsKey("thinking"));
  }

  @Test
  void thinkingBudgetNormalizationUsesConfiguredRangeAndDefault() {
    Assertions.assertEquals(0, LLMFactory.normalizeThinkingBudget(0));
    Assertions.assertEquals(8192, LLMFactory.normalizeThinkingBudget(8192));
    Assertions.assertEquals(1024, LLMFactory.normalizeThinkingBudget(null));
    Assertions.assertEquals(1024, LLMFactory.normalizeThinkingBudget(-1));
    Assertions.assertEquals(1024, LLMFactory.normalizeThinkingBudget(8193));
  }

  private ChatCompletionCreateParams buildTextParams(DeepSeek deepSeek) throws Exception {
    return buildTextParams(deepSeek, false);
  }

  private ChatCompletionCreateParams buildTextParams(DeepSeek deepSeek, boolean search)
      throws Exception {
    Method method = DeepSeek.class.getDeclaredMethod("buildTextParams", List.class,
        boolean.class, boolean.class);
    method.setAccessible(true);
    return (ChatCompletionCreateParams) method.invoke(deepSeek, List.of(
        new ModelMessage(ModelMessageRole.USER.value(), "hello")), search, false);
  }

  private ChatCompletionCreateParams buildFunctionParams(DeepSeek deepSeek,
      List<FunctionToolSpec> toolSpecs, boolean search) throws Exception {
    Method method = DeepSeek.class.getDeclaredMethod("buildFunctionParams", List.class,
        List.class, boolean.class, boolean.class);
    method.setAccessible(true);
    return (ChatCompletionCreateParams) method.invoke(deepSeek,
        List.of(new ModelMessage(ModelMessageRole.USER.value(), "hello")), toolSpecs, search,
        false);
  }
}
