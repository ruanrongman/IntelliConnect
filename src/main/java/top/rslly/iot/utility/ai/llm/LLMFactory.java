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

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LLMFactory {

  public static final int DEFAULT_THINKING_BUDGET = 1024;
  public static final int MIN_THINKING_BUDGET = 0;
  public static final int MAX_THINKING_BUDGET = 8192;

  public static final String DEFAULT_DASHSCOPE_BASE_URL =
      "https://dashscope.aliyuncs.com/compatible-mode";

  private static String deepSeekApiKey;
  private static String siliconFlowApiKey;
  private static String uniApiKey;
  private static String aiApiNetworkKey;
  private static String dashScopeApiKey;
  private static String dashScopeBaseUrl = DEFAULT_DASHSCOPE_BASE_URL;
  private static String glmKey;
  private static String customLLMProviderUrl;
  private static String customKey;
  private static double temperature;
  private static double topP;
  private static Duration requestTimeout = DeepSeek.DEFAULT_REQUEST_TIMEOUT;
  private static final ConcurrentHashMap<String, LLM> LLM_CACHE = new ConcurrentHashMap<>();

  @Value("${ai.glm-key}")
  public void setGlmApiKey(String apiKey) {
    glmKey = apiKey;
  }

  @Value("${ai.deepSeek-key}")
  public void setDeepSeekApiKey(String apiKey) {
    deepSeekApiKey = apiKey;
  }

  @Value("${ai.siliconFlow-Key}")
  public void setSiliconFlowApiKey(String apiKey) {
    siliconFlowApiKey = apiKey;
  }

  @Value("${ai.uniApi-Key}")
  public void setUniApiKey(String apiKey) {
    uniApiKey = apiKey;
  }

  @Value("${ai.aiapi-network-key:}")
  public void setAiApiNetworkKey(String apiKey) {
    aiApiNetworkKey = apiKey;
  }

  @Value("${ai.dashscope-key}")
  public void setDashScopeApiKey(String apiKey) {
    dashScopeApiKey = apiKey;
  }

  @Value("${ai.dashscope-base-url:https://dashscope.aliyuncs.com/compatible-mode}")
  public void setDashScopeBaseUrl(String baseUrl) {
    if (baseUrl != null && !baseUrl.isBlank()) {
      dashScopeBaseUrl = baseUrl.trim();
    }
  }

  @Value("${ai.custom-key}")
  public void setCustomKey(String key) {
    customKey = key;
  }

  @Value("${ai.custom-llm-provider-url}")
  public void setCustomLLMProviderUrl(String url) {
    customLLMProviderUrl = url;
  }

  @Value("${ai.temperature:0.6}")
  public void setTemperature(double temperature) {
    LLMFactory.temperature = temperature;
  }

  @Value("${ai.top-p:0.85}")
  public void setTopP(double topP) {
    LLMFactory.topP = topP;
  }

  @Value("${ai.llm.request-timeout-seconds:600}")
  public void setRequestTimeoutSeconds(long seconds) {
    if (seconds <= 0) {
      throw new IllegalArgumentException("ai.llm.request-timeout-seconds must be positive");
    }
    requestTimeout = Duration.ofSeconds(seconds);
  }

  public static LLM getLLM(String llmName) {
    return getLLM(llmName, false);
  }

  public static LLM getLLM(String llmName, boolean webSearchEnabled) {
    if (llmName == null || llmName.trim().isEmpty()) {
      return cached("deepseek-default|" + deepSeekApiKey + "|" + webSearchEnabled,
          () -> new DeepSeek(null, "deepseek-chat", deepSeekApiKey, false, 128, 0.6, 0.85,
              webSearchEnabled, requestTimeout));
    }

    // 1. 规范化输入：只去除前后空格，保留原始大小写
    String trimmedLlmName = llmName.trim();
    // 创建一个全小写的版本，仅用于不区分大小写的匹配
    String lowerCaseLlmName = trimmedLlmName.toLowerCase();

    // 2. 处理特殊的 glm 供应商 (不区分大小写)
    if ("glm".equalsIgnoreCase(trimmedLlmName)) {
      return cached("glm|" + glmKey + "|" + webSearchEnabled,
          () -> new Glm(glmKey, webSearchEnabled));
    }

    // 3. 解析 "think" 模式 (不区分大小写)
    boolean enableThinking = false;
    boolean thinkMode = false;
    int thinkingBudget = DEFAULT_THINKING_BUDGET;
    String baseLlmName = trimmedLlmName; // 初始化为原始名称

    // 使用 (?i) 标志使正则表达式不区分大小写
    Pattern thinkPattern = Pattern.compile("(?i)-think-(\\d+)");
    Matcher matcher = thinkPattern.matcher(baseLlmName);
    if (matcher.find()) {
      enableThinking = true;
      thinkMode = true;
      thinkingBudget = Integer.parseInt(matcher.group(1));
      // 从原始名称中移除 "-think-数字" 部分
      baseLlmName = baseLlmName.substring(0, matcher.start());
    } else if (lowerCaseLlmName.contains("-think-no")) {
      thinkMode = true;
      baseLlmName = baseLlmName.substring(0, lowerCaseLlmName.indexOf("-think-no"));
    } else if (lowerCaseLlmName.contains("-think")) {
      // 如果只包含 "-think"
      enableThinking = true;
      thinkMode = true;
      int thinkIndex = lowerCaseLlmName.indexOf("-think");
      // 从原始名称中移除 "-think" 部分
      baseLlmName = baseLlmName.substring(0, thinkIndex);
    }

    // 去除可能产生的末尾连字符和空格
    baseLlmName = baseLlmName.trim();
    if (baseLlmName.endsWith("-")) {
      baseLlmName = baseLlmName.substring(0, baseLlmName.length() - 1);
    }
    final boolean finalEnableThinking = enableThinking;
    final int finalThinkingBudget = normalizeThinkingBudget(thinkingBudget);

    // 4. 根据前缀路由到不同供应商 (使用小写版本匹配，从原始版本提取)
    if (lowerCaseLlmName.startsWith("silicon-")) {
      String modelName = baseLlmName.substring("silicon-".length());
      return cached(cacheKey("https://api.siliconflow.cn", modelName, siliconFlowApiKey,
          finalEnableThinking, finalThinkingBudget, webSearchEnabled),
          () -> new DeepSeek("https://api.siliconflow.cn", modelName, siliconFlowApiKey,
              finalEnableThinking, finalThinkingBudget, temperature, topP, webSearchEnabled,
              requestTimeout));
    } else if (lowerCaseLlmName.startsWith("dashscope-")) {
      String modelName = baseLlmName.substring("dashscope-".length());
      return cached(cacheKey(dashScopeBaseUrl, modelName,
          dashScopeApiKey, finalEnableThinking, finalThinkingBudget, webSearchEnabled),
          () -> new DeepSeek(dashScopeBaseUrl, modelName,
              dashScopeApiKey, finalEnableThinking, finalThinkingBudget, temperature, topP,
              webSearchEnabled, true, requestTimeout));
    } else if (lowerCaseLlmName.startsWith("uniapi-")) {
      String modelName = baseLlmName.substring("uniapi-".length());
      return cached(cacheKey("https://hk.uniapi.io", modelName, uniApiKey, finalEnableThinking,
          finalThinkingBudget, webSearchEnabled),
          () -> new DeepSeek("https://hk.uniapi.io", modelName, uniApiKey,
              finalEnableThinking, finalThinkingBudget, temperature, topP, webSearchEnabled,
              requestTimeout));
    } else if (lowerCaseLlmName.startsWith("aiapi-")) {
      String modelName = baseLlmName.substring("aiapi-".length());
      return cached(cacheKey("https://api.aiapi.network", modelName, aiApiNetworkKey,
          finalEnableThinking, finalThinkingBudget, webSearchEnabled),
          () -> new DeepSeek("https://api.aiapi.network", modelName, aiApiNetworkKey,
              finalEnableThinking, finalThinkingBudget, temperature, topP, webSearchEnabled,
              requestTimeout));
    } else if (lowerCaseLlmName.startsWith("custom-")) {
      String modelName = baseLlmName.substring("custom-".length());
      return cached(cacheKey(customLLMProviderUrl, modelName, customKey, finalEnableThinking,
          finalThinkingBudget, webSearchEnabled),
          () -> new DeepSeek(customLLMProviderUrl, modelName, customKey,
              finalEnableThinking, finalThinkingBudget, temperature, topP, webSearchEnabled,
              requestTimeout));
    }

    // 6. 兜底策略：如果以上都不匹配，返回默认的 DeepSeek
    return cached("deepseek-default|" + deepSeekApiKey + "|" + webSearchEnabled,
        () -> new DeepSeek(null, "deepseek-chat", deepSeekApiKey, false, 128, 0.6, 0.85,
            webSearchEnabled, requestTimeout));
  }

  public static LLM getLLM(String llmName, String baseUrl, String apiKey) {
    return getLLM(llmName, baseUrl, apiKey, false, DEFAULT_THINKING_BUDGET, false);
  }

  public static LLM getLLM(String llmName, String baseUrl, String apiKey,
      boolean enableThinking, int thinkingBudget) {
    return getLLM(llmName, baseUrl, apiKey, enableThinking, thinkingBudget, false);
  }

  public static LLM getLLM(String llmName, String baseUrl, String apiKey,
      boolean enableThinking, int thinkingBudget, boolean webSearchEnabled) {
    return getLLM(llmName, baseUrl, apiKey, enableThinking, thinkingBudget, webSearchEnabled, null);
  }

  public static LLM getLLM(String llmName, String baseUrl, String apiKey,
      boolean enableThinking, int thinkingBudget, boolean webSearchEnabled,
      String reasoningEffort) {
    if (llmName == null || llmName.trim().isEmpty()) {
      return null;
    }
    int normalizedThinkingBudget = normalizeThinkingBudget(thinkingBudget);
    return cached(cacheKey(baseUrl, llmName, apiKey, enableThinking, normalizedThinkingBudget,
        webSearchEnabled, reasoningEffort),
        () -> new DeepSeek(baseUrl, llmName, apiKey, enableThinking,
            normalizedThinkingBudget, temperature, topP, webSearchEnabled, requestTimeout,
            reasoningEffort));
  }

  public static int normalizeThinkingBudget(Integer thinkingBudget) {
    if (thinkingBudget == null || thinkingBudget < MIN_THINKING_BUDGET
        || thinkingBudget > MAX_THINKING_BUDGET) {
      return DEFAULT_THINKING_BUDGET;
    }
    return thinkingBudget;
  }

  private static LLM cached(String cacheKey, Supplier<LLM> supplier) {
    return LLM_CACHE.computeIfAbsent(cacheKey + "|timeout=" + requestTimeout,
        ignored -> supplier.get());
  }

  private static String cacheKey(String baseUrl, String modelName, String apiKey,
      boolean enableThinking, int thinkingBudget, boolean webSearchEnabled) {
    return cacheKey(baseUrl, modelName, apiKey, enableThinking, thinkingBudget, webSearchEnabled,
        null);
  }

  private static String cacheKey(String baseUrl, String modelName, String apiKey,
      boolean enableThinking, int thinkingBudget, boolean webSearchEnabled,
      String reasoningEffort) {
    return String.join("|",
        baseUrl == null ? "" : baseUrl,
        modelName == null ? "" : modelName,
        apiKey == null ? "" : apiKey,
        Boolean.toString(enableThinking),
        Integer.toString(thinkingBudget),
        Boolean.toString(webSearchEnabled),
        reasoningEffort == null ? "" : reasoningEffort);
  }
}
