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

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.KnowledgeChatEntity;
import top.rslly.iot.models.WxUserEntity;
import top.rslly.iot.param.request.KnowledgeChatDescription;
import top.rslly.iot.utility.JwtTokenUtil;
import top.rslly.iot.utility.ShortTtlCache;
import top.rslly.iot.utility.ai.rag.RagUtility;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import jakarta.annotation.Resource;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@Slf4j
public class KnowledgeChatServiceImpl implements KnowledgeChatService {
  private static final String SEARCHABLE_STATUS = "success";

  @Resource
  private KnowledgeChatRepository knowledgeChatRepository;
  @Resource
  private UserRepository userRepository;
  @Resource
  private UserProductBindRepository userProductBindRepository;
  @Resource
  private WxUserRepository wxUserRepository;
  @Resource
  private WxProductBindRepository wxProductBindRepository;
  @Autowired
  private EmbeddingModel embeddingModel;
  @Autowired
  private EmbeddingStore<TextSegment> knowledgeChatEmbeddingStore;
  @Autowired
  @Qualifier("taskExecutor")
  private TaskExecutor taskExecutor;

  @Value("${ai.metadata-cache.ttl-ms:30000}")
  private long metadataCacheTtlMs;
  private final ShortTtlCache<Integer, List<KnowledgeChatEntity>> searchableKnowledgeCache =
      new ShortTtlCache<>(1024);

  @Override
  public List<KnowledgeChatEntity> findAllById(int id) {
    return knowledgeChatRepository.findAllById(id);
  }

  @Override
  public List<KnowledgeChatEntity> findSearchableKnowledgeByProductId(int productId) {
    List<KnowledgeChatEntity> cached =
        searchableKnowledgeCache.getOrLoad(productId, metadataCacheTtlMs,
            () -> List.copyOf(knowledgeChatRepository.findAllByProductIdAndStatusOrderByIdAsc(
                productId, SEARCHABLE_STATUS)));
    return new ArrayList<>(cached);
  }

  @Override
  public boolean hasSearchableKnowledge(int productId) {
    if (metadataCacheTtlMs > 0L) {
      return !findSearchableKnowledgeByProductId(productId).isEmpty();
    }
    return knowledgeChatRepository.existsByProductIdAndStatus(productId, SEARCHABLE_STATUS);
  }

  @Override
  public String searchByProductId(String productId, String query) {
    int parsedProductId;
    try {
      parsedProductId = Integer.parseInt(productId);
    } catch (NumberFormatException e) {
      return "";
    }
    if (!hasSearchableKnowledge(parsedProductId))
      return "";
    try {
      EmbeddingSearchResult<TextSegment> searchResult = RagUtility.searchByProductId(
          knowledgeChatEmbeddingStore, embeddingModel, query, productId);
      // 返回match.embedded().text()匹配结果即可
      return searchResult.matches().stream()
          .map(match -> match.embedded().text())
          .collect(Collectors.joining("\n"));
    } catch (Exception e) {
      throw new IllegalStateException("查询知识库失败", e);
    }
  }

  @Override
  public JsonResult<?> searchByProductId(int productId, String query) {
    if (!hasSearchableKnowledge(productId)) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }

