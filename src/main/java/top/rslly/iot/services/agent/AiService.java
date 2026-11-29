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
package top.rslly.iot.services.agent;

import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import top.rslly.iot.param.request.AiControl;
import top.rslly.iot.utility.result.JsonResult;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

public interface AiService {
  JsonResult<?> getAiResponse(AiControl aiControl, String token);

  JsonResult<?> getAiResponse(boolean tts, boolean stream, int productId,
      MultipartFile multipartFile, String token);

  SseEmitter getAiResponseStream(AiControl aiControl, String streamId,
      MultipartFile[] multipartFiles, String token);

  JsonResult<?> stopAiResponseStream(int productId, String streamId, String token);

  JsonResult<?> getMcpPointUrl(int productId, int endpointIndex);

  JsonResult<?> updateMcpPointCompatibility(int productId, int endpointIndex, boolean enabled);

  JsonResult<?> getMcpPointTools(int productId, int endpointIndex);

  String getAiVisionIntent(String question, MultipartFile imageFile);

  void audioTmpGet(String name, HttpServletResponse response) throws IOException;
}
