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
package top.rslly.iot.controllers;

import io.swagger.v3.oas.annotations.Operation;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import top.rslly.iot.dao.UserConfigRepository;
import top.rslly.iot.param.request.*;
import top.rslly.iot.services.*;
import top.rslly.iot.services.agent.*;
import top.rslly.iot.services.iot.AlarmEventServiceImpl;
import top.rslly.iot.services.iot.HardWareServiceImpl;
import top.rslly.iot.services.iot.OtaPassiveServiceImpl;
import top.rslly.iot.services.iot.OtaServiceImpl;
import top.rslly.iot.services.knowledgeGraphic.KnowledgeGraphicService;
import top.rslly.iot.services.storage.DataServiceImpl;
import top.rslly.iot.services.storage.EventStorageServiceImpl;
import top.rslly.iot.services.thingsModel.ProductDeviceServiceImpl;
import top.rslly.iot.utility.ai.tools.KnowledgeGraphicTool;
import top.rslly.iot.utility.RuntimeMessage;
import top.rslly.iot.utility.SseEmitterUtil;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

@RestController
@RequestMapping(value = "/api/v2")
@Validated
public class Tool {
  @Autowired
  private DataServiceImpl dataService;
  @Autowired
  private EventStorageServiceImpl eventStorageService;
  @Autowired
  private ProductDeviceServiceImpl productDeviceService;
  @Autowired
  private HardWareServiceImpl hardWareService;
  @Autowired
  private OtaServiceImpl otaService;
  @Autowired
  private AiServiceImpl aiService;
  @Autowired
  private AlarmEventServiceImpl alarmEventService;
  @Autowired
  private SafetyServiceImpl safetyService;
  @Autowired
  private OtaPassiveServiceImpl otaPassiveService;
  @Autowired
  private OtaXiaozhiServiceImpl otaXiaozhiService;
  @Autowired
  private OtaXiaozhiImportService otaXiaozhiImportService;
  @Autowired
  private KnowledgeChatServiceImpl knowledgeChatService;
  @Autowired
  private OtaXiaozhiPassiveServiceImpl otaXiaozhiPassiveService;
  @Autowired
  private ProductToolsBanServiceImpl productToolsBanService;
  @Autowired
  private AgentLongMemoryServiceImpl agentLongMemoryService;
  @Autowired
  private ProductVoiceDiyServiceImpl productVoiceDiyService;
  @Autowired
  private ProductKnowledgeGraphicPromptServiceImpl productKnowledgeGraphicPromptService;
  @Autowired
  private AgentMemoryServiceImpl agentMemoryService;
  @Autowired
  private HistoryMessageEntityServiceImpl historyMessageEntityService;
  @Autowired
  private LlmProviderInformationServiceImpl llmProviderInformationService;
  @Autowired
  private ProductLlmModelServiceImpl productLlmModelService;
  @Autowired
  private KnowledgeGraphicService knowledgeGraphicService;
  @Autowired
  private KnowledgeGraphicTool knowledgeGraphicTool;
  @Autowired
  private LlmTurnUsageService llmTurnUsageService;
  @Autowired
  private ProductSkillsServiceImpl productSkillsService;
  @Autowired
  private UserConfigServiceImpl userConfigService;
  @Autowired
  private TimeScheduleService timeScheduleService;
  @Autowired
  private ProductAsrServiceImpl productAsrService;

  @Operation(summary = "用于获取平台运行环境信息", description = "单位为百分比")
  @RequestMapping(value = "/machineMessage", method = RequestMethod.GET)
  public JsonResult<?> machineMessage() {
    return ResultTool.success(RuntimeMessage.getMessage());
  }

  @Operation(summary = "用于获取连接的设备数量", description = "仅包含当前用户绑定的设备")
  @RequestMapping(value = "/getConnectedNum", method = RequestMethod.GET)
  public JsonResult<?> getConnectedNum(@RequestHeader("Authorization") String header) {
    return ResultTool.success(productDeviceService.getProductDeviceConnectedNum(header));
  }

  @Operation(summary = "设备属性或服务控制api接口", description = "注意传入参数为ControlParam,属性或服务设置重复时候取第一个")
  @RequestMapping(value = "/control", method = RequestMethod.POST)
  public JsonResult<?> control(@Valid @RequestBody ControlParam controlParam,
      @RequestHeader("Authorization") String header) throws MqttException {

    return hardWareService.control(controlParam, header);
  }

