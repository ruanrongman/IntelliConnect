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

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.web.multipart.MultipartFile;
import top.rslly.iot.dao.ProductRepository;
import top.rslly.iot.models.ProductEntity;
import top.rslly.iot.param.request.OtaXiaozhi;
import top.rslly.iot.param.response.OtaXiaozhiImportResponse;
import top.rslly.iot.param.response.OtaXiaozhiImportResponse.RowError;
import top.rslly.iot.services.SafetyService;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class OtaXiaozhiImportService {
  private static final int MAX_ROWS = 100;
  private static final long MAX_FILE_BYTES = 1024L * 1024;
  private static final int MAX_NAME_LENGTH = 255;
  private static final List<String> HEADERS = List.of("MAC 地址", "设备昵称", "产品名称");
  private static final String ALREADY_BOUND = "设备已绑定";

  private final OtaXiaozhiService otaXiaozhiService;
  private final ProductRepository productRepository;
  private final SafetyService safetyService;

  public byte[] createTemplate() throws IOException {
    try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
      var sheet = workbook.createSheet("设备批量绑定");
      var textStyle = workbook.createCellStyle();
      textStyle.setDataFormat(workbook.createDataFormat().getFormat("@"));
      var headingStyle = workbook.createCellStyle();
      var headingFont = workbook.createFont();
      headingFont.setBold(true);
      headingStyle.setFont(headingFont);
      for (int col = 0; col < HEADERS.size(); col++) {
        sheet.setColumnWidth(col, 24 * 256);
        sheet.setDefaultColumnStyle(col, textStyle);
      }
      writeRow(sheet.createRow(0), HEADERS).forEach(cell -> cell.setCellStyle(headingStyle));
      writeRow(sheet.createRow(1), List.of("02:11:22:33:44:01", "前台小智", "门店助手"))
          .forEach(cell -> cell.setCellStyle(textStyle));
      writeRow(sheet.createRow(2), List.of("02:11:22:33:44:02", "仓库小智", "仓储助手"))
          .forEach(cell -> cell.setCellStyle(textStyle));
      sheet.createFreezePane(0, 1);
      workbook.write(output);
      return output.toByteArray();
    }
  }

  public JsonResult<?> importDevices(MultipartFile file, String token) {
    if (file == null || file.isEmpty()) {
      return invalidFile("请选择 Excel 文件");
    }
    String fileName = file.getOriginalFilename();
    if (fileName == null || !fileName.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
      return invalidFile("请上传 .xlsx 文件");
    }
    if (file.getSize() > MAX_FILE_BYTES) {
      return invalidFile("Excel 文件不能超过 1 MB");
    }

    List<ImportRow> rows;
    try (var input = file.getInputStream(); var workbook = new XSSFWorkbook(input)) {
      if (workbook.getNumberOfSheets() == 0 || !hasExpectedHeader(workbook.getSheetAt(0))) {
        return invalidFile("首张工作表的首行应依次填写 MAC 地址、设备昵称、产品名称");
      }
      rows = readRows(workbook.getSheetAt(0));
    } catch (IOException | RuntimeException e) {
      return invalidFile("无法读取 Excel 文件，请检查文件或重新下载模板");
    }
    if (rows.isEmpty()) {
      return invalidFile("Excel 中没有设备数据");
    }
    if (rows.size() > MAX_ROWS) {
      return invalidFile("每个 Excel 文件最多导入 100 台设备");
    }

    var matches = new HashMap<String, ProductMatch>();
    var boundMacs = new HashSet<String>();
    var errors = new ArrayList<RowError>();
    // Each call to the binding service has its own transaction and returns after it commits.
    for (var row : rows) {
      String error = validateRow(row);
      String macKey = row.mac().toLowerCase(Locale.ROOT);
      if (error == null) {
        error = boundMacs.contains(macKey) ? ALREADY_BOUND : bindRow(row, token, matches);
      }
      if (error == null) {
        boundMacs.add(macKey);
      } else {
        errors.add(new RowError(row.number(), abbreviateMac(row.mac()), error));
      }
    }
    return ResultTool.success(
        new OtaXiaozhiImportResponse(rows.size() - errors.size(), errors.size(), errors));
  }

  private String bindRow(ImportRow row, String token, Map<String, ProductMatch> matches) {
    try {
      var product = matches.computeIfAbsent(row.productName(), name -> matchProduct(name, token));
      if (product.error() != null) {
        return product.error();
      }
      var request = new OtaXiaozhi();
      request.setProductId(product.id());
      request.setMac(row.mac());
      request.setNickName(row.nickName());
      var result = otaXiaozhiService.bindDevice(request, token);
      if (Boolean.TRUE.equals(result.getSuccess())) {
        return null;
      }
      if (ResultCode.ENTITY_EXIST.getCode().equals(result.getErrorCode())) {
        return ALREADY_BOUND;
      }
      if (ResultCode.PARAM_NOT_VALID.getCode().equals(result.getErrorCode())) {
        return "产品不存在";
      }
      return result.getErrorMsg();
    } catch (DataAccessException | TransactionException e) {
      log.warn("Could not bind XiaoZhi device from Excel row {}", row.number(), e);
      return "绑定失败，请核对设备列表后重试";
    }
  }

  private ProductMatch matchProduct(String name, String token) {
    var products = productRepository.findAllByProductName(name);
    if (products.isEmpty()) {
      return new ProductMatch(0, "产品不存在");
    }
    var authorizedIds = products.stream().map(ProductEntity::getId)
        .filter(id -> safetyService.controlAuthorizeProduct(token, id)).toList();
    if (authorizedIds.isEmpty()) {
      return new ProductMatch(0, "没有权限绑定该产品");
    }
    if (authorizedIds.size() > 1) {
      return new ProductMatch(0, "存在多个同名产品");
    }
    return new ProductMatch(authorizedIds.getFirst(), null);
  }

  private static boolean hasExpectedHeader(Sheet sheet) {
    var header = sheet.getRow(0);
    if (header == null) {
      return false;
    }
    for (int col = 0; col < HEADERS.size(); col++) {
      var cell = header.getCell(col);
      if (cell == null || cell.getCellType() != CellType.STRING
          || !HEADERS.get(col).equals(cell.getStringCellValue().strip())) {
        return false;
      }
    }
    return true;
  }

  private static List<ImportRow> readRows(Sheet sheet) {
    var result = new ArrayList<ImportRow>();
    var formatter = new DataFormatter(Locale.ROOT);
    for (var row : sheet) {
      if (row.getRowNum() == 0) {
        continue;
      }
      var values = new String[HEADERS.size()];
      boolean invalidCell = false;
      for (int col = 0; col < values.length; col++) {
        var cell = row.getCell(col);
        if (cell != null
            && (cell.getCellType() == CellType.FORMULA || cell.getCellType() == CellType.ERROR)) {
          invalidCell = true;
          values[col] = "";
        } else {
          values[col] = formatter.formatCellValue(cell).strip();
        }
      }
      if (invalidCell || !values[0].isEmpty() || !values[1].isEmpty() || !values[2].isEmpty()) {
        result
            .add(new ImportRow(row.getRowNum() + 1, values[0], values[1], values[2], invalidCell));
        if (result.size() > MAX_ROWS) {
          break;
        }
      }
    }
    return result;
  }

  private static String validateRow(ImportRow row) {
    if (row.invalidCell()) {
      return "请使用文本填写，单元格不能包含公式或错误值";
    }
    if (row.mac().isEmpty() || row.nickName().isEmpty() || row.productName().isEmpty()) {
      return "MAC 地址、设备昵称和产品名称均为必填项";
    }
    if (!OtaXiaozhiServiceImpl.isValidMac(row.mac())) {
      return "MAC 地址格式错误，例如 02:11:22:33:44:01";
    }
    if (row.nickName().length() > MAX_NAME_LENGTH || row.productName().length() > MAX_NAME_LENGTH) {
      return "设备昵称和产品名称不能超过 255 个字符";
    }
    return null;
  }

  private static String abbreviateMac(String mac) {
    return mac.length() <= 64 ? mac : mac.substring(0, 63) + "…";
  }

  private static Row writeRow(Row row, List<String> values) {
    for (int col = 0; col < values.size(); col++) {
      row.createCell(col, CellType.STRING).setCellValue(values.get(col));
    }
    return row;
  }

  private static JsonResult<?> invalidFile(String message) {
    var result = ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    result.setErrorMsg(message);
    return result;
  }

  private record ImportRow(int number, String mac, String nickName, String productName,
      boolean invalidCell) {}

  private record ProductMatch(int id, String error) {}
}
