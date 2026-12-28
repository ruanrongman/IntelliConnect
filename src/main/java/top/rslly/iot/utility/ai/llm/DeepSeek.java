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

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.JsonValue;
import com.openai.models.ReasoningEffort;
import com.openai.core.http.StreamResponse;
import com.openai.models.FunctionDefinition;
import com.openai.models.FunctionParameters;
import com.openai.models.chat.completions.ChatCompletion;
import com.openai.models.chat.completions.ChatCompletionAssistantMessageParam;
import com.openai.models.chat.completions.ChatCompletionChunk;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import com.openai.models.chat.completions.ChatCompletionStreamOptions;
import com.openai.models.chat.completions.ChatCompletionFunctionTool;
import com.openai.models.chat.completions.ChatCompletionMessageParam;
import com.openai.models.chat.completions.ChatCompletionMessageFunctionToolCall;
import com.openai.models.chat.completions.ChatCompletionMessageToolCall;
import com.openai.models.chat.completions.ChatCompletionSystemMessageParam;
import com.openai.models.chat.completions.ChatCompletionTool;
import com.openai.models.chat.completions.ChatCompletionToolChoiceOption;
import com.openai.models.chat.completions.ChatCompletionToolMessageParam;
import com.openai.models.chat.completions.ChatCompletionUserMessageParam;
import com.openai.models.chat.completions.ChatCompletionContentPart;
import com.openai.models.chat.completions.ChatCompletionContentPartImage;
import com.openai.models.chat.completions.ChatCompletionContentPartText;
import com.openai.models.completions.CompletionUsage;
import com.openai.models.models.Model;
import com.openai.models.models.ModelListPage;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Request;
import okhttp3.sse.EventSource;
import okhttp3.sse.EventSourceListener;
import top.rslly.iot.utility.ai.ModelMessage;
import top.rslly.iot.utility.ai.ModelMessageRole;
import top.rslly.iot.utility.ai.llm.usage.LlmUsage;
import top.rslly.iot.utility.ai.llm.usage.LlmUsageTracker;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