    try {
      EmbeddingSearchResult<TextSegment> searchResult = RagUtility.searchByProductId(
          knowledgeChatEmbeddingStore, embeddingModel, query, String.valueOf(productId));
      var result = searchResult.matches().stream()
          .map(match -> {
            Map<String, Object> item = new HashMap<>();
            item.put("text", match.embedded().text());
            item.put("score", match.score());
            return item;
          })
          .collect(Collectors.toList());
      return ResultTool.success(result);

    } catch (Exception e) {
      log.error("查询知识库失败: {}", e.getMessage(), e); // 建议将异常堆栈也打印出来
      // 4. 异常时也返回空列表
      return ResultTool.success(new ArrayList<>());
    }
  }

  @Override
  public JsonResult<?> getKnowledgeChat(String token) {
    String token_deal = token.replace(JwtTokenUtil.TOKEN_PREFIX, "");
    String role = JwtTokenUtil.getUserRole(token_deal);
    String username = JwtTokenUtil.getUsername(token_deal);
    List<KnowledgeChatEntity> result;
    if (role.equals("ROLE_" + "wx_user")) {
      if (wxUserRepository.findAllByName(username).isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      List<WxUserEntity> wxUserEntityList = wxUserRepository.findAllByName(username);
      String appid = wxUserEntityList.get(0).getAppid();
      String openid = wxUserEntityList.get(0).getOpenid();
      result = new ArrayList<>();
      var wxBindProductResponseList =
          wxProductBindRepository.findAllByAppidAndOpenid(appid, openid);
      if (wxBindProductResponseList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      for (var s : wxBindProductResponseList) {
        List<KnowledgeChatEntity> knowledgeChatEntities =
            knowledgeChatRepository.findAllByProductId(s.getProductId());
        result.addAll(knowledgeChatEntities);
      }
    } else if (!role.equals("[ROLE_admin]")) {
      var userList = userRepository.findAllByUsername(username);
      if (userList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      int userId = userList.get(0).getId();
      result = new ArrayList<>();
      var userProductBindEntityList = userProductBindRepository.findAllByUserId(userId);
      if (userProductBindEntityList.isEmpty()) {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
      for (var s : userProductBindEntityList) {
        List<KnowledgeChatEntity> knowledgeChatEntities =
            knowledgeChatRepository.findAllByProductId(s.getProductId());
        result.addAll(knowledgeChatEntities);
      }
    } else {
      result = knowledgeChatRepository.findAll();
    }
    if (result.isEmpty()) {
      return ResultTool.fail(ResultCode.COMMON_FAIL);
    } else
      return ResultTool.success(result);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> postKnowledgeChat(int productId, String fileName, String description,
      MultipartFile multipartFile) {
    if (multipartFile.isEmpty())
      return ResultTool.fail(ResultCode.PARAM_NOT_COMPLETE);
    if (!knowledgeChatRepository.findAllByProductIdAndFilename(productId, fileName).isEmpty())
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    String realFileName = multipartFile.getOriginalFilename();
    if (realFileName == null)
      return ResultTool.fail(ResultCode.PARAM_NOT_COMPLETE);
    String suffixName = realFileName.substring(realFileName.lastIndexOf(".")).toLowerCase(); // 后缀名
    // 允许的文件类型
    List<String> allowedSuffixes = List.of(".pdf", ".txt", ".md", ".markdown", ".doc", ".docx",
        ".ppt", ".pptx", ".xls", ".xlsx");
    if (!allowedSuffixes.contains(suffixName)) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    try {
      File tempFile = Files.createTempFile("upload-", suffixName).toFile();
      multipartFile.transferTo(tempFile);
      KnowledgeChatEntity knowledgeChatEntity = new KnowledgeChatEntity();
      knowledgeChatEntity.setFilename(fileName);
      knowledgeChatEntity.setDescription(description);
      knowledgeChatEntity.setProductId(productId);
      knowledgeChatEntity.setStatus("training");
      var result = knowledgeChatRepository.save(knowledgeChatEntity);
      taskExecutor.execute(() -> {
        try {
          RagUtility.ingestFileToChroma(tempFile.getAbsolutePath(), String.valueOf(productId),
              fileName, embeddingModel, knowledgeChatEmbeddingStore);
          knowledgeChatEntity.setStatus("success");
          knowledgeChatEntity.setId(result.getId());
          knowledgeChatRepository.save(knowledgeChatEntity);
          searchableKnowledgeCache.invalidate(productId);
        } catch (Exception e) {
          log.error("knowledge chat ingest error: {}", e.getMessage());
          knowledgeChatEntity.setStatus("error");
          knowledgeChatEntity.setId(result.getId());
          knowledgeChatRepository.save(knowledgeChatEntity);
          searchableKnowledgeCache.invalidate(productId);
        } finally {
          // 删除临时文件
          if (tempFile.exists()) {
            boolean deleted = tempFile.delete();
            if (!deleted) {
              log.warn("临时文件删除失败: {}", tempFile.getAbsolutePath());
            }
          }
        }
      });
      return ResultTool.success();
    } catch (IOException e) {
      log.error("文件上传失败: {}", e.getMessage(), e);
      return ResultTool.fail(ResultCode.COMMON_FAIL);
    }
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> putKnowledgeChat(KnowledgeChatDescription knowledgeChatDescription) {
    if (knowledgeChatDescription.getId() == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    List<KnowledgeChatEntity> knowledgeChatEntities =
        knowledgeChatRepository.findAllById(knowledgeChatDescription.getId());
    if (knowledgeChatEntities.isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    KnowledgeChatEntity knowledgeChatEntity = knowledgeChatEntities.get(0);
    knowledgeChatEntity.setDescription(knowledgeChatDescription.getDescription().trim());
    KnowledgeChatEntity saved = knowledgeChatRepository.save(knowledgeChatEntity);
    searchableKnowledgeCache.invalidate(knowledgeChatEntity.getProductId());
    return ResultTool.success(saved);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteKnowledgeChat(int id) {
    List<KnowledgeChatEntity> knowledgeChatEntities =
        knowledgeChatRepository.findAllById(id);
    if (!knowledgeChatEntities.isEmpty()) {
      int productId = knowledgeChatEntities.get(0).getProductId();
      String fileName = knowledgeChatEntities.get(0).getFilename();
      List<KnowledgeChatEntity> result =
          knowledgeChatRepository.deleteAllByProductIdAndFilename(productId, fileName);
      if (!result.isEmpty()) {
        searchableKnowledgeCache.invalidate(productId);
        if (!result.get(0).getStatus().equals("error")) {
          RagUtility.deleteAllByProductIdAndFilename(knowledgeChatEmbeddingStore,
              String.valueOf(productId), fileName);
        }
        return ResultTool.success(result);
      } else {
        return ResultTool.fail(ResultCode.COMMON_FAIL);
      }
    } else {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
  }
}
