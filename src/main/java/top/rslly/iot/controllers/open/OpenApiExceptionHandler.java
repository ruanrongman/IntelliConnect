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
package top.rslly.iot.controllers.open;

import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.server.ResponseStatusException;
import top.rslly.iot.controllers.ApiApplicationController;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

@RestControllerAdvice(assignableTypes = {ApiApplicationController.class, OpenApiController.class})
public class OpenApiExceptionHandler {

  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<JsonResult<?>> handleResponseStatus(ResponseStatusException ex) {
    ResultCode code = mapStatus(ex.getStatusCode().value());
    JsonResult<?> body = ResultTool.fail(code);
    if (ex.getReason() != null && !ex.getReason().isBlank()) {
      body.setErrorMsg(ex.getReason());
    }
    return ResponseEntity.status(ex.getStatusCode()).body(body);
  }

  @ExceptionHandler({MethodArgumentNotValidException.class, ConstraintViolationException.class,
      HandlerMethodValidationException.class})
  public ResponseEntity<JsonResult<?>> handleValidation(Exception ex) {
    return ResponseEntity.status(HttpStatus.BAD_REQUEST)
        .body(ResultTool.fail(ResultCode.PARAM_NOT_VALID));
  }

  public static ResultCode mapStatus(int status) {
    return switch (status) {
      case 400 -> ResultCode.PARAM_NOT_VALID;
      case 401 -> ResultCode.USER_NOT_LOGIN;
      case 403 -> ResultCode.NO_PERMISSION;
      case 404 -> ResultCode.RESOURCE_NOT_FOUND;
      case 409 -> ResultCode.RESOURCE_CONFLICT;
      case 429 -> ResultCode.TOO_MANY_REQUESTS;
      case 503 -> ResultCode.SERVICE_UNAVAILABLE;
      default -> ResultCode.COMMON_FAIL;
    };
  }
}