@Slf4j
public class DeepSeek implements LLM {
  public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(600);
  private static final String DEFAULT_URL = "https://api.deepseek.com";
  private static final String DEFAULT_MODEL = "deepseek-chat";
  private static final String FALLBACK_MESSAGE =
      "抱歉，当前服务器繁忙";
  private static final String DONE_SIGNAL = "[DONE]";
  private static final ExecutorService STREAM_EXECUTOR =
      Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("deepseek-stream-", 0).factory());

  private final OpenAIClient client;
  private final String baseUrl;
  private final String model;
  private final boolean enableThinking;
  private final int thinkingBudget;
  private final ReasoningEffort reasoningEffort;
  private final double temperature;
  private final double topP;
  private final boolean webSearchEnabled;
  private final boolean dashscopeCompatible;
  private final String providerLabel;
  private final PromptTokenBudget promptTokenBudget = new PromptTokenBudget();

  public DeepSeek(String apiKey) {
    this(DEFAULT_URL, DEFAULT_MODEL, apiKey);
  }

  public DeepSeek(String url, String model, String apiKey) {
    this(url, model, apiKey, false, 128, 0.6, 0.85, false);
  }

  public DeepSeek(String url, String model, String apiKey, boolean enableThinking,
      int thinkingBudget) {
    this(url, model, apiKey, enableThinking, thinkingBudget, 0.6, 0.85, false);
  }

  public DeepSeek(String url, String model, String apiKey, boolean enableThinking,
      int thinkingBudget, double temperature, double topP) {
    this(url, model, apiKey, enableThinking, thinkingBudget, temperature, topP, false);
  }

  public DeepSeek(String url, String model, String apiKey, boolean enableThinking,
      int thinkingBudget, double temperature, double topP, boolean webSearchEnabled) {
    this(url, model, apiKey, enableThinking, thinkingBudget, temperature, topP, webSearchEnabled,
        isDashScopeHost(url));
  }

  public DeepSeek(String url, String model, String apiKey, boolean enableThinking,
      int thinkingBudget, double temperature, double topP, boolean webSearchEnabled,
      boolean dashscopeCompatible) {
    this(url, model, apiKey, enableThinking, thinkingBudget, temperature, topP, webSearchEnabled,
        dashscopeCompatible, DEFAULT_REQUEST_TIMEOUT);
  }

  public DeepSeek(String url, String model, String apiKey, boolean enableThinking,
      int thinkingBudget, double temperature, double topP, boolean webSearchEnabled,
      Duration requestTimeout) {
    this(url, model, apiKey, enableThinking, thinkingBudget, temperature, topP, webSearchEnabled,
        isDashScopeHost(url), requestTimeout);
  }

  public DeepSeek(String url, String model, String apiKey, boolean enableThinking,
      int thinkingBudget, double temperature, double topP, boolean webSearchEnabled,
      boolean dashscopeCompatible, Duration requestTimeout) {
    this(url, model, apiKey, enableThinking, thinkingBudget, temperature, topP, webSearchEnabled,
        dashscopeCompatible, requestTimeout, null);
  }

  DeepSeek(String url, String model, String apiKey, boolean enableThinking,
      int thinkingBudget, double temperature, double topP, boolean webSearchEnabled,
      Duration requestTimeout, String reasoningEffort) {
    this(url, model, apiKey, enableThinking, thinkingBudget, temperature, topP, webSearchEnabled,
        isDashScopeHost(url), requestTimeout, reasoningEffort);
  }

  private DeepSeek(String url, String model, String apiKey, boolean enableThinking,
      int thinkingBudget, double temperature, double topP, boolean webSearchEnabled,
      boolean dashscopeCompatible, Duration requestTimeout, String reasoningEffort) {
    if (requestTimeout == null || requestTimeout.isZero() || requestTimeout.isNegative()) {
      throw new IllegalArgumentException("Model request timeout must be positive");
    }
    this.baseUrl = normalizeBaseUrl(url);
    this.model = model;
    this.enableThinking = enableThinking;
    this.thinkingBudget = thinkingBudget;
    this.reasoningEffort = reasoningEffort == null ? null
        : enableThinking ? ReasoningEffort.of(reasoningEffort) : ReasoningEffort.NONE;
    this.temperature = temperature;
    this.topP = topP;
    this.webSearchEnabled = webSearchEnabled;
    this.dashscopeCompatible = dashscopeCompatible;
    this.providerLabel = hostOf(this.baseUrl);
    this.client = OpenAIOkHttpClient.builder()
        .apiKey(apiKey)
        .baseUrl(this.baseUrl)
        .timeout(requestTimeout)
        .maxRetries(3)
        .build();
  }

  @Override
  public JSONObject jsonChat(String content, List<ModelMessage> messages, boolean search) {
    UsageCall usageCall = beginUsage(messages, false);
    try {
      ChatCompletion completion =
          client.chat().completions().create(buildTextParams(messages, search, false));
      usageCall.finish(usageOf(completion));
      String response = extractText(completion);
      log.debug("model output:{} ", response);
      return LlmJsonResponseParser.parse(response);
    } catch (Exception e) {
      usageCall.finish(null);
      log.error("model error", e);
      JSONObject action = new JSONObject();
      JSONObject answer = new JSONObject();
      answer.put("answer", FALLBACK_MESSAGE);
      action.put("action", answer);
      return action;
    }
  }

  @Override
  public String commonChat(String content, List<ModelMessage> messages, boolean search) {
    UsageCall usageCall = beginUsage(messages, false);
    try {
      ChatCompletion completion =
          client.chat().completions().create(buildTextParams(messages, search, false));
      usageCall.finish(usageOf(completion));
      String response = extractText(completion);
      log.debug("model output:{} ", response);
      return response;
    } catch (Exception e) {
      usageCall.finish(null);
      log.error("model error", e);
      return FALLBACK_MESSAGE;
    }
  }

  @Override
  public boolean supportsFunctionCalling() {
    return true;
  }

  @Override
  public FunctionResult functionChat(String content, List<ModelMessage> messages,
      List<FunctionToolSpec> toolSpecs, boolean search) {
    UsageCall usageCall = beginUsage(messages, toolSpecs, false);
    try {
      ChatCompletion completion = client.chat().completions()
          .create(buildFunctionParams(messages, toolSpecs, search, false));
      usageCall.finish(usageOf(completion));
      return toFunctionResult(completion);
    } catch (Exception e) {
      usageCall.finish(null);
      log.error("function calling error", e);
      return FunctionResult.error(FALLBACK_MESSAGE);
    }
  }

  @Override
  public void streamFunctionChat(String content, List<ModelMessage> messages,
      List<FunctionToolSpec> toolSpecs, boolean search, FunctionStreamHandler handler) {
    if (handler == null) {
      return;
    }
    handler.onOpen();
    UsageCall usageCall = beginUsage(messages, toolSpecs, true);
    STREAM_EXECUTOR.execute(() -> {
      StringBuilder replyBuilder = new StringBuilder();
      AtomicReference<CompletionUsage> streamUsage = new AtomicReference<>();
      StringBuilder reasoningBuilder = new StringBuilder();
      Map<Long, PartialToolCall> partialToolCalls = new LinkedHashMap<>();
      try (StreamResponse<ChatCompletionChunk> streamResponse =
          client.chat().completions()
              .createStreaming(buildFunctionParams(messages, toolSpecs, search, true))) {
        var iterator = streamResponse.stream().iterator();
        while (iterator.hasNext()) {
          ChatCompletionChunk chunk = iterator.next();
          captureUsage(chunk, streamUsage);
          for (ChatCompletionChunk.Choice choice : chunk.choices()) {
            ChatCompletionChunk.Choice.Delta delta = choice.delta();
            delta.content().filter(text -> !text.isEmpty()).ifPresent(text -> {
              replyBuilder.append(text);
              handler.onTextDelta(text);
            });
            String reasoning = toReasoningContent(
                delta._additionalProperties().get("reasoning_content"));
            if (reasoning != null && !reasoning.isEmpty()) {
              reasoningBuilder.append(reasoning);
              handler.onReasoningDelta(reasoning);
            }
            delta.toolCalls()
                .ifPresent(toolCalls -> mergePartialToolCalls(partialToolCalls, toolCalls));
          }
        }
        usageCall.finish(LlmUsage.fromOpenAi(streamUsage.get()));
        if (!partialToolCalls.isEmpty()) {
          PartialToolCall toolCall = partialToolCalls.values().iterator().next();
          handler.onToolCall(toolCall.id, toolCall.functionName.toString(),
              toolCall.arguments.toString(), reasoningBuilder.toString());
        } else {
          handler.onDirectReplyComplete(replyBuilder.toString());
        }
      } catch (Exception e) {
        usageCall.finish(LlmUsage.fromOpenAi(streamUsage.get()));
        log.error("stream function calling error", e);
        handler.onFailure(e);
      }
    });
  }

  @Override
  public void streamJsonChat(String content, List<ModelMessage> messages, boolean search,
      EventSourceListener listener) {
    LegacyEventSource eventSource = new LegacyEventSource(baseUrl + "/chat/completions");
    listener.onOpen(eventSource, null);
    UsageCall usageCall = beginUsage(messages, true);
    STREAM_EXECUTOR.execute(() -> {
      AtomicReference<CompletionUsage> streamUsage = new AtomicReference<>();
      try {
        ChatCompletionCreateParams params = buildTextParams(messages, search, true);
        try (StreamResponse<ChatCompletionChunk> streamResponse =
            client.chat().completions().createStreaming(params)) {
          eventSource.setStreamResponse(streamResponse);
          var iterator = streamResponse.stream().iterator();
          while (!eventSource.isCancelled() && iterator.hasNext()) {
            ChatCompletionChunk chunk = iterator.next();
            captureUsage(chunk, streamUsage);
            emitLegacyChunk(listener, eventSource, chunk);
          }
          // A cancelled stream gets no usage chunk; it is still recorded as a call.
          usageCall.finish(LlmUsage.fromOpenAi(streamUsage.get()));
          if (!eventSource.isCancelled()) {
            listener.onEvent(eventSource, null, null, DONE_SIGNAL);
          }
          listener.onClosed(eventSource);
        }
      } catch (Exception e) {
        usageCall.finish(LlmUsage.fromOpenAi(streamUsage.get()));
        if (eventSource.isCancelled()) {
          listener.onClosed(eventSource);
          return;
        }
        log.error("model error", e);
        listener.onFailure(eventSource, e, null);
      }
    });
  }

  @Override
  public String imageToWord(String question, String url) {
    UsageCall usageCall = beginUsage(null, false);
    try {
      ChatCompletionCreateParams params = applyModelDefaults(ChatCompletionCreateParams.builder()
          .model(model)
          .addMessage(ChatCompletionUserMessageParam.builder()
              .contentOfArrayOfContentParts(List.of(
                  ChatCompletionContentPart.ofText(ChatCompletionContentPartText.builder()
                      .text(question)
                      .type(JsonValue.from("text"))
                      .build()),
                  ChatCompletionContentPart.ofImageUrl(ChatCompletionContentPartImage.builder()
                      .type(JsonValue.from("image_url"))
                      .imageUrl(ChatCompletionContentPartImage.ImageUrl.builder()
                          .url(url)
                          .build())
                      .build())))
              .build()),
          false)
              .build();
      ChatCompletion completion = client.chat().completions().create(params);
      usageCall.finish(usageOf(completion));
      String response = extractText(completion);
      log.debug("model output:{} ", response);
      return response;
    } catch (Exception e) {
      usageCall.finish(null);
      log.error("model error", e);
      return FALLBACK_MESSAGE;
    }
  }

  @Override
  public List<String> modelList() {
    var modelListPage = this.client.models().list();

    log.debug("model list: {}", modelListPage);

    return modelListPage.data()
        .stream()
        .map(Model::id)
        .toList();
  }

  private ChatCompletionCreateParams buildTextParams(List<ModelMessage> messages, boolean search,
      boolean stream) {
    ChatCompletionCreateParams.Builder builder =
        applyModelDefaults(ChatCompletionCreateParams.builder()
            .model(model)
            .messages(toMessageParams(messages)), true);
    applySearch(builder, search);
    applyStreamUsage(builder, stream);
    return builder.build();
  }

  private ChatCompletionCreateParams buildFunctionParams(List<ModelMessage> messages,
      List<FunctionToolSpec> toolSpecs, boolean search, boolean stream) {
    ChatCompletionCreateParams.Builder builder = applyModelDefaults(
        ChatCompletionCreateParams.builder()
            .model(model)
            .messages(toMessageParams(messages)),
        true);
    applySearch(builder, search);
    applyStreamUsage(builder, stream);
    if (toolSpecs != null && !toolSpecs.isEmpty()) {
      builder.toolChoice(ChatCompletionToolChoiceOption.Auto.AUTO)
          .parallelToolCalls(false);
      for (FunctionToolSpec toolSpec : toolSpecs) {
        builder.addTool(buildFunctionTool(toolSpec));
      }
    }
    return builder
        .build();
  }

  private ChatCompletionCreateParams.Builder applyModelDefaults(
      ChatCompletionCreateParams.Builder builder, boolean applySamplingDefaults) {
    if (reasoningEffort != null) {
      return builder.reasoningEffort(reasoningEffort);
    }
    if (applySamplingDefaults) {
      builder.temperature(temperature).topP(topP);
    }
    if (enableThinking) {
      if (isOfficialDeepSeekProvider()) {
        builder.putAdditionalBodyProperty("thinking", thinkingMode("enabled"));
      } else {
        builder.putAdditionalBodyProperty("enable_thinking", JsonValue.from(true));
        builder.putAdditionalBodyProperty("thinking_budget", JsonValue.from(thinkingBudget));
      }
    } else if (isOfficialDeepSeekProvider()) {
      builder.putAdditionalBodyProperty("thinking", thinkingMode("disabled"));
    } else {
      builder.putAdditionalBodyProperty("enable_thinking", JsonValue.from(false));
    }
    return builder;
  }

  private void applySearch(ChatCompletionCreateParams.Builder builder, boolean search) {
    if (search && webSearchEnabled && isDashScopeProvider()) {
      builder.putAdditionalBodyProperty("enable_search", JsonValue.from(true));
    }
  }

  /** Asks the provider to append a final usage chunk (OpenAI {@code stream_options}). */
  private void applyStreamUsage(ChatCompletionCreateParams.Builder builder, boolean stream) {
    if (stream && LlmUsageTracker.streamIncludeUsage()) {
      builder.streamOptions(ChatCompletionStreamOptions.builder().includeUsage(true).build());
    }
  }

  @Override
  public long estimatePromptTokens(List<ModelMessage> messages, List<FunctionToolSpec> tools) {
    try {
      return promptTokenBudget.estimate(messages, tools);
    } catch (RuntimeException e) {
      log.debug("prompt usage estimate unavailable", e);
      return LLM.super.estimatePromptTokens(messages, tools);
    }
  }

  private UsageCall beginUsage(List<ModelMessage> messages, boolean stream) {
    return beginUsage(messages, null, stream);
  }

  private UsageCall beginUsage(List<ModelMessage> messages,
      List<FunctionToolSpec> toolSpecs, boolean stream) {
    PromptTokenBudget.Snapshot input = null;
    try {
      input = promptTokenBudget.capture(messages, toolSpecs);
    } catch (RuntimeException e) {
      log.debug("prompt usage snapshot unavailable", e);
    }
    return new UsageCall(LlmUsageTracker.begin(providerLabel, model, messages, toolSpecs, stream),
        input);
  }

  private final class UsageCall {
    private final LlmUsageTracker.Call tracking;
    private final PromptTokenBudget.Snapshot input;
    private final AtomicBoolean finished = new AtomicBoolean();

    private UsageCall(LlmUsageTracker.Call tracking, PromptTokenBudget.Snapshot input) {
      this.tracking = tracking;
      this.input = input;
    }

    private void finish(LlmUsage usage) {
      if (!finished.compareAndSet(false, true)) {
        return;
      }
      try {
        promptTokenBudget.record(input, usage);
      } catch (RuntimeException e) {
        log.debug("prompt usage feedback failed", e);
      }
      tracking.finish(usage);
    }
  }

  private static LlmUsage usageOf(ChatCompletion completion) {
    try {
      return LlmUsage.fromOpenAi(completion.usage().orElse(null));
    } catch (RuntimeException e) {
      log.debug("unable to read model usage", e);
      return null;
    }
  }

  private static void captureUsage(ChatCompletionChunk chunk,
      AtomicReference<CompletionUsage> streamUsage) {
    try {
      chunk.usage().ifPresent(streamUsage::set);
    } catch (RuntimeException e) {
      log.debug("unable to read stream usage", e);
    }
  }

  private static String hostOf(String url) {
    try {
      String host = URI.create(url).getHost();
      return host == null ? url : host.toLowerCase(Locale.ROOT);
    } catch (IllegalArgumentException e) {
      return url;
    }
  }

  private boolean isDashScopeProvider() {
    return dashscopeCompatible;
  }

  /**
   * Detects DashScope-compatible hosts, including regional endpoints such as
   * {@code dashscope-intl.aliyuncs.com}. Custom proxy domains cannot be detected here; callers that
   * know the backend is DashScope should pass the explicit flag instead.
   */
  private static boolean isDashScopeHost(String url) {
    try {
      String host = URI.create(url).getHost();
      if (host == null) {
        return false;
      }
      String normalizedHost = host.toLowerCase(Locale.ROOT);
      return "dashscope.aliyuncs.com".equals(normalizedHost)
          || normalizedHost.endsWith(".maas.aliyuncs.com")
          || (normalizedHost.startsWith("dashscope") && normalizedHost.endsWith(".aliyuncs.com"));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private boolean isOfficialDeepSeekProvider() {
    try {
      String host = URI.create(baseUrl).getHost();
      return "api.deepseek.com".equals(host == null ? "" : host.toLowerCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  private JsonValue thinkingMode(String type) {
    return JsonValue.from(Map.of("type", type));
  }


  private List<ChatCompletionMessageParam> toMessageParams(List<ModelMessage> messages) {
    List<ChatCompletionMessageParam> messageList = new ArrayList<>();
    for (ModelMessage message : messages) {
      if (message == null || message.getRole() == null || message.getContent() == null) {
        continue;
      }
      String role = message.getRole();
      Object rawContent = message.getContent();
      if (ModelMessageRole.SYSTEM.value().equals(role)) {
        messageList.add(ChatCompletionMessageParam.ofSystem(
            ChatCompletionSystemMessageParam.builder().content(rawContent.toString()).build()));
      } else if (ModelMessageRole.USER.value().equals(role)) {
        messageList.add(ChatCompletionMessageParam.ofUser(
            ChatCompletionUserMessageParam.builder().content(rawContent.toString()).build()));
      } else if (ModelMessageRole.ASSISTANT.value().equals(role)) {
        messageList.add(toAssistantMessageParam(rawContent));
      } else if (ModelMessageRole.TOOL.value().equals(role)
          && rawContent instanceof FunctionToolResultMessage toolResult) {
        messageList.add(ChatCompletionMessageParam.ofTool(
            ChatCompletionToolMessageParam.builder()
                .toolCallId(toolResult.toolCallId())
                .content(toolResult.content() == null ? "" : toolResult.content())
                .build()));
      }
    }
    return messageList;
  }

  private ChatCompletionMessageParam toAssistantMessageParam(Object rawContent) {
    if (rawContent instanceof FunctionToolCallMessage toolCall) {
      ChatCompletionAssistantMessageParam.Builder builder =
          ChatCompletionAssistantMessageParam.builder()
              .addToolCall(ChatCompletionMessageFunctionToolCall.builder()
                  .id(toolCall.toolCallId())
                  .function(ChatCompletionMessageFunctionToolCall.Function.builder()
                      .name(toolCall.functionName())
                      .arguments(toolCall.arguments() == null ? "" : toolCall.arguments())
                      .build())
                  .build());
      if (toolCall.content() != null && !toolCall.content().isBlank()) {
        builder.content(toolCall.content());
      }
      if (toolCall.reasoningContent() != null && !toolCall.reasoningContent().isBlank()) {
        builder.putAdditionalProperty("reasoning_content",
            JsonValue.from(toolCall.reasoningContent()));
      }
      return ChatCompletionMessageParam.ofAssistant(builder.build());
    }
    return ChatCompletionMessageParam.ofAssistant(
        ChatCompletionAssistantMessageParam.builder().content(rawContent.toString()).build());
  }

  private String extractText(ChatCompletion completion) {
    return completion.choices().stream()
        .findFirst()
        .map(choice -> {
          if (enableThinking) {
            String reasoning = toReasoningContent(choice.message()._additionalProperties()
                .get("reasoning_content"));
            if (reasoning != null) {
              log.info("model reasoningContent:{}", reasoning);
            }
          }
          return choice.message().content().orElse("");
        })
        .orElse("");
  }

  private FunctionResult toFunctionResult(ChatCompletion completion) {
    return completion.choices().stream()
        .findFirst()
        .map(choice -> {
          String reasoningContent = toReasoningContent(choice.message()._additionalProperties()
              .get("reasoning_content"));
          var toolCalls = choice.message().toolCalls().orElse(List.of());
          if (!toolCalls.isEmpty()) {
            return toToolCallResult(toolCalls.get(0), choice.message().content().orElse(""),
                reasoningContent);
          }
          return FunctionResult.directReply(choice.message().content().orElse(""));
        })
        .orElse(FunctionResult.error(FALLBACK_MESSAGE));
  }

  private FunctionResult toToolCallResult(ChatCompletionMessageToolCall toolCall,
      String content, String reasoningContent) {
    if (toolCall == null || !toolCall.isFunction()) {
      return FunctionResult.error(FALLBACK_MESSAGE);
    }
    var functionToolCall = toolCall.asFunction();
    return FunctionResult.toolCall(functionToolCall.id(), functionToolCall.function().name(),
        functionToolCall.function().arguments(), content, reasoningContent);
  }

  private void appendReasoningContent(StringBuilder builder, JsonValue reasoningValue) {
    String reasoning = toReasoningContent(reasoningValue);
    if (reasoning != null && !reasoning.isEmpty()) {
      builder.append(reasoning);
    }
  }

  private String toReasoningContent(JsonValue reasoningValue) {
    if (reasoningValue == null) {
      return null;
    }
    try {
      return reasoningValue.convert(String.class);
    } catch (Exception e) {
      log.debug("Cannot parse reasoning_content", e);
      return null;
    }
  }

  private ChatCompletionTool buildFunctionTool(FunctionToolSpec toolSpec) {
    Map<String, Object> parameters =
        toolSpec.parameters() == null || toolSpec.parameters().isEmpty()
            ? FunctionToolSpec.defaultStringArgsSchema()
            : toolSpec.parameters();
    return ChatCompletionTool.ofFunction(ChatCompletionFunctionTool.builder()
        .type(JsonValue.from("function"))
        .function(FunctionDefinition.builder()
            .name(toolSpec.name())
            .description(toolSpec.description())
            .parameters(FunctionParameters.builder()
                .putAllAdditionalProperties(toJsonValueMap(parameters))
                .build())
            .strict(toolSpec.strict())
            .build())
        .build());
  }

  private Map<String, JsonValue> toJsonValueMap(Map<String, Object> source) {
    Map<String, JsonValue> target = new LinkedHashMap<>();
    source.forEach((key, value) -> target.put(key, JsonValue.from(value)));
    return target;
  }

  private void mergePartialToolCalls(Map<Long, PartialToolCall> partialToolCalls,
      List<ChatCompletionChunk.Choice.Delta.ToolCall> toolCalls) {
    for (ChatCompletionChunk.Choice.Delta.ToolCall toolCall : toolCalls) {
      long index = toolCall.index();
      PartialToolCall partialToolCall =
          partialToolCalls.computeIfAbsent(index, ignored -> new PartialToolCall());
      toolCall.id().ifPresent(id -> partialToolCall.id = id);
      toolCall.function().ifPresent(function -> {
        function.name().ifPresent(partialToolCall.functionName::append);
        function.arguments().ifPresent(partialToolCall.arguments::append);
      });
    }
  }

  private void emitLegacyChunk(EventSourceListener listener, LegacyEventSource eventSource,
      ChatCompletionChunk chunk) {
    for (ChatCompletionChunk.Choice choice : chunk.choices()) {
      ChatCompletionChunk.Choice.Delta delta = choice.delta();
      String content = delta.content().orElse(null);
      String reasoning = toReasoningContent(
          delta._additionalProperties().get("reasoning_content"));
      if ((content == null || content.isEmpty()) && (reasoning == null || reasoning.isEmpty())) {
        continue;
      }
      listener.onEvent(eventSource, null, null, toLegacyChunk(content, reasoning));
    }
  }

  private String toLegacyChunk(String content, String reasoning) {
    JSONObject root = new JSONObject();
    JSONArray choices = new JSONArray();
    JSONObject choice = new JSONObject();
    JSONObject delta = new JSONObject();
    if (content != null) {
      delta.put("content", content);
    }
    if (reasoning != null) {
      delta.put("reasoning_content", reasoning);
    }
    choice.put("delta", delta);
    choices.add(choice);
    root.put("choices", choices);
    return root.toJSONString();
  }

  private static String normalizeBaseUrl(String url) {
    String normalized = url == null || url.isBlank() ? DEFAULT_URL : url.trim();
    if (normalized.endsWith("/")) {
      normalized = normalized.substring(0, normalized.length() - 1);
    }
    if (normalized.endsWith("/v1") || normalized.endsWith("/beta")) {
      return normalized;
    }
    return normalized + "/v1";
  }

  private static final class LegacyEventSource implements EventSource {
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicReference<AutoCloseable> streamResponse = new AtomicReference<>();
    private final Request request;

    private LegacyEventSource(String url) {
      this.request = new Request.Builder().url(url).build();
    }

    @Override
    public Request request() {
      return request;
    }

    @Override
    public void cancel() {
      cancelled.set(true);
      AutoCloseable response = streamResponse.getAndSet(null);
      if (response != null) {
        try {
          response.close();
        } catch (Exception ignored) {
          // Ignore close failures during listener-driven cancellation.
        }
      }
    }

    private boolean isCancelled() {
      return cancelled.get();
    }

    private void setStreamResponse(AutoCloseable response) {
      if (cancelled.get()) {
        try {
          response.close();
        } catch (Exception ignored) {
          // Ignore close failures during a race with cancellation.
        }
        return;
      }
      streamResponse.set(response);
    }
  }

  private static final class PartialToolCall {
    private String id = "";
    private final StringBuilder functionName = new StringBuilder();
    private final StringBuilder arguments = new StringBuilder();
  }
}