  @Operation(summary = "用于获取物联网一段时间的设备数据", description = "时间参数请使用两个毫秒时间戳")
  @RequestMapping(value = "/readData", method = RequestMethod.POST)
  public JsonResult<?> readData(@Valid @RequestBody ReadData readData,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeDevice(header, readData.getName()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return dataService.findAllByTimeBetweenAndDeviceNameAndJsonKey(readData.getTime1(),
        readData.getTime2(),
        readData.getName(), readData.getJsonKey());
  }

  @Operation(summary = "用于获取物联网一段时间的设备事件数据", description = "时间参数请使用两个毫秒时间戳")
  @RequestMapping(value = "/readEvent", method = RequestMethod.POST)
  public JsonResult<?> readEvent(@Valid @RequestBody ReadData readData,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeDevice(header, readData.getName()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return eventStorageService.findAllByTimeBetweenAndDeviceNameAndJsonKey(readData.getTime1(),
        readData.getTime2(),
        readData.getName(), readData.getJsonKey());
  }

  @Operation(summary = "获取属性实时数据", description = "高性能接口(带redis缓存)")
  @RequestMapping(value = "/metaData", method = RequestMethod.POST)
  public JsonResult<?> metaData(@Valid @RequestBody MetaData metaData,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeDevice(header, metaData.getDeviceId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return dataService.metaData(metaData.getDeviceId(), metaData.getJsonKey());
  }

  @Operation(summary = "使用大模型控制设备", description = "响应速度取决于大模型速度")
  @RequestMapping(value = "/aiControl", method = RequestMethod.POST)
  public JsonResult<?> aiControl(@Valid @RequestBody AiControl aiControl,
      @RequestHeader("Authorization") String header) {
    return aiService.getAiResponse(aiControl, header);
  }

  @Operation(summary = "使用大模型控制设备(文字流式)", description = "响应速度取决于大模型速度")
  @RequestMapping(value = "/aiControl/stream", method = RequestMethod.POST,
      consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
      produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public ResponseEntity<SseEmitter> aiControlStream(
      @RequestParam("productId") int productId,
      @RequestParam("streamId") @NotBlank(message = "streamId 不能为空") String streamId,
      @RequestParam("content") @NotBlank(message = "content 不能为空") String content,
      @RequestParam(value = "chatId", required = false)
      @Size(max = 255, message = "chatId 长度不能超过 255") String chatId,
      @RequestPart(value = "file", required = false) MultipartFile[] multipartFiles,
      @RequestHeader("Authorization") String header) {
    AiControl aiControl = new AiControl();
    aiControl.setProductId(productId);
    aiControl.setContent(content);
    aiControl.setChatId(chatId);
    return ResponseEntity.ok()
        .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
        .header("X-Accel-Buffering", "no")
        .contentType(MediaType.TEXT_EVENT_STREAM)
        .body(aiService.getAiResponseStream(aiControl, streamId, multipartFiles, header));
  }

  @Operation(summary = "停止大模型文字流式生成")
  @RequestMapping(value = "/aiControl/stream/stop", method = RequestMethod.POST)
  public JsonResult<?> stopAiControlStream(@RequestParam("productId") int productId,
      @RequestParam("streamId") @NotBlank(message = "streamId 不能为空") String streamId,
      @RequestHeader("Authorization") String header) {
    return aiService.stopAiResponseStream(productId, streamId, header);
  }

  @Operation(summary = "会话 token 用量", description = "汇总该会话所有已记录轮次的输入/缓存命中/输出 token")
  @RequestMapping(value = "/llm/usage/conversation", method = RequestMethod.GET)
  public JsonResult<?> conversationUsage(@RequestParam("productId") int productId,
      @RequestParam("chatId") @NotBlank(message = "chatId 不能为空") String chatId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return ResultTool.success(llmTurnUsageService.conversationTotal(productId, chatId));
  }

  @Operation(summary = "请求Agent")
  @RequestMapping(value = "/agent", method = RequestMethod.POST)
  public JsonResult<?> aiControl(@RequestBody OpenAIRequest openAIRequest,
      @RequestHeader("Authorization") String header) {
    int productId = (int) openAIRequest.getExtraParams().get("productId");
    String message = openAIRequest.getMessages().getLast().getContent();
    AiControl aiControl = new AiControl();
    aiControl.setProductId(productId);
    aiControl.setContent(message);
    return aiService.getAiResponse(aiControl, header);
  }

  @Operation(summary = "使用大模型控制设备(语音)", description = "响应速度取决于大模型速度")
  @RequestMapping(value = "/aiControl/audio", method = RequestMethod.POST)
  public JsonResult<?> aiControl(
      @RequestParam("productId") int productId,
      @RequestParam("tts") boolean tts,
      @RequestPart("file") @NotNull(message = "file 不能为空") MultipartFile multipartFile,
      @RequestHeader("Authorization") String header) {
    return aiService.getAiResponse(tts, false, productId, multipartFile, header);
  }

  // 流式 使用大模型控制设备(语音）
  @Operation(summary = "使用大模型控制设备(语音）", description = "响应速度取决于大模型速度")
  @RequestMapping(value = "/aiControl/audio/stream", method = RequestMethod.POST)
  public SseEmitter aiControlStream(
      @RequestParam("productId") int productId,
      @RequestPart("file") @NotNull(message = "file 不能为空") MultipartFile multipartFile,
      @RequestHeader("Authorization") String header) {
    aiService.getAiResponse(true, true, productId, multipartFile, header);
    return SseEmitterUtil.connect("chatProduct" + productId);
  }

  // 知识库
  @Operation(summary = "知识库", description = "获取产品的知识库")
  @RequestMapping(value = "/knowledgeChat", method = RequestMethod.GET)
  public JsonResult<?> getKnowledgeChat(@RequestHeader("Authorization") String header) {
    return knowledgeChatService.getKnowledgeChat(header);
  }

  @Operation(summary = "知识库", description = "搜索产品的知识库")
  @RequestMapping(value = "/knowledgeChatRecall", method = RequestMethod.POST)
  public JsonResult<?> searchKnowledgeChat(
      @Valid @RequestBody KnowledgeChatRecall knowledgeChatRecall,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, knowledgeChatRecall.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeChatService.searchByProductId(knowledgeChatRecall.getProductId(),
        knowledgeChatRecall.getQuery());
  }

  @Operation(summary = "知识库", description = "提交产品的知识库")
  @RequestMapping(value = "/knowledgeChat", method = RequestMethod.POST)
  public JsonResult<?> postKnowledgeChat(@RequestParam("productId") int productId,
      @RequestParam("filename") @NotBlank(message = "filename 不能为空")
      @Size(min = 1, max = 255, message = "fileName 长度必须在 1 到 255 之间") String fileName,
      @RequestParam("description") @NotBlank(message = "description 不能为空")
      @Size(max = 1024, message = "description 长度不能超过 1024") String description,
      @RequestPart("file") @NotNull(message = "file 不能为空") MultipartFile multipartFile,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeChatService.postKnowledgeChat(productId, fileName, description, multipartFile);
  }

  @Operation(summary = "知识库", description = "修改知识库描述")
  @RequestMapping(value = "/knowledgeChat", method = RequestMethod.PUT)
  public JsonResult<?> putKnowledgeChat(
      @Valid @RequestBody KnowledgeChatDescription knowledgeChatDescription,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeKnowledgeChat(header, knowledgeChatDescription.getId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeChatService.putKnowledgeChat(knowledgeChatDescription);
  }

  @RequestMapping(value = "/knowledgeChat", method = RequestMethod.DELETE)
  public JsonResult<?> deleteKnowledgeChat(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeKnowledgeChat(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeChatService.deleteKnowledgeChat(id);
  }

  @Operation(summary = "获取缓存音频文件(禁止调用)", description = "禁止调用")
  @RequestMapping(value = "/ai/tmp_voice/{name}", method = RequestMethod.GET)
  public void audioTmpGet(@PathVariable("name") @NotBlank(message = "name 不能为空")
  @Size(min = 1, max = 255, message = "name 长度必须在 1 到 255 之间") String name,
      HttpServletResponse response)
      throws IOException {
    aiService.audioTmpGet(name, response);
  }

  // ota list and delete
  @RequestMapping(value = "/micro/{name}", method = RequestMethod.GET)
  public void micro(@PathVariable("name") @NotBlank(message = "name 不能为空")
  @Size(min = 1, max = 255, message = "name 长度必须在 1 到 255 之间") String name,
      HttpServletResponse response)
      throws IOException {
    otaService.otaDevice(name, response);
  }

  @RequestMapping(value = "/otaUpload", method = RequestMethod.POST)
  public JsonResult<?> ota(@RequestParam("name") @NotBlank(message = "name 不能为空")
  @Size(min = 1, max = 255, message = "name 长度必须在 1 到 255 之间") String name,
      @RequestParam("productId") int productId,
      @RequestPart("file") @NotNull(message = "file 不能为空") MultipartFile multipartFile,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return otaService.uploadBin(name, productId, multipartFile);
  }

  @RequestMapping(value = "/otaList", method = RequestMethod.GET)
  public JsonResult<?> otaList(@RequestHeader("Authorization") String header) {
    return otaService.otaList(header);
  }

  @RequestMapping(value = "/otaDelete", method = RequestMethod.DELETE)
  public JsonResult<?> otaDelete(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeOta(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return otaService.deleteBin(id);
  }

  @RequestMapping(value = "/otaEnable", method = RequestMethod.POST)
  public JsonResult<?> otaEnable(@RequestParam("name") @NotBlank(message = "name 不能为空")
  @Size(min = 1, max = 255, message = "name 长度必须在 1 到 255 之间") String name,
      @RequestParam("deviceName") @NotBlank(message = "deviceName 不能为空")
      @Size(min = 1, max = 255, message = "deviceName 长度必须在 1 到 255 之间") String deviceName,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeOta(header, name, deviceName))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return otaService.otaEnable(name, deviceName);
  }

  @RequestMapping(value = "/otaPassive", method = RequestMethod.GET)
  public JsonResult<?> otaPassiveList(@RequestHeader("Authorization") String header) {
    return otaPassiveService.otaPassiveList(header);
  }

  @RequestMapping(value = "/otaPassive", method = RequestMethod.POST)
  public JsonResult<?> otaPassivePost(@Valid @RequestBody OtaPassive otaPassive,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeDevice(header, otaPassive.getDeviceName()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return otaPassiveService.otaPassivePost(otaPassive);
  }

  @RequestMapping(value = "/otaPassiveEnable", method = RequestMethod.GET)
  public JsonResult<?> otaPassiveEnable(
      @RequestParam("deviceName") @NotBlank(message = "deviceName 不能为空")
      @Size(min = 1, max = 255, message = "deviceName 长度必须在 1 到 255 之间") String deviceName) {
    return otaPassiveService.otaPassiveEnable(deviceName);
  }

  @RequestMapping(value = "/otaPassive", method = RequestMethod.DELETE)
  public JsonResult<?> otaPassiveDelete(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeOtaPassive(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return otaPassiveService.otaPassiveDelete(id);
  }

  @RequestMapping(value = "/alarmEvent", method = RequestMethod.GET)
  public JsonResult<?> alarmEvent(@RequestHeader("Authorization") String header,
      @RequestParam(value = "modelId", required = false) Integer modelId) {
    if (modelId != null) {
      try {
        if (!safetyService.controlAuthorizeModel(header, modelId))
          return ResultTool.fail(ResultCode.NO_PERMISSION);
      } catch (NullPointerException e) {
        return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
      }
      return alarmEventService.getAlarmEventByModelId(modelId);
    }
    return alarmEventService.getAlarmEvent(header);
  }

  @RequestMapping(value = "/alarmEvent", method = RequestMethod.POST)
  public JsonResult<?> postAlarmEvent(@Valid @RequestBody AlarmEvent alarmEvent,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeModel(header, alarmEvent.getModelId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return alarmEventService.postAlarmEvent(alarmEvent);
  }

  @RequestMapping(value = "/alarmEvent", method = RequestMethod.PUT)
  public JsonResult<?> putAlarmEvent(
      @Validated(UpdateGroup.class) @RequestBody AlarmEvent alarmEvent,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeAlarmEvent(header, alarmEvent.getId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
      if (!safetyService.controlAuthorizeModel(header, alarmEvent.getModelId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return alarmEventService.putAlarmEvent(alarmEvent);
  }

  // delete
  @RequestMapping(value = "/alarmEvent", method = RequestMethod.DELETE)
  public JsonResult<?> deleteAlarmEvent(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeAlarmEvent(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return alarmEventService.deleteAlarmEvent(id);
  }

  @RequestMapping(value = "/xiaozhi/otaManage", method = RequestMethod.GET)
  public JsonResult<?> xiaoZhiOtaList(@RequestHeader("Authorization") String header) {
    return otaXiaozhiService.otaList(header);
  }

  @Operation(summary = "分页查询小智设备")
  @RequestMapping(value = "/xiaozhi/otaManage/page", method = RequestMethod.GET)
  public JsonResult<?> xiaoZhiOtaPage(@RequestHeader("Authorization") String header,
      @RequestParam("pageNum") @Min(1) int pageNum,
      @RequestParam("pageSize") @Min(1) int pageSize,
      @RequestParam(value = "productId", required = false) @Min(1) Integer productId) {
    return otaXiaozhiService.otaPage(header, pageNum, pageSize, productId);
  }

  @Operation(summary = "查询小智设备 OTA 地址")
  @RequestMapping(value = "/xiaozhi/otaManage/config", method = RequestMethod.GET)
  public JsonResult<?> xiaoZhiOtaConfig() {
    return otaXiaozhiService.otaConfig();
  }

  @Operation(summary = "查询小智设备连接统计")
  @RequestMapping(value = "/xiaozhi/otaManage/stats", method = RequestMethod.GET)
  public JsonResult<?> xiaoZhiOtaStats(@RequestHeader("Authorization") String header) {
    return otaXiaozhiService.otaStats(header);
  }

  @RequestMapping(value = "/xiaozhi/otaManage", method = RequestMethod.POST)
  public JsonResult<?> xiaoZhiOtaBind(@Valid @RequestBody OtaXiaozhi otaXiaozhi,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, otaXiaozhi.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return otaXiaozhiService.bindDevice(otaXiaozhi, header);
  }

  @Operation(summary = "下载小智设备批量绑定模板")
  @RequestMapping(value = "/xiaozhi/otaManage/import/template", method = RequestMethod.GET)
  public ResponseEntity<byte[]> downloadXiaoZhiImportTemplate() throws IOException {
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
            .filename("小智设备批量绑定模板.xlsx", StandardCharsets.UTF_8).build().toString())
        .body(otaXiaozhiImportService.createTemplate());
  }

  @Operation(summary = "批量绑定小智设备")
  @RequestMapping(value = "/xiaozhi/otaManage/import", method = RequestMethod.POST,
      consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public JsonResult<?> importXiaoZhiDevices(
      @RequestPart(value = "file", required = false) MultipartFile file,
      @RequestHeader("Authorization") String header) {
    return otaXiaozhiImportService.importDevices(file, header);
  }

  @RequestMapping(value = "/xiaozhi/otaManage", method = RequestMethod.DELETE)
  public JsonResult<?> xiaoZhiOtaUnbind(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeOtaXiaoZhi(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return otaXiaozhiService.unbound(id);
  }

  @Operation(summary = "ota小智设备更新", description = "更新ota小智设备信息")
  @RequestMapping(value = "/xiaozhi/otaManage", method = RequestMethod.PUT)
  public JsonResult<?> xiaoZhiOtaUpdate(@RequestParam("id") int id,
      @RequestParam("nickName") @NotBlank(message = "nickName 不能为空")
      @Size(min = 1, max = 255, message = "nickName 长度必须在 1 到 255 之间") String nickName,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeOtaXiaoZhi(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return otaXiaozhiService.otaUpdate(id, nickName);
  }

  @RequestMapping(value = "/vision/explain", method = RequestMethod.POST)
  public String aiVision(@RequestParam("question") @NotBlank(message = "question 不能为空")
  @Size(min = 1, max = 2048, message = "question 长度必须在 1 到 2048 之间") String question,
      @RequestPart("file") @NotNull(message = "file 不能为空") MultipartFile imageFile) {
    return aiService.getAiVisionIntent(question, imageFile);
  }

  @Operation(summary = "mcp接入点url获取", description = "获取mcp接入点url")
  @RequestMapping(value = "/mcpEndpoint", method = RequestMethod.GET)
  public JsonResult<?> getMcpPointUrl(@RequestParam("productId") int productId,
      @RequestParam(value = "endpointIndex", required = false,
          defaultValue = "1") int endpointIndex,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return aiService.getMcpPointUrl(productId, endpointIndex);
  }

  @Operation(summary = "设置MCP端点兼容模式")
  @RequestMapping(value = "/mcpEndpoint/compatibility", method = RequestMethod.PUT)
  public JsonResult<?> updateMcpPointCompatibility(
      @Valid @RequestBody McpEndpointCompatibilityParam param,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, param.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return aiService.updateMcpPointCompatibility(param.getProductId(), param.getEndpointIndex(),
        param.getLegacyHandshakeEnabled());
  }

  @Operation(summary = "mcp接入点工具获取", description = "获取mcp接入点工具详情")
  @RequestMapping(value = "/mcpEndpoint/tools", method = RequestMethod.GET)
  public JsonResult<?> getMcpPointTools(@RequestParam("productId") int productId,
      @RequestParam(value = "endpointIndex", required = false,
          defaultValue = "1") int endpointIndex,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return aiService.getMcpPointTools(productId, endpointIndex);
  }

  @Operation(summary = "ota小智升级", description = "获取ota小智升级包详情")
  @RequestMapping(value = "/xiaozhi/otaPassive", method = RequestMethod.GET)
  public JsonResult<?> getXiaoZhiOtaPassive(@RequestHeader("Authorization") String header) {
    return otaXiaozhiPassiveService.otaXiaozhiPassiveList(header);
  }

  @Operation(summary = "ota小智升级", description = "选择ota小智升级包")
  @RequestMapping(value = "/xiaozhi/otaPassive", method = RequestMethod.POST)
  public JsonResult<?> postXiaoZhiOtaPassive(
      @Valid @RequestBody OtaXiaozhiPassive otaXiaozhiPassive,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, otaXiaozhiPassive.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return otaXiaozhiPassiveService.otaXiaozhiPassivePost(otaXiaozhiPassive);
  }

  @Operation(summary = "ota小智升级", description = "删除ota小智升级包")
  @RequestMapping(value = "/xiaozhi/otaPassive", method = RequestMethod.DELETE)
  public JsonResult<?> deleteXiaoZhiOtaPassive(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeXiaoZhiOtaPassive(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return otaXiaozhiPassiveService.otaXiaozhiPassiveDelete(id);
  }

  // 禁止内部工具productban
  @Operation(summary = "禁止内部工具", description = "禁止内部工具")
  @RequestMapping(value = "/productToolsBan", method = RequestMethod.GET)
  public JsonResult<?> getProductToolsBan(@RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productToolsBanService.getProductToolsBan(productId);
  }

  @Operation(summary = "查询工具是否被禁止", description = "查询当前产品的某个工具是否被禁止")
  @RequestMapping(value = "/productToolsBan/{toolsName}", method = RequestMethod.GET)
  public JsonResult<?> getProductToolsBanByName(@PathVariable String toolsName,
      @RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productToolsBanService.getProductToolsBanByNameAndProductId(toolsName, productId);
  }

  @Operation(summary = "禁止内部工具", description = "禁止内部工具")
  @RequestMapping(value = "/productToolsBan", method = RequestMethod.POST)
  public JsonResult<?> postProductToolsBan(
      @Valid @RequestBody ProductToolsBan productToolsBan,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productToolsBan.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productToolsBanService.postProductToolsBan(productToolsBan);
  }

  @Operation(summary = "解禁全部工具", description = "解禁全部工具")
  @RequestMapping(value = "/productToolsBan", method = RequestMethod.DELETE)
  public JsonResult<?> deleteProductToolsBan(@RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productToolsBanService.deleteProductToolsBan(productId);
  }

  @Operation(summary = "禁止单个工具", description = "禁止单个工具")
  @RequestMapping(value = "/productToolsBanSingle", method = RequestMethod.POST)
  public JsonResult<?> postProductToolsBanSingle(@RequestParam("productId") int productId,
      @RequestParam("toolName") @Valid @NotNull @Size(min = 1, max = 255) String toolName,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productToolsBanService.addProductToolBan(toolName, productId);
  }

  @Operation(summary = "解禁单个工具", description = "解禁单个工具")
  @RequestMapping(value = "/productToolsBanSingle", method = RequestMethod.DELETE)
  public JsonResult<?> deleteProductToolsBanSingle(@RequestParam("productId") int productId,
      @RequestParam("toolName") @Valid @NotNull @Size(min = 1, max = 255) String toolName,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productToolsBanService.deleteProductToolBan(toolName, productId);
  }

  // 长期记忆
  @Operation(summary = "获取长期记忆", description = "获取长期记忆")
  @RequestMapping(value = "/longMemory", method = RequestMethod.GET)
  public JsonResult<?> getLongMemory(@RequestHeader("Authorization") String header) {
    return agentLongMemoryService.getLongMemory(header);
  }

  @Operation(summary = "分页获取长期记忆列表")
  @RequestMapping(value = "/longMemory/page", method = RequestMethod.GET)
  public JsonResult<?> getLongMemoryPage(@RequestHeader("Authorization") String header,
      @RequestParam("pageNum") @Min(1) int pageNum,
      @RequestParam("pageSize") @Min(1) int pageSize,
      @RequestParam(value = "productId", required = false) @Min(1) Integer productId) {
    return agentLongMemoryService.getLongMemoryPage(header, pageNum, pageSize, productId);
  }

  @Operation(summary = "提交/修改长期记忆详情", description = "提交/修改长期记忆")
  @RequestMapping(value = "/longMemory", method = RequestMethod.POST)
  public JsonResult<?> postLongMemory(
      @Valid @RequestBody AgentLongMemory agentLongMemory,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, agentLongMemory.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return agentLongMemoryService.postLongMemory(agentLongMemory);
  }

  @Operation(summary = "快速初始化长期记忆", description = "快速初始化长期记忆（已经存在时候失败）")
  @RequestMapping(value = "/longMemoryFastInit", method = RequestMethod.POST)
  public JsonResult<?> postLongMemory(
      @Valid @RequestBody AgentLongMemoryFastInitParam agentLongMemoryFastInitParam,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header,
          agentLongMemoryFastInitParam.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return agentLongMemoryService.fastInitLongMemory(agentLongMemoryFastInitParam);
  }

  @Operation(summary = "按产品获取长期记忆", description = "按产品获取长期记忆")
  @RequestMapping(value = "/longMemoryByProductId", method = RequestMethod.GET)
  public JsonResult<?> getLongMemoryByProductId(@RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return agentLongMemoryService.getLongMemoryByProductId(productId);
  }

  @Operation(summary = "删除长期记忆", description = "删除长期记忆")
  @RequestMapping(value = "/longMemory", method = RequestMethod.DELETE)
  public JsonResult<?> deleteLongMemory(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeAgentLongMemory(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return agentLongMemoryService.deleteLongMemory(id);
  }

  @Operation(summary = "获取产品语音定制", description = "获取产品语音定制")
  @RequestMapping(value = "/productVoiceDiy", method = RequestMethod.GET)
  public JsonResult<?> getProductVoiceDiy(@RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productVoiceDiyService.getProductVoiceDiy(productId);
  }

  @Operation(summary = "提交/修改产品语音定制", description = "提交/修改产品语音定制")
  @RequestMapping(value = "/productVoiceDiy", method = RequestMethod.POST)
  public JsonResult<?> postProductVoiceDiy(
      @Valid @RequestBody ProductVoiceDiy productVoiceDiy,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productVoiceDiy.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productVoiceDiyService.postProductVoiceDiy(productVoiceDiy);
  }

  @Operation(summary = "删除产品语音定制", description = "删除产品语音定制")
  @RequestMapping(value = "/productVoiceDiy", method = RequestMethod.DELETE)
  public JsonResult<?> deleteProductVoiceDiy(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProductVoiceDiy(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productVoiceDiyService.deleteProductVoiceDiy(id);
  }

  @Operation(summary = "获取产品知识图谱提示词", description = "获取产品知识图谱提示词")
  @RequestMapping(value = "/productKnowledgeGraphicPrompt", method = RequestMethod.GET)
  public JsonResult<?> getProductKnowledgeGraphicPrompt(@RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productKnowledgeGraphicPromptService.getProductKnowledgeGraphicPrompt(productId);
  }

  @Operation(summary = "提交产品知识图谱提示词", description = "提交产品知识图谱提示词")
  @RequestMapping(value = "/productKnowledgeGraphicPrompt", method = RequestMethod.POST)
  public JsonResult<?> postProductKnowledgeGraphicPrompt(
      @Valid @RequestBody ProductKnowledgeGraphicPrompt productKnowledgeGraphicPrompt,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header,
          productKnowledgeGraphicPrompt.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productKnowledgeGraphicPromptService
        .postProductKnowledgeGraphicPrompt(productKnowledgeGraphicPrompt);
  }

  @Operation(summary = "修改产品知识图谱提示词", description = "修改产品知识图谱提示词")
  @RequestMapping(value = "/productKnowledgeGraphicPrompt", method = RequestMethod.PUT)
  public JsonResult<?> putProductKnowledgeGraphicPrompt(
      @Valid @RequestBody ProductKnowledgeGraphicPrompt productKnowledgeGraphicPrompt,
      @RequestHeader("Authorization") String header) {
    try {
      if (productKnowledgeGraphicPrompt.getId() == null)
        return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
      if (!safetyService.controlAuthorizeProduct(header,
          productKnowledgeGraphicPrompt.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productKnowledgeGraphicPromptService
        .putProductKnowledgeGraphicPrompt(productKnowledgeGraphicPrompt);
  }

  @Operation(summary = "删除产品知识图谱提示词", description = "删除产品知识图谱提示词")
  @RequestMapping(value = "/productKnowledgeGraphicPrompt", method = RequestMethod.DELETE)
  public JsonResult<?> deleteProductKnowledgeGraphicPrompt(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProductKnowledgeGraphicPrompt(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productKnowledgeGraphicPromptService.deleteProductKnowledgeGraphicPrompt(id);
  }

  @Operation(summary = "获取聊天记忆", description = "获取聊天记忆")
  @RequestMapping(value = "/memory", method = RequestMethod.GET)
  public JsonResult<?> getMemory(@RequestHeader("Authorization") String header) {
    return agentMemoryService.getMemory(header);
  }

  @Operation(summary = "获取聊天记忆", description = "按照产品和昵称获取聊天记忆，昵称可选")
  @RequestMapping(value = "/memoryByNickName", method = RequestMethod.GET)
  public JsonResult<?> getMemoryByNickName(
      @RequestParam("productId") int productId,
      @RequestParam(value = "nickName", required = false) @Size(min = 1, max = 255) String nickName,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return agentMemoryService.getMemoryByNickName(productId, nickName);
  }

  @Operation(summary = "修改聊天记忆", description = "修改聊天记忆")
  @RequestMapping(value = "/memory", method = RequestMethod.PUT)
  public JsonResult<?> updateMemory(
      @Valid @RequestBody AgentMemory agentMemory,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeAgentMemory(header, agentMemory.getChatId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return agentMemoryService.updateMemory(agentMemory);
  }

  @Operation(summary = "删除聊天记忆", description = "删除聊天记忆")
  @RequestMapping(value = "/memory", method = RequestMethod.DELETE)
  public JsonResult<?> deleteMemory(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeAgentMemory(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return agentMemoryService.deleteMemory(id);
  }

  @Operation(summary = "获取历史消息", description = "分页获取历史消息")
  @RequestMapping(value = "/historyMessage", method = RequestMethod.GET)
  public JsonResult<?> getHistoryMessage(
      @RequestParam("pageNum") @Min(value = 1, message = "pageNum 必须大于等于 1") int pageNum,
      @RequestParam("pageSize") @Min(value = 1, message = "pageSize 必须大于等于 1") int pageSize,
      @RequestParam(value = "chatId", required = false) String chatId,
      @RequestParam(value = "includeToolEvents", defaultValue = "false") boolean includeToolEvents,
      @RequestHeader("Authorization") String header) {
    return historyMessageEntityService.getHistoryMessage(header, pageNum, pageSize, chatId,
        includeToolEvents);
  }

  @Operation(summary = "删除历史消息", description = "根据ID删除历史消息")
  @RequestMapping(value = "/historyMessage", method = RequestMethod.DELETE)
  public JsonResult<?> deleteHistoryMessage(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeHistoryMessage(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return historyMessageEntityService.deleteHistoryMessage(id);
  }

  @Operation(summary = "获取LLM提供商信息", description = "获取LLM提供商信息，管理员可查看所有，普通用户只能查看自己的")
  @RequestMapping(value = "/llmProviderInformation", method = RequestMethod.GET)
  public JsonResult<?> getLlmProviderInformation(@RequestHeader("Authorization") String header) {
    return llmProviderInformationService.getLLmProviderInformation(header);
  }

  @Operation(summary = "获取LLM模型供应商的模型列表", description = "获取LLM模型供应商的模型列表")
  @RequestMapping(value = "/llmProviderInformation/modelList", method = RequestMethod.GET)
  public JsonResult<?> getLlmProviderInformationModelList(
      @RequestHeader("Authorization") String header,
      @RequestParam("id") int id) {
    try {
      if (!safetyService.controlAuthorizeLlmProviderInformation(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return llmProviderInformationService.getLLmProviderModelList(id);
  }

  @Operation(summary = "创建或更新LLM提供商信息", description = "创建或更新LLM提供商信息")
  @RequestMapping(value = "/llmProviderInformation", method = RequestMethod.POST)
  public JsonResult<?> postLlmProviderInformation(
      @Valid @RequestBody LlmProviderInformation llmProviderInformation,
      @RequestHeader("Authorization") String header) {
    return llmProviderInformationService.postLLmProviderInformation(header, llmProviderInformation);
  }

  @Operation(summary = "删除LLM提供商信息", description = "根据ID删除LLM提供商信息")
  @RequestMapping(value = "/llmProviderInformation", method = RequestMethod.DELETE)
  public JsonResult<?> deleteLlmProviderInformation(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeLlmProviderInformation(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return llmProviderInformationService.deleteLLmProviderInformation(id);
  }

  @Operation(summary = "获取产品LLM模型配置", description = "获取产品LLM模型配置")
  @RequestMapping(value = "/productLlmModel", method = RequestMethod.GET)
  public JsonResult<?> getProductLlmModel(@RequestHeader("Authorization") String header) {
    return productLlmModelService.getProductLlmModel(header);
  }

  @Operation(summary = "分页获取产品LLM模型配置", description = "分页获取当前用户有权访问的产品LLM模型配置")
  @RequestMapping(value = "/productLlmModelPage", method = RequestMethod.GET)
  public JsonResult<?> getProductLlmModelPage(
      @RequestHeader("Authorization") String header,
      @RequestParam("pageNum") @Min(value = 1, message = "pageNum 必须大于等于 1") int pageNum,
      @RequestParam("pageSize") @Min(value = 1, message = "pageSize 必须大于等于 1") int pageSize,
      @RequestParam(value = "productId", required = false) @Min(value = 1,
          message = "productId 必须大于 0") Integer productId) {
    return productLlmModelService.getProductLlmModelPage(header, pageNum, pageSize, productId);
  }

  @Operation(summary = "获取产品LLM模型配置", description = "获取产品LLM模型配置(产品id)")
  @RequestMapping(value = "/productLlmModelByProductId", method = RequestMethod.GET)
  public JsonResult<?> getProductLlmModelByProductId(@RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.success(new ArrayList<>());
    }
    return productLlmModelService.getProductLlmModelByProductId(productId);
  }

  @Operation(summary = "创建或更新产品LLM模型配置", description = "创建或更新产品LLM模型配置")
  @RequestMapping(value = "/productLlmModel", method = RequestMethod.POST)
  public JsonResult<?> postProductLlmModel(
      @Valid @RequestBody ProductLlmModel productLlmModel,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productLlmModel.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
      if (!safetyService.controlAuthorizeLlmProviderInformation(header,
          productLlmModel.getProviderId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productLlmModelService.postProductLlmModel(productLlmModel);
  }

  @Operation(summary = "删除产品LLM模型配置", description = "根据ID删除产品LLM模型配置")
  @RequestMapping(value = "/productLlmModel", method = RequestMethod.DELETE)
  public JsonResult<?> deleteProductLlmModel(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProductLlmModel(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productLlmModelService.deleteProductLlmModel(id);
  }

  @Operation(summary = "获取产品技能", description = "获取产品技能列表")
  @RequestMapping(value = "/productSkills", method = RequestMethod.GET)
  public JsonResult<?> getProductSkill(@RequestHeader("Authorization") String header) {
    return productSkillsService.getProductSkill(header);
  }

  @Operation(summary = "分页获取产品技能")
  @RequestMapping(value = "/productSkills/page", method = RequestMethod.GET)
  public JsonResult<?> getProductSkillPage(@RequestHeader("Authorization") String header,
      @RequestParam("pageNum") @Min(1) int pageNum,
      @RequestParam("pageSize") @Min(1) int pageSize,
      @RequestParam(value = "productId", required = false) @Min(1) Integer productId) {
    return productSkillsService.getProductSkillPage(header, pageNum, pageSize, productId);
  }

  @Operation(summary = "添加产品技能", description = "上传产品技能文件")
  @RequestMapping(value = "/productSkills", method = RequestMethod.POST,
      consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public JsonResult<?> addProductSkill(
      @RequestParam("productId") @Min(value = 1, message = "productId 必须大于 0") int productId,
      @RequestPart("file") @NotNull(message = "file 不能为空") MultipartFile multipartFile,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productSkillsService.addProductSkill(productId, multipartFile);
  }

  @Operation(summary = "删除产品技能", description = "根据ID删除产品技能")
  @RequestMapping(value = "/productSkills", method = RequestMethod.DELETE)
  public JsonResult<?> deleteProductSkill(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProductSkills(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productSkillsService.deleteProductSkill(id);
  }

  @Operation(summary = "获取产品ASR配置", description = "获取产品ASR配置")
  @RequestMapping(value = "/productAsr", method = RequestMethod.GET)
  public JsonResult<?> getProductAsr(@RequestHeader("Authorization") String header) {

    return productAsrService.getProductAsr(header);
  }

  @Operation(summary = "分页获取产品 ASR 配置")
  @RequestMapping(value = "/productAsr/page", method = RequestMethod.GET)
  public JsonResult<?> getProductAsrPage(@RequestHeader("Authorization") String header,
      @RequestParam("pageNum") @Min(1) int pageNum,
      @RequestParam("pageSize") @Min(1) int pageSize,
      @RequestParam(value = "productId", required = false) @Min(1) Integer productId) {
    return productAsrService.getProductAsrPage(header, pageNum, pageSize, productId);
  }

  @Operation(summary = "添加产品ASR配置", description = "添加产品ASR配置")
  @RequestMapping(value = "/productAsr", method = RequestMethod.POST)
  public JsonResult<?> addProductAsr(@Valid @RequestBody ProductAsrParam productAsrParam,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productAsrParam.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productAsrService.addProductAsr(productAsrParam);
  }

  @Operation(summary = "更新产品ASR配置", description = "更新产品ASR配置")
  @RequestMapping(value = "/productAsr", method = RequestMethod.PUT)
  public JsonResult<?> updateProductAsr(@Valid @RequestBody ProductAsrParam productAsrParam,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productAsrParam.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productAsrService.updateProductAsr(productAsrParam);
  }

  @Operation(summary = "删除产品ASR配置", description = "根据ID删除产品ASR配置")
  @RequestMapping(value = "/productAsr", method = RequestMethod.DELETE)
  public JsonResult<?> deleteProductAsr(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProductAsr(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return productAsrService.deleteProductAsr(id);
  }

  @Operation(summary = "获取知识图谱", description = "通过产品ID获取该产品的知识图谱")
  @RequestMapping(value = "/kg/graphic", method = RequestMethod.GET)
  public JsonResult<?> getKnowledgeGraphic(@RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.getKnowledgeGraphicByProductId(productId);
  }

  @Operation(summary = "查询知识图谱", description = "通过问题召回产品相关的知识图谱")
  @RequestMapping(value = "/kg/graphic/query", method = RequestMethod.GET)
  public JsonResult<?> queryKnowledgeGraphic(
      @RequestParam("query") @NotBlank(message = "query 不能为空") String query,
      @RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.queryKnowledgeGraphicJsonResult(query, productId);
  }

  @Operation(summary = "上传文件生成知识图谱", description = "上传文档或zip压缩包并异步合并生成知识图谱")
  @RequestMapping(value = "/kg/graphic/file", method = RequestMethod.POST,
      consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public JsonResult<?> uploadKnowledgeGraphicFile(@RequestParam("productId") int productId,
      @RequestPart("file") @NotNull(message = "file 不能为空") MultipartFile[] multipartFiles,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicTool.startFileGeneration(productId, multipartFiles);
  }

  @Operation(summary = "获取知识图谱文件生成进度", description = "通过任务ID获取页面内临时处理进度")
  @RequestMapping(value = "/kg/graphic/file/progress", method = RequestMethod.GET)
  public JsonResult<?> getKnowledgeGraphicFileProgress(
      @RequestParam("taskId") @NotBlank(message = "taskId 不能为空") String taskId) {
    return knowledgeGraphicTool.getFileGenerationProgress(taskId);
  }

  @Operation(summary = "取消文件生成知识图谱", description = "停止后续抽取，保留已经写入的图谱数据")
  @RequestMapping(value = "/kg/graphic/file/cancel", method = RequestMethod.POST)
  public JsonResult<?> cancelKnowledgeGraphicFile(@RequestParam("productId") int productId,
      @RequestParam("taskId") @NotBlank(message = "taskId 不能为空") String taskId,
      @RequestHeader("Authorization") String header) {
    if (!safetyService.controlAuthorizeProduct(header, productId))
      return ResultTool.fail(ResultCode.NO_PERMISSION);
    return knowledgeGraphicTool.cancelFileGeneration(productId, taskId);
  }

  @Operation(summary = "导入知识图谱", description = "仅向空知识图谱导入已导出的 JSON 数据")
  @RequestMapping(value = "/kg/graphic/import", method = RequestMethod.POST,
      consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public JsonResult<?> importKnowledgeGraphic(@RequestParam("productId") int productId,
      @RequestPart("file") MultipartFile file, @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    try {
      return knowledgeGraphicService.importKnowledgeGraphic(productId, file);
    } catch (DataAccessException | TransactionException e) {
      JsonResult<?> result = ResultTool.fail();
      result.setErrorMsg("知识图谱写入失败，请刷新后重试");
      return result;
    }
  }

  @Operation(summary = "下载知识图谱数据集", description = "通过产品ID下载该产品知识图谱JSON")
  @RequestMapping(value = "/kg/graphic/export", method = RequestMethod.GET)
  public ResponseEntity<?> exportKnowledgeGraphic(@RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResponseEntity.ok(ResultTool.fail(ResultCode.NO_PERMISSION));
    } catch (NullPointerException e) {
      return ResponseEntity.ok(ResultTool.fail(ResultCode.PARAM_NOT_VALID));
    }
    String knowledgeGraphic = knowledgeGraphicService.getKnowledgeGraphicJSON(productId);
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION,
            "attachment; filename=\"knowledge-graphic-" + productId + ".json\"")
        .contentType(MediaType.APPLICATION_JSON)
        .body(knowledgeGraphic.getBytes(StandardCharsets.UTF_8));
  }

  @Operation(summary = "清空知识图谱", description = "通过产品ID清空该产品下所有知识图谱数据")
  @RequestMapping(value = "/kg/graphic", method = RequestMethod.DELETE)
  public JsonResult<?> deleteKnowledgeGraphic(@RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.deleteNodes(productId);
  }

  @Operation(summary = "添加知识图谱节点", description = "添加知识图谱节点")
  @RequestMapping(value = "/kg/node", method = RequestMethod.POST)
  public JsonResult<?> addKgNode(@Valid @RequestBody KnowledgeGraphicNode node,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, node.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.addNode(node);
  }

  @Operation(summary = "获取知识图谱节点", description = "通过节点名称获取节点")
  @RequestMapping(value = "/kg/node", method = RequestMethod.GET)
  public JsonResult<?> getKgNode(@RequestParam("name") String name,
      @RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.getNode(name, productId);
  }

  @Operation(summary = "获取知识图谱节点列表", description = "获取产品下的所有知识图谱节点")
  @RequestMapping(value = "/kg/nodes", method = RequestMethod.GET)
  public JsonResult<?> getKgNodes(@RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.getNodes(productId);
  }

  @Operation(summary = "更新知识图谱节点", description = "更新节点，但只更新节点的基本属性（名称、描述）")
  @RequestMapping(value = "/kg/node", method = RequestMethod.PUT)
  public JsonResult<?> updateNode(@RequestBody KnowledgeGraphicNode node,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, node.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.updateNode(node);
  }

  @Operation(summary = "删除知识图谱节点", description = "通过节点ID删除知识图谱节点")
  @RequestMapping(value = "/kg/node", method = RequestMethod.DELETE)
  public JsonResult<?> deleteKgNodeById(@Valid @RequestBody KnowledgeGraphicNode node,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, node.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.deleteNode(node.id);
  }

  @Operation(summary = "删除知识图谱节点", description = "通过节点名称删除知识图谱节点")
  @RequestMapping(value = "/kg/nodeByName", method = RequestMethod.DELETE)
  public JsonResult<?> deleteKgNodeByName(@RequestParam("name") String name,
      @RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.deleteNode(name, productId);
  }

  @Operation(summary = "新增属性", description = "为节点新增属性")
  @RequestMapping(value = "/kg/attr", method = RequestMethod.POST)
  public JsonResult<?> addAttribute(@Valid @RequestBody KnowledgeGraphicAttribute attribute,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, attribute.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.addAttribute(attribute);
  }

  @Operation(summary = "删除属性", description = "删除节点的属性")
  @RequestMapping(value = "/kg/attr", method = RequestMethod.DELETE)
  public JsonResult<?> deleteAttribute(@RequestBody KnowledgeGraphicAttribute attribute,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, attribute.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.deleteAttribute(attribute);
  }

  @Operation(summary = "更新属性名称", description = "更新属性名称")
  @RequestMapping(value = "/kg/attr", method = RequestMethod.PUT)
  public JsonResult<?> updateAttributeByName(
      @Valid @RequestBody KnowledgeGraphicAttribute attribute,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, attribute.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.updateAttribute(attribute.name, attribute.id);
  }

  @Operation(summary = "获取节点属性", description = "获取节点的所有属性")
  @RequestMapping(value = "/kg/attr", method = RequestMethod.GET)
  public JsonResult<?> getAttributesByNodeId(@RequestParam("nodeId") long nodeId,
      @RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.getAttributes(nodeId);
  }

  @Operation(summary = "新增关系", description = "新增节点关系")
  @RequestMapping(value = "/kg/relation", method = RequestMethod.POST)
  public JsonResult<?> addRelation(@Valid @RequestBody KnowledgeGraphicRelation relation,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, relation.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.addRelation(relation);
  }

  @Operation(summary = "删除关系", description = "通过关系ID删除节点关系")
  @RequestMapping(value = "/kg/relationById", method = RequestMethod.DELETE)
  public JsonResult<?> deleteRelation(@RequestBody KnowledgeGraphicRelation relation,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, relation.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.deleteRelation(relation.id);
  }

  @Operation(summary = "删除关系", description = "通过关系两端的节点删除关系")
  @RequestMapping(value = "/kg/relation", method = RequestMethod.DELETE)
  public JsonResult<?> deleteRelationByNodes(@RequestBody KnowledgeGraphicRelation relation,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, relation.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.deleteRelationByFromAndTo(relation.from, relation.to);
  }

  @Operation(summary = "更新关系描述", description = "通过关系ID更新节点关系描述")
  @RequestMapping(value = "/kg/relation", method = RequestMethod.PUT)
  public JsonResult<?> updateRelation(@RequestBody KnowledgeGraphicRelation relation,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, relation.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.updateRelation(relation);
  }

  @Operation(summary = "获取源节点的关系", description = "通过源节点的ID获取关系列表")
  @RequestMapping(value = "/kg/relation", method = RequestMethod.GET)
  public JsonResult<?> getRelations(@RequestParam("nodeId") long nodeId,
      @RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.getNodeRelations(nodeId);
  }

  @Operation(summary = "获取关系", description = "通过关系两端的节点获取关系")
  @RequestMapping(value = "/kg/relationByNodes", method = RequestMethod.GET)
  public JsonResult<?> getRelationByNodes(@RequestParam("from") long from,
      @RequestParam("to") long to,
      @RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return knowledgeGraphicService.getRelationByNodes(from, to);
  }

  @Operation(summary = "用户配置", description = "查询一项用户配置")
  @RequestMapping(value = "/user/config/{name}", method = RequestMethod.GET)
  public JsonResult<?> getUserConfigByName(@PathVariable String name,
      @RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return userConfigService.getUserConfigByName(productId, name);
  }

  @Operation(summary = "用户配置", description = "查询一项用户配置")
  @RequestMapping(value = "/user/config", method = RequestMethod.GET)
  public JsonResult<?> getUserConfig(@RequestParam("productId") int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return userConfigService.getAllUserConfig(productId);
  }

  @Operation(summary = "用户配置", description = "添加一项用户配置")
  @RequestMapping(value = "/user/config", method = RequestMethod.POST)
  public JsonResult<?> addUserConfig(@Valid @RequestBody UserConfig userConfig,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, userConfig.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return userConfigService.addUserConfig(userConfig, header);
  }

  @Operation(summary = "用户配置", description = "删除用户配置")
  @RequestMapping(value = "/user/config", method = RequestMethod.DELETE)
  public JsonResult<?> deleteUserConfig(@Valid @RequestBody UserConfig userConfig,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, userConfig.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return userConfigService.deleteUserConfig(userConfig);
  }

  @Operation(summary = "用户配置", description = "通过产品ID删除该产品下的所有用户配置")
  @RequestMapping(value = "/user/config/{productId}", method = RequestMethod.DELETE)
  public JsonResult<?> deleteUserConfigByProductId(@PathVariable int productId,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return userConfigService.deleteAllByProductId(productId);
  }

  @Operation(summary = "用户配置", description = "更新用户配置")
  @RequestMapping(value = "/user/config", method = RequestMethod.PUT)
  public JsonResult<?> updateUserConfig(@Valid @RequestBody UserConfig userConfig,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, userConfig.productId))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return userConfigService.updateUserConfig(userConfig, header);
  }

  @Operation(summary = "获取日程安排", description = "获取当前用户的日程安排列表")
  @RequestMapping(value = "/timeSchedule", method = RequestMethod.GET)
  public JsonResult<?> getTimeSchedule(@RequestHeader("Authorization") String header) {
    return timeScheduleService.getTimeSchedule(header);
  }

  @Operation(summary = "创建日程安排", description = "创建一个新的日程安排")
  @RequestMapping(value = "/timeSchedule", method = RequestMethod.POST)
  public JsonResult<?> postTimeSchedule(@Valid @RequestBody TimeScheduleParam timeScheduleParam,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeProduct(header, timeScheduleParam.getProductId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return timeScheduleService.postTimeSchedule(timeScheduleParam);
  }

  @Operation(summary = "更新日程安排", description = "更新已有的日程安排")
  @RequestMapping(value = "/timeSchedule", method = RequestMethod.PUT)
  public JsonResult<?> putTimeSchedule(
      @Valid @RequestBody TimeSchedulePutParam timeSchedulePutParam,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeTimeSchedule(header, timeSchedulePutParam.getId()))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return timeScheduleService.putTimeSchedule(timeSchedulePutParam);
  }

  @Operation(summary = "删除日程安排", description = "根据ID删除日程安排")
  @RequestMapping(value = "/timeSchedule", method = RequestMethod.DELETE)
  public JsonResult<?> deleteTimeSchedule(@RequestParam("id") int id,
      @RequestHeader("Authorization") String header) {
    try {
      if (!safetyService.controlAuthorizeTimeSchedule(header, id))
        return ResultTool.fail(ResultCode.NO_PERMISSION);
    } catch (NullPointerException e) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return timeScheduleService.deleteTimeSchedule(id);
  }
}
