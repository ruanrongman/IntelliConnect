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

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.io.InputStreamSource;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import top.rslly.iot.models.KnowledgeGraphicNodeEntity;
import top.rslly.iot.services.UserConfigServiceImpl;
import top.rslly.iot.services.knowledgeGraphic.KnowledgeGraphicService;
import top.rslly.iot.services.knowledgeGraphic.dbo.KnowledgeGraphic;
import top.rslly.iot.services.knowledgeGraphic.dbo.KnowledgeGraphicFileProgress;
import top.rslly.iot.services.thingsModel.ProductService;
import top.rslly.iot.utility.KnowledgeGraphicTextLimit;
import top.rslly.iot.utility.ai.IcAiException;
import top.rslly.iot.utility.ai.LlmDiyUtility;
import top.rslly.iot.utility.ai.ModelMessage;
import top.rslly.iot.utility.ai.ModelMessageRole;
import top.rslly.iot.utility.ai.ConversationMemoryPolicy;
import top.rslly.iot.utility.ai.llm.usage.LlmUsageContext;
import top.rslly.iot.utility.ai.llm.LLM;
import top.rslly.iot.utility.ai.prompts.KnowledgeGraphicPrompt;
import top.rslly.iot.utility.ai.rag.RagUtility;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Component
@Data
@Slf4j
public class KnowledgeGraphicTool {
  @Autowired
  private ProductService productService;
  @Autowired
  private KnowledgeGraphicService knowledgeGraphicService;
  @Autowired
  private LlmDiyUtility llmDiyUtility;
  @Autowired
  private KnowledgeGraphicPrompt knowledgeGraphicPrompt;
  @Autowired
  private UserConfigServiceImpl userConfigService;
  @Autowired(required = false)
  private ConversationMemoryPolicy conversationMemoryPolicy;
  @Autowired
  @Qualifier("taskExecutor")
  private TaskExecutor taskExecutor;
  @Value("${ai.knowledge_graphic_llm}")
  private String llmName;
  @Value("${ai.knowledge_graphic.max_graphic_length:30000}")
  private int maxGraphicLength;
  @Value("${ai.knowledge_graphic.chunk_chars:12000}")
  private int chunkChars;
  @Value("${ai.knowledge_graphic.chunk_overlap_chars:500}")
  private int chunkOverlapChars;
  private static final int DEFAULT_EXPECTED_NODE_LIMIT = 100;
  private static final int DEFAULT_HARD_NODE_LIMIT = 300;
  private static final int MAX_NODE_LIMIT = 600;
  private static final String EXPECTED_NODE_LIMIT_CONFIG_KEY = "knowledge_graph.node.limit";
  private static final String HARD_NODE_LIMIT_CONFIG_KEY = "knowledge_graph.node.hard_limit";
  private final Map<String, FileTask> fileTasks = new ConcurrentHashMap<>();

  private static final class FileTask {
    private final int productId;
    private final KnowledgeGraphicFileProgress progress;
    private volatile boolean cancelled;
    private Thread worker;

    private FileTask(int productId, KnowledgeGraphicFileProgress progress) {
      this.productId = productId;
      this.progress = progress;
    }

    private synchronized void cancel() {
      if (progress.cancel()) {
        cancelled = true;
        if (worker != null)
          worker.interrupt();
      }
    }

    private void checkRunning() {
      if (cancelled)
        throw new CancellationException();
    }
  }

  private String name = "knowledgeGraphicTool";
  private String description = """
      This tool is working for knowledge graphic generation to help LLM
      handle relations between entities.
      """;

  public String run(String question) {
    return null;
  }

  @Async("taskExecutor")
  public void run(String question, Map<String, Object> globalMessage) {
    int productId = (int) globalMessage.get("productId");
    if (productService.findAllById(productId).isEmpty())
      return;
    List<ModelMessage> memory =
        Optional.ofNullable((List<ModelMessage>) globalMessage.get("memory"))
            .orElse(Collections.emptyList());
    String sourceText = buildConversationSource(question, memory);
    try {
      generateFromText(productId, sourceText, false, true, null);
    } catch (Exception e) {
      log.error("Knowledge Graphic extract error:\n{}", e.getMessage());
    }
  }

  private @NonNull ModelMessage getUserMessage(String knowledgeSystemPrompt) {
    ModelMessage userMessage;
    if (knowledgeSystemPrompt.length() > maxGraphicLength / 2) {
      log.info("Knowledge start summary");
      userMessage = new ModelMessage(ModelMessageRole.USER.value(),
          """
              The graph has reached its maximum capacity.
              Summarize the graph immediately, ensuring that the most recent content is not lost,
              and begin generating the graph.
              """);
    } else {
      userMessage = new ModelMessage(ModelMessageRole.USER.value(),
          "Start generate knowledge graphic.");
    }
    return userMessage;
  }

  public JsonResult<?> startFileGeneration(int productId, MultipartFile multipartFile) {
    return startFileGeneration(productId, new MultipartFile[] {multipartFile});
  }

  public JsonResult<?> startFileGeneration(int productId, MultipartFile[] multipartFiles) {
    if (multipartFiles == null || multipartFiles.length == 0) {
      return ResultTool.fail(ResultCode.PARAM_NOT_COMPLETE);
    }
    List<MultipartFile> files = Arrays.stream(multipartFiles)
        .filter(Objects::nonNull)
        .toList();
    if (files.isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_COMPLETE);
    }
    for (MultipartFile multipartFile : files) {
      JsonResult<?> validateResult = validateUploadFile(productId, multipartFile);
      if (!validateResult.getSuccess()) {
        return validateResult;
      }
    }
    String taskId = UUID.randomUUID().toString();
    String progressFileName = files.size() == 1 ? files.get(0).getOriginalFilename()
        : files.size() + " 个文件";
    KnowledgeGraphicFileProgress progress =
        KnowledgeGraphicFileProgress.create(taskId, progressFileName);
    FileTask task = new FileTask(productId, progress);
    Path tempDir;
    try {
      tempDir = Files.createTempDirectory("kg-upload-");
    } catch (IOException e) {
      return ResultTool.fail(ResultCode.COMMON_FAIL);
    }
    try {
      List<UploadFile> uploadFiles = new ArrayList<>();
      for (int i = 0; i < files.size(); i++) {
        MultipartFile multipartFile = files.get(i);
        String originalFileName = multipartFile.getOriginalFilename();
        String extension = RagUtility.getFileExtension(originalFileName).toLowerCase(Locale.ROOT);
        Path tempFile = tempDir.resolve("upload-" + i + "." + extension);
        multipartFile.transferTo(tempFile.toFile());
        uploadFiles.add(new UploadFile(tempFile, originalFileName));
      }
      fileTasks.put(taskId, task);
      taskExecutor.execute(() -> {
        synchronized (task) {
          task.worker = Thread.currentThread();
        }
        try {
          processFileGenerationTask(productId, uploadFiles, tempDir, progress, task::checkRunning,
              Long.MAX_VALUE);
        } finally {
          synchronized (task) {
            task.worker = null;
          }
        }
      });
      return ResultTool.success(Map.of("taskId", taskId));
    } catch (IOException | RuntimeException e) {
      fileTasks.remove(taskId);
      deleteDirectory(tempDir);
      log.warn("Failed to stage knowledge graph upload", e);
      return ResultTool.fail(ResultCode.COMMON_FAIL);
    }
  }

  private JsonResult<?> validateUploadFile(int productId, MultipartFile multipartFile) {
    if (multipartFile == null || multipartFile.isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_COMPLETE);
    }
    if (productService.findAllById(productId).isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    String originalFileName = multipartFile.getOriginalFilename();
    if (originalFileName == null || originalFileName.isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_COMPLETE);
    }
    String extension = RagUtility.getFileExtension(originalFileName).toLowerCase(Locale.ROOT);
    if (!extension.equals("zip") && !RagUtility.isSupportedKnowledgeFile(originalFileName)) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return ResultTool.success();
  }

  public JsonResult<?> getFileGenerationProgress(String taskId) {
    FileTask task = fileTasks.get(taskId);
    if (task == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return ResultTool.success(task.progress.snapshot());
  }

  public JsonResult<?> cancelFileGeneration(int productId, String taskId) {
    FileTask task = fileTasks.get(taskId);
    if (task == null || task.productId != productId) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    task.cancel();
    return ResultTool.success(task.progress.snapshot());
  }

  /** Stage trusted, scoped sources before publishing an Agent task. No host paths are accepted. */
  public PreparedFiles prepareFiles(List<FileSource> sources, long maximumBytes)
      throws IOException {
    if (sources == null || sources.isEmpty() || sources.size() > 100 || maximumBytes < 1) {
      throw new IllegalArgumentException("Provide between 1 and 100 source files");
    }
    for (FileSource source : sources) {
      String filename = source.fileName();
      if (filename == null || filename.isBlank()
          || (!filename.toLowerCase(Locale.ROOT).endsWith(".zip")
              && !RagUtility.isSupportedKnowledgeFile(filename))) {
        throw new IllegalArgumentException("Unsupported knowledge graph file: " + filename);
      }
    }
    Path directory = Files.createTempDirectory("kg-agent-");
    try {
      List<UploadFile> staged = new ArrayList<>();
      for (int i = 0; i < sources.size(); i++) {
        FileSource source = sources.get(i);
        Path destination = directory.resolve("source-" + i + "."
            + RagUtility.getFileExtension(source.fileName()).toLowerCase(Locale.ROOT));
        try (InputStream input = source.content().getInputStream();
            OutputStream output = Files.newOutputStream(destination)) {
          long size = copyLimited(input, output, maximumBytes);
          if (size == 0) {
            throw new IllegalArgumentException("Source file is empty");
          }
        }
        staged.add(new UploadFile(destination, source.fileName()));
      }
      return new PreparedFiles(directory, staged, maximumBytes);
    } catch (IOException | RuntimeException e) {
      deleteDirectory(directory);
      throw e;
    }
  }

  public void generateFiles(int productId, PreparedFiles files,
      KnowledgeGraphicFileProgress progress, Runnable checkEnabled) {
    processFileGenerationTask(productId, files.files, files.directory, progress, checkEnabled,
        files.maximumBytes);
  }

  public record FileSource(String fileName, InputStreamSource content) {}

  public final class PreparedFiles implements AutoCloseable {
    private final Path directory;
    private final List<UploadFile> files;
    private final long maximumBytes;

    private PreparedFiles(Path directory, List<UploadFile> files, long maximumBytes) {
      this.directory = directory;
      this.files = files;
      this.maximumBytes = maximumBytes;
    }

    @Override
    public void close() {
      deleteDirectory(directory);
    }
  }

  private void processFileGenerationTask(int productId, List<UploadFile> uploadFiles, Path tempDir,
      KnowledgeGraphicFileProgress progress, Runnable checkEnabled, long maximumBytes) {
    // Keep the conversation id when an agent runs this task; tag standalone uploads by task.
    String usageChatId =
        LlmUsageContext.current() == null ? "kg-task:" + progress.getTaskId() : null;
    try (LlmUsageContext.Scope ignored =
        LlmUsageContext.open(productId, usageChatId, progress.usageAccumulator())) {
      LlmUsageContext.setContextWindowTokens(resolveContextWindowTokens(productId));
      processFileGenerationTaskInScope(productId, uploadFiles, tempDir, progress, checkEnabled,
          maximumBytes);
    }
  }

  private long resolveContextWindowTokens(int productId) {
    if (conversationMemoryPolicy == null) {
      return 0L;
    }
    try {
      return conversationMemoryPolicy.resolveForProduct(productId).contextWindowTokens();
    } catch (RuntimeException e) {
      return 0L;
    }
  }

  private void processFileGenerationTaskInScope(int productId, List<UploadFile> uploadFiles,
      Path tempDir, KnowledgeGraphicFileProgress progress, Runnable checkEnabled,
      long maximumBytes) {
    try {
      checkEnabled.run();
      progress.update("parsing", 5, "正在解析文件");
      List<SourceDocument> documents = new ArrayList<>();
      for (UploadFile uploadFile : uploadFiles) {
        checkEnabled.run();
        progress.update("parsing", 5, "正在解析文件：" + uploadFile.fileName());
        documents.addAll(parseSourceDocuments(uploadFile.path(), uploadFile.fileName(), tempDir,
            maximumBytes, checkEnabled));
      }
      if (documents.isEmpty()) {
        throw new IllegalArgumentException("没有可处理的文件内容");
      }
      List<ChunkDocument> chunks = new ArrayList<>();
      for (SourceDocument document : documents) {
        checkEnabled.run();
        List<String> textChunks = splitText(document.text());
        for (int i = 0; i < textChunks.size(); i++) {
          chunks.add(new ChunkDocument(document.fileName(), textChunks.get(i), i + 1,
              textChunks.size()));
        }
      }
      if (chunks.isEmpty()) {
        throw new IllegalArgumentException("没有可处理的文本内容");
      }
      progress.update("chunking", 10, "已完成文本分块，共 " + chunks.size() + " 个片段");
      LLM llm = llmDiyUtility.getDiyLlm(productId, llmName, "knowledgeGraphic");
      GraphMergeResult totalResult = new GraphMergeResult(0, 0);
      for (int i = 0; i < chunks.size(); i++) {
        checkEnabled.run();
        ChunkDocument chunk = chunks.get(i);
        int percent = 10 + (int) Math.floor((i * 80.0) / chunks.size());
        progress.updateChunk(chunk.fileName(), i + 1, chunks.size(), percent,
            "正在抽取图谱：" + chunk.fileName() + " (" + chunk.indexInFile() + "/"
                + chunk.totalInFile() + ")");
        totalResult = totalResult.add(generateSingleChunk(productId, chunk.text(), llm, true,
            false, checkEnabled));
        progress.updateMerged(totalResult.nodeCount(), totalResult.relationCount());
      }
      checkEnabled.run();
      if (totalResult.isEmpty()) {
        throw new IllegalStateException("未从文件中抽取到可写入的节点或关系");
      }
      progress.update("writing", 95, "正在写入图谱数据");
      GraphMergeResult persistedResult = getPersistedGraphResult(productId);
      if (persistedResult.isEmpty()) {
        throw new IllegalStateException("图谱数据已处理但写入后查询为空，请检查后端运行进程和数据库连接");
      }
      progress.complete("知识图谱生成完成，写入节点 " + totalResult.nodeCount() + " 个，关系 "
          + totalResult.relationCount() + " 个，当前图谱共 " + persistedResult.nodeCount()
          + " 个节点、" + persistedResult.relationCount() + " 条关系");
    } catch (Exception e) {
      if ("cancelled".equals(progress.snapshot().getStatus()))
        return;
      log.error("Knowledge graphic file generation failed", e);
      progress.fail("知识图谱生成失败：" + e.getMessage());
    } finally {
      deleteDirectory(tempDir);
    }
  }

  private List<SourceDocument> parseSourceDocuments(Path file, String fileName, Path tempDir)
      throws IOException {
    return parseSourceDocuments(file, fileName, tempDir, Long.MAX_VALUE, () -> {
    });
  }

  private List<SourceDocument> parseSourceDocuments(Path file, String fileName, Path tempDir,
      long maximumBytes, Runnable checkEnabled) throws IOException {
    String extension = RagUtility.getFileExtension(fileName).toLowerCase(Locale.ROOT);
    if (!extension.equals("zip")) {
      String text = RagUtility.parseFile(file.toFile());
      if (text == null || text.isBlank()) {
        return List.of();
      }
      return List.of(new SourceDocument(fileName, text));
    }
    List<SourceDocument> documents = new ArrayList<>();
    Path unzipDir = Files.createTempDirectory(tempDir, "zip-");
    Files.createDirectories(unzipDir);
    long extractedBytes = 0;
    int entryCount = 0;
    try (ZipInputStream zipInputStream = new ZipInputStream(Files.newInputStream(file))) {
      ZipEntry entry;
      while ((entry = zipInputStream.getNextEntry()) != null) {
        checkEnabled.run();
        if (maximumBytes != Long.MAX_VALUE && ++entryCount > 1000) {
          throw new IllegalArgumentException("ZIP contains too many entries");
        }
        String entryName = entry.getName();
        if (entry.isDirectory() || !RagUtility.isSupportedKnowledgeFile(entryName)) {
          extractedBytes += copyLimited(zipInputStream, OutputStream.nullOutputStream(),
              maximumBytes - extractedBytes);
          continue;
        }
        Path entryPath = unzipDir.resolve(entryName).normalize();
        if (!entryPath.startsWith(unzipDir)) {
          throw new IllegalArgumentException("zip 文件包含非法路径：" + entryName);
        }
        Files.createDirectories(entryPath.getParent());
        try (OutputStream output = Files.newOutputStream(entryPath)) {
          extractedBytes += copyLimited(zipInputStream, output, maximumBytes - extractedBytes);
        }
        String text = RagUtility.parseFile(entryPath.toFile());
        if (text != null && !text.isBlank()) {
          documents.add(new SourceDocument(entryName, text));
        }
      }
    }
    return documents;
  }

  private void generateFromText(int productId, String sourceText, boolean fileMode,
      boolean allowDelete, KnowledgeGraphicFileProgress progress) {
    List<String> chunks = splitText(sourceText);
    if (chunks.isEmpty()) {
      return;
    }
    LLM llm = llmDiyUtility.getDiyLlm(productId, llmName, "knowledgeGraphic");
    for (int i = 0; i < chunks.size(); i++) {
      if (progress != null) {
        int percent = 10 + (int) Math.floor((i * 80.0) / chunks.size());
        progress.updateChunk(progress.getFileName(), i + 1, chunks.size(), percent,
            "正在抽取图谱片段 " + (i + 1) + "/" + chunks.size());
      }
      generateSingleChunk(productId, chunks.get(i), llm, fileMode, allowDelete);
    }
  }

  private GraphMergeResult generateSingleChunk(int productId, String chunk, LLM llm,
      boolean fileMode,
      boolean allowDelete) {
    return generateSingleChunk(productId, chunk, llm, fileMode, allowDelete, () -> {
    });
  }

  private GraphMergeResult generateSingleChunk(int productId, String chunk, LLM llm,
      boolean fileMode, boolean allowDelete, Runnable checkEnabled) {
    checkEnabled.run();
    String systemPrompt = fileMode
        ? knowledgeGraphicPrompt.getKnowledgeGraphicExtractPrompt(productId)
        : knowledgeGraphicPrompt.getKnowledgeGraphicPrompt(productId);
    if (systemPrompt.length() > maxGraphicLength) {
      log.error("Knowledge Graphic extract error:\n{}", "Knowledge Graphic is too long.");
      return new GraphMergeResult(0, 0);
    }
    List<ModelMessage> messages = new ArrayList<>();
    GraphLimitContext limitContext = buildGraphLimitContext(productId);
    messages.add(new ModelMessage(ModelMessageRole.SYSTEM.value(), systemPrompt));
    messages.add(new ModelMessage(ModelMessageRole.USER.value(), buildChunkUserMessage(chunk,
        fileMode, allowDelete, systemPrompt, limitContext)));
    checkEnabled.run();
    JSONObject response = llm.jsonChat(String.valueOf(messages.get(1).getContent()), messages,
        false);
    checkEnabled.run();
    if (response == null || response.getJSONObject("action") == null) {
      return new GraphMergeResult(0, 0);
    }
    return process_llm_result(response.getJSONObject("action"), productId, allowDelete,
        limitContext, checkEnabled);
  }

  private String buildChunkUserMessage(String chunk, boolean fileMode, boolean allowDelete,
      String systemPrompt, GraphLimitContext limitContext) {
    String prefix = fileMode ? "Source text:\n" : "Current conversation:\n";
    return getUserMessage(systemPrompt).getContent() + "\n\n"
        + knowledgeGraphicPrompt.buildGraphLimitBlock(limitContext.currentNodeCount(),
            limitContext.currentRelationCount(), limitContext.expectedNodeLimit(), allowDelete)
        + "\n\n" + prefix + chunk;
  }

  private List<String> splitText(String text) {
    if (text == null || text.isBlank()) {
      return List.of();
    }
    int size = Math.max(1000, chunkChars);
    int overlap = Math.max(0, Math.min(chunkOverlapChars, size - 1));
    if (text.length() <= size) {
      return List.of(text);
    }
    List<String> chunks = new ArrayList<>();
    int start = 0;
    while (start < text.length()) {
      int end = Math.min(text.length(), start + size);
      chunks.add(text.substring(start, end));
      if (end >= text.length()) {
        break;
      }
      start = end - overlap;
    }
    return chunks;
  }

  private String buildConversationSource(String question, List<ModelMessage> memory) {
    StringBuilder sourceBuilder = new StringBuilder();
    for (ModelMessage message : memory) {
      sourceBuilder.append(message.getRole()).append(": ").append(message.getContent())
          .append("\n");
    }
    if (question != null && !question.isBlank()) {
      sourceBuilder.append(ModelMessageRole.USER.value()).append(": ").append(question);
    }
    return sourceBuilder.toString();
  }

  private GraphMergeResult process_llm_result(JSONObject jsonObject, int productId,
      boolean allowDelete, GraphLimitContext limitContext) {
    return process_llm_result(jsonObject, productId, allowDelete, limitContext, () -> {
    });
  }

  private GraphMergeResult process_llm_result(JSONObject jsonObject, int productId,
      boolean allowDelete, GraphLimitContext limitContext, Runnable checkEnabled) {
    KnowledgeGraphic graphic =
        normalizeGraphicJson(jsonObject).toJavaObject(KnowledgeGraphic.class);
    if (graphic.nodes == null) {
      graphic.nodes = new HashSet<>();
    }
    if (graphic.relations == null) {
      graphic.relations = new HashSet<>();
    }
    int currentNodeCount = limitContext.currentNodeCount();
    int nodeCount = 0;
    int relationCount = 0;
    for (KnowledgeGraphic.Node node : graphic.nodes) {
      checkEnabled.run();
      if (node.name == null || node.name.isBlank()) {
        continue;
      }
      String nodeAction = Optional.ofNullable(node.nodeAction).orElse("New");
      KnowledgeGraphicNodeEntity existingNode = getPersistedNode(node.name, productId);
      if (allowDelete && nodeAction.equalsIgnoreCase("Delete")) {
        if (existingNode != null && knowledgeGraphicService.deleteNode(existingNode.getId())
            .getSuccess()) {
          currentNodeCount = Math.max(0, currentNodeCount - 1);
        }
        continue;
      } else if (!allowDelete && nodeAction.equalsIgnoreCase("Delete")) {
        continue;
      }
      boolean newNode = existingNode == null;
      if (newNode && currentNodeCount >= limitContext.hardNodeLimit()) {
        log.debug(
            "Knowledge graph hard node limit reached, skip new node: productId={}, node={}, "
                + "hardLimit={}",
            productId, node.name, limitContext.hardNodeLimit());
        continue;
      }
      checkEnabled.run();
      KnowledgeGraphicNodeEntity nodeDb = (KnowledgeGraphicNodeEntity) knowledgeGraphicService
          .addNode(node.name, node.des, productId).getData();
      if (nodeDb != null) {
        if (newNode) {
          currentNodeCount++;
        }
        if (node.attributes != null) {
          checkEnabled.run();
          knowledgeGraphicService.addAttributes(node.attributes.stream().toList(), nodeDb.getId());
        }
        nodeCount++;
      }
    }
    for (KnowledgeGraphic.Relation relation : graphic.relations) {
      checkEnabled.run();
      if (relation.name == null || relation.from == null || relation.to == null
          || relation.name.isBlank() || relation.from.isBlank() || relation.to.isBlank()) {
        continue;
      }
      String relationAction = Optional.ofNullable(relation.relationAction).orElse("New");
      if (allowDelete && relationAction.equalsIgnoreCase("Delete")) {
        KnowledgeGraphicNodeEntity nodeFrom = (KnowledgeGraphicNodeEntity) knowledgeGraphicService
            .getNode(relation.from, productId).getData();
        KnowledgeGraphicNodeEntity nodeTo = (KnowledgeGraphicNodeEntity) knowledgeGraphicService
            .getNode(relation.to, productId).getData();
        if (nodeFrom != null && nodeTo != null) {
          knowledgeGraphicService.deleteRelationByFromAndTo(nodeFrom.getId(), nodeTo.getId());
        }
        continue;
      } else if (!allowDelete && relationAction.equalsIgnoreCase("Delete")) {
        continue;
      }
      JsonResult<?> result =
          knowledgeGraphicService.addRelation(relation.name, relation.from, relation.to, productId);
      if (result.getSuccess()) {
        relationCount++;
      }
    }
    return new GraphMergeResult(nodeCount, relationCount);
  }

  private JSONObject normalizeGraphicJson(JSONObject jsonObject) {
    JSONObject normalized = new JSONObject();
    normalized.put("nodes", normalizeNodes(jsonObject.getJSONArray("nodes")));
    normalized.put("relations", normalizeRelations(jsonObject.getJSONArray("relations")));
    return normalized;
  }

  private JSONArray normalizeNodes(JSONArray nodes) {
    Map<String, JSONObject> nodeMap = new LinkedHashMap<>();
    Map<String, LinkedHashSet<String>> nodeAttributesMap = new LinkedHashMap<>();
    JSONArray normalizedNodes = new JSONArray();
    if (nodes == null) {
      return normalizedNodes;
    }
    for (Object item : nodes) {
      if (!(item instanceof JSONObject node)) {
        continue;
      }
      String name = KnowledgeGraphicTextLimit
          .normalizeNodeName(firstText(node, "name", "label", "title", "entity"));
      if (name == null || name.isBlank()) {
        continue;
      }
      String des = KnowledgeGraphicTextLimit
          .normalizeText(firstText(node, "des", "description", "desc", "detail", "summary"));
      JSONObject normalizedNode = nodeMap.computeIfAbsent(name, key -> {
        JSONObject createdNode = new JSONObject();
        createdNode.put("name", key);
        createdNode.put("des", key);
        createdNode.put("attributes", new JSONArray());
        return createdNode;
      });
      if (isBetterDescription(des, normalizedNode.getString("des"), name)) {
        normalizedNode.put("des", des);
      }
      String nodeAction = firstText(node, "nodeAction", "action");
      if (nodeAction != null && !nodeAction.isBlank()) {
        normalizedNode.put("nodeAction", nodeAction);
      }
      LinkedHashSet<String> attributes = nodeAttributesMap.computeIfAbsent(name,
          key -> new LinkedHashSet<>());
      attributes.addAll(normalizeAttributesSet(node.getJSONArray("attributes")));
    }
    for (Map.Entry<String, JSONObject> entry : nodeMap.entrySet()) {
      JSONArray attributes = new JSONArray();
      attributes.addAll(nodeAttributesMap.getOrDefault(entry.getKey(), new LinkedHashSet<>()));
      entry.getValue().put("attributes", attributes);
      normalizedNodes.add(entry.getValue());
    }
    return normalizedNodes;
  }

  private JSONArray normalizeRelations(JSONArray relations) {
    Map<String, JSONObject> relationMap = new LinkedHashMap<>();
    JSONArray normalizedRelations = new JSONArray();
    if (relations == null) {
      return normalizedRelations;
    }
    for (Object item : relations) {
      if (!(item instanceof JSONObject relation)) {
        continue;
      }
      String name = KnowledgeGraphicTextLimit
          .normalizeText(firstText(relation, "name", "des", "description", "relation", "type"));
      String from = KnowledgeGraphicTextLimit
          .normalizeNodeName(firstText(relation, "from", "source", "sourceNode", "start"));
      String to = KnowledgeGraphicTextLimit
          .normalizeNodeName(firstText(relation, "to", "target", "targetNode", "end"));
      if (name == null || from == null || to == null || name.isBlank() || from.isBlank()
          || to.isBlank()) {
        continue;
      }
      String relationKey = from + "\u0000" + to;
      JSONObject normalizedRelation = relationMap.computeIfAbsent(relationKey, key -> {
        JSONObject createdRelation = new JSONObject();
        createdRelation.put("name", name);
        createdRelation.put("from", from);
        createdRelation.put("to", to);
        return createdRelation;
      });
      if (isBetterDescription(name, normalizedRelation.getString("name"), null)) {
        normalizedRelation.put("name", name);
      }
      String relationAction = firstText(relation, "relationAction", "action");
      if (relationAction != null && !relationAction.isBlank()) {
        normalizedRelation.put("relationAction", relationAction);
      }
    }
    normalizedRelations.addAll(relationMap.values());
    return normalizedRelations;
  }

  private JSONArray normalizeAttributes(JSONArray attributes) {
    JSONArray normalizedAttributes = new JSONArray();
    normalizedAttributes.addAll(normalizeAttributesSet(attributes));
    return normalizedAttributes;
  }

  private Set<String> normalizeAttributesSet(JSONArray attributes) {
    Set<String> normalizedAttributes = new LinkedHashSet<>();
    if (attributes == null) {
      return normalizedAttributes;
    }
    for (Object item : attributes) {
      if (item == null) {
        continue;
      }
      String attribute = KnowledgeGraphicTextLimit.normalizeText(String.valueOf(item));
      if (attribute != null && !attribute.isBlank()) {
        normalizedAttributes.add(attribute);
      }
    }
    return normalizedAttributes;
  }

  private boolean isBetterDescription(String candidate, String current, String fallback) {
    if (candidate == null || candidate.isBlank()) {
      return false;
    }
    if (current == null || current.isBlank()) {
      return true;
    }
    if (fallback != null && current.equals(fallback) && !candidate.equals(fallback)) {
      return true;
    }
    return candidate.length() > current.length();
  }

  private String firstText(JSONObject object, String... keys) {
    for (String key : keys) {
      String value = object.getString(key);
      if (value != null && !value.isBlank()) {
        return value.trim();
      }
    }
    return null;
  }

  private GraphLimitContext buildGraphLimitContext(int productId) {
    GraphMergeResult graphResult = getPersistedGraphResult(productId);
    int expectedNodeLimit = getExpectedNodeLimit(productId);
    int hardNodeLimit = getHardNodeLimit(productId);
    return new GraphLimitContext(graphResult.nodeCount(), graphResult.relationCount(),
        expectedNodeLimit, hardNodeLimit);
  }

  private int getExpectedNodeLimit(int productId) {
    return getNodeLimit(productId, EXPECTED_NODE_LIMIT_CONFIG_KEY, DEFAULT_EXPECTED_NODE_LIMIT);
  }

  private int getHardNodeLimit(int productId) {
    return getNodeLimit(productId, HARD_NODE_LIMIT_CONFIG_KEY, DEFAULT_HARD_NODE_LIMIT);
  }

  private int getNodeLimit(int productId, String configKey, int defaultValue) {
    String value = userConfigService.getConfigValue(productId, configKey);
    if (value == null || value.isBlank()) {
      return defaultValue;
    }
    try {
      int limit = Integer.parseInt(value.trim());
      if (limit < 0) {
        return defaultValue;
      }
      return Math.min(MAX_NODE_LIMIT, limit);
    } catch (NumberFormatException e) {
      log.warn("Invalid knowledge graph node limit config: productId={}, key={}, value={}",
          productId, configKey, value);
      return defaultValue;
    }
  }

  private KnowledgeGraphicNodeEntity getPersistedNode(String name, int productId) {
    JsonResult<?> result = knowledgeGraphicService.getNode(name, productId);
    if (result == null || !result.getSuccess()
        || !(result.getData()instanceof KnowledgeGraphicNodeEntity node)) {
      return null;
    }
    return node;
  }

  private GraphMergeResult getPersistedGraphResult(int productId) {
    JsonResult<?> result = knowledgeGraphicService.getKnowledgeGraphicByProductId(productId);
    if (result == null || !result.getSuccess()
        || !(result.getData()instanceof KnowledgeGraphic graphic)) {
      return new GraphMergeResult(0, 0);
    }
    return new GraphMergeResult(
        graphic.nodes == null ? 0 : graphic.nodes.size(),
        graphic.relations == null ? 0 : graphic.relations.size());
  }

  private void deleteDirectory(Path path) {
    if (path == null || !Files.exists(path)) {
      return;
    }
    try (var stream = Files.walk(path)) {
      stream.sorted(Comparator.reverseOrder())
          .forEach(item -> {
            try {
              Files.deleteIfExists(item);
            } catch (IOException e) {
              log.warn("Failed to delete temp file: {}", item);
            }
          });
    } catch (IOException e) {
      log.warn("Failed to clean temp directory: {}", path);
    }
  }

  private long copyLimited(InputStream input, OutputStream output, long maximum)
      throws IOException {
    long total = 0;
    byte[] buffer = new byte[8192];
    int count;
    while ((count = input.read(buffer)) != -1) {
      if (count > maximum - total) {
        throw new IllegalArgumentException("Source or extracted ZIP exceeds file size limit");
      }
      output.write(buffer, 0, count);
      total += count;
    }
    return total;
  }

  private record SourceDocument(String fileName, String text) {}

  private record ChunkDocument(String fileName, String text, int indexInFile, int totalInFile) {}

  private record UploadFile(Path path, String fileName) {}

  private record GraphLimitContext(int currentNodeCount, int currentRelationCount,
      int expectedNodeLimit, int hardNodeLimit) {
    int remainingNewNodes() {
      return Math.max(0, expectedNodeLimit - currentNodeCount);
    }

    boolean canAddNode() {
      return remainingNewNodes() > 0;
    }
  }

  private record GraphMergeResult(int nodeCount, int relationCount) {
    GraphMergeResult add(GraphMergeResult other) {
      return new GraphMergeResult(nodeCount + other.nodeCount,
          relationCount + other.relationCount);
    }

    boolean isEmpty() {
      return nodeCount == 0 && relationCount == 0;
    }
  }
}
