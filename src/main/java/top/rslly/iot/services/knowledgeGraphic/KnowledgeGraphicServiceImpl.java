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
package top.rslly.iot.services.knowledgeGraphic;

import com.alibaba.fastjson.JSON;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import dev.langchain4j.store.embedding.filter.Filter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.w3c.dom.Text;
import top.rslly.iot.dao.*;
import top.rslly.iot.models.*;
import top.rslly.iot.param.request.KnowledgeGraphicAttribute;
import top.rslly.iot.param.request.KnowledgeGraphicNode;
import top.rslly.iot.param.request.KnowledgeGraphicRelation;
import top.rslly.iot.param.request.MetaData;
import top.rslly.iot.services.knowledgeGraphic.dbo.KnowledgeGraphic;
import top.rslly.iot.utility.KnowledgeGraphicTextLimit;
import top.rslly.iot.utility.result.JsonResult;
import top.rslly.iot.utility.result.ResultCode;
import top.rslly.iot.utility.result.ResultTool;
import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collector;
import java.util.stream.Collectors;

@Service
@Slf4j
public class KnowledgeGraphicServiceImpl implements KnowledgeGraphicService {
  @Autowired
  private ProductRepository productRepository;

  @Autowired
  @Qualifier("taskExecutor")
  private TaskExecutor taskExecutor;

  @Autowired
  private KnowledgeGraphicNodeRepository knowledgeGraphicNodeRepository;

  @Autowired
  private KnowledgeGraphicAttributeRepository knowledgeGraphicAttributeRepository;

  @Autowired
  private KnowledgeGraphicRelationRepository knowledgeGraphicRelationRepository;

  @Autowired
  private KnowledgeGraphicSearchCountRepository knowledgeGraphicSearchCountRepository;

  @Autowired
  private EmbeddingModel embeddingModel;

  @Autowired
  private EmbeddingStore<TextSegment> embeddingStore;

  private static final int QUERY_MAX_MATCHES = 2;
  private static final double EXPLICIT_QUERY_MIN_SCORE = 0.6D;
  private static final int EXPLICIT_QUERY_MAX_DEPTH = 6;
  private static final int MAX_CACHED_PRODUCTS = 4096;
  private static final int MAX_CACHED_ENTITY_TERMS = 5000;
  private static final String MODE_KEYWORD = "keyword";
  private static final String MODE_ALWAYS = "always";
  private static final String MODE_OFF = "off";
  private static final String DEFAULT_TRIGGER_KEYWORDS =
      "知识图谱,图谱,记得,还记得,之前说,上次,回忆,档案,资料,喜欢什么,忌口,过敏,关系,knowledge graph,remember";

  private record ProductGraphIndex(boolean empty, List<String> entityTerms, long expiresAtMs) {}

  private record CachedLimits(KnowledgeGraphicContextQuery.Limits limits, long expiresAtMs) {}

  private final ConcurrentHashMap<Integer, ProductGraphIndex> productGraphIndexCache =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<Integer, CachedLimits> productLimitsCache =
      new ConcurrentHashMap<>();

  /**
   * Per-turn prompt injection. Chroma score is (1 + cosine) / 2; with bge-small-zh unrelated chat
   * scored up to 0.77 and relevant questions from 0.79, so 0.6 (cosine 0.2) matched everything.
   */
  @Value("${ai.knowledge_graphic.query.mode:keyword}")
  private String contextQueryMode = MODE_KEYWORD;
  @Value("${ai.knowledge_graphic.query.index-cache-ttl-ms:60000}")
  private long productIndexTtlMs = 60_000L;
  @Value("${ai.knowledge_graphic.query.trigger-keywords:" + DEFAULT_TRIGGER_KEYWORDS + "}")
  private String triggerKeywordsConfig = DEFAULT_TRIGGER_KEYWORDS;
  @Value("${ai.knowledge_graphic.query.min-score:0.78}")
  private double contextMinScore = 0.78D;
  @Value("${ai.knowledge_graphic.query.max-depth:1}")
  private int contextMaxDepth = 1;
  @Value("${ai.knowledge_graphic.query.max-neighbors:10}")
  private int contextMaxNeighbors = 10;
  @Value("${ai.knowledge_graphic.query.max-chars:1500}")
  private int contextMaxChars = 1500;

  @Autowired
  private UserConfigRepository userConfigRepository;

  @Async("taskExecutor")
  public void embeddingNode(int productId, long nodeId, String nodeDes) {
    Embedding embedding = embeddingModel.embed(nodeDes).content();
    Map<String, String> metaDataMap = new HashMap<>();
    metaDataMap.put("kgNodeId", String.valueOf(nodeId));
    metaDataMap.put("kgProductId", String.valueOf(productId));
    Metadata metaData = Metadata.from(metaDataMap);
    TextSegment segment = TextSegment.from(nodeDes, metaData);
    log.info("embeddingNode: productId={}, nodeId={}", productId, nodeId);
    embeddingStore.add(embedding, segment);
  }

  @Async("taskExecutor")
  @Transactional(rollbackFor = Exception.class)
  public void clearNode(int productId) {
    KnowledgeGraphicSearchCountEntity searchCount =
        knowledgeGraphicSearchCountRepository.getTopByProductId(productId);
    // Record how many epoches this product has been chat with
    if (searchCount == null) {
      searchCount = new KnowledgeGraphicSearchCountEntity();
      searchCount.setProductId(productId);
      searchCount.setCount(0);
    }
    searchCount.setCount(searchCount.getCount() + 1);
    knowledgeGraphicSearchCountRepository.save(searchCount);
    // Get user config of "forget clear epoch", when this epoch is reached, program should start to
    // clear(or "forget") some nodes that have not been used for a long time
    UserConfigEntity knowledgeGraphicForgetClearEpoch =
        userConfigRepository.getTopByProductIdAndName(productId, "knowledge_graph.forget.epoch");
    // Default forget epoch
    int forgetEpoch = 10;
    if (knowledgeGraphicForgetClearEpoch != null) {
      // Notice when `forgetEpoch` less than 4 will never forget any nodes
      forgetEpoch = Integer.parseInt(knowledgeGraphicForgetClearEpoch.getValue());
    }
    if (forgetEpoch <= 3)
      return;
    int limitThreshold = (int) Math.ceil(3 * Math.log(forgetEpoch + 2) - 5);
    if (searchCount.getCount() <= forgetEpoch)
      return;
    List<KnowledgeGraphicNodeEntity> nodes =
        knowledgeGraphicNodeRepository.findAllByProductId(productId);
    // threshold_hits = 3 * log(Count + 2) - 5
    for (KnowledgeGraphicNodeEntity node : nodes) {
      int count = forgetEpoch - node.getCreateEpoch();
      int threshold_hits = (int) Math.ceil(3 * Math.log(count + 2) - 5);
      if (node.getHitTimes() + node.getSearchTimes() < threshold_hits) {
        this.deleteNode(node.getId());
      } else {
        // Reset node status
        node.setCreateEpoch(0);
        // Notice that this node could be important for user, if `forgetEpoch` less than 9,
        // it will not being forgotten, so it could be easily keep when user hit it after clear
        if (limitThreshold <= 0) {
          node.setHitTimes(0);
        } else {
          node.setHitTimes(limitThreshold - 1);
        }
        node.setSearchTimes(0);
        knowledgeGraphicNodeRepository.save(node);
      }
    }
    searchCount.setCount(0);
    knowledgeGraphicSearchCountRepository.save(searchCount);
  }

  public String queryKnowledgeGraphic(String query, int productId) {
    if (query == null || query.isBlank()) {
      return null;
    }
    String mode = normalizedContextQueryMode();
    if (MODE_OFF.equals(mode)) {
      return null;
    }
    ProductGraphIndex graphIndex = getProductGraphIndex(productId);
    if (graphIndex.empty()) {
      return null;
    }
    if (MODE_KEYWORD.equals(mode) && !matchesFastFilter(query, graphIndex)) {
      return null;
    }
    KnowledgeGraphicContextQuery.Limits limits = cachedContextQueryLimits(productId);
    List<KnowledgeGraphicNodeEntity> matchedNodes =
        matchNodes(query, productId, limits.minScore());
    if (matchedNodes == null || matchedNodes.isEmpty()) {
      return null;
    }
    try {
      KnowledgeGraphicContextQuery.Result result =
          KnowledgeGraphicContextQuery.build(matchedNodes, limits, contextGraphAccess());
      recordContextUse(matchedNodes, result.includedNodes());
      return JSON.toJSONString(result.graphic());
    } catch (Exception e) {
      log.warn("queryKnowledgeGraphic context build failed, productId={}, query={}, reason={}",
          productId, safeQueryLog(query), e.getMessage());
      return null;
    }
  }

  private String normalizedContextQueryMode() {
    if (contextQueryMode == null || contextQueryMode.isBlank()) {
      return MODE_KEYWORD;
    }
    String normalized = contextQueryMode.trim().toLowerCase(Locale.ROOT);
    if (MODE_ALWAYS.equals(normalized) || MODE_OFF.equals(normalized)) {
      return normalized;
    }
    return MODE_KEYWORD;
  }

  private ProductGraphIndex getProductGraphIndex(int productId) {
    long now = System.currentTimeMillis();
    ProductGraphIndex cached = productGraphIndexCache.get(productId);
    if (cached != null && cached.expiresAtMs() > now) {
      return cached;
    }
    List<KnowledgeGraphicNodeEntity> nodes =
        knowledgeGraphicNodeRepository.findAllByProductId(productId);
    ProductGraphIndex built;
    long ttl = Math.max(0L, productIndexTtlMs);
    if (nodes == null || nodes.isEmpty()) {
      built = new ProductGraphIndex(true, Collections.emptyList(), now + ttl);
    } else {
      LinkedHashSet<String> terms = new LinkedHashSet<>();
      for (KnowledgeGraphicNodeEntity node : nodes) {
        if (terms.size() >= MAX_CACHED_ENTITY_TERMS) {
          break;
        }
        if (node == null || node.getName() == null) {
          continue;
        }
        String term = node.getName().trim().toLowerCase(Locale.ROOT);
        if (isValidFilterTerm(term)) {
          terms.add(term);
        }
      }
      built = new ProductGraphIndex(false, List.copyOf(terms), now + ttl);
    }
    if (ttl > 0L) {
      if (productGraphIndexCache.size() >= MAX_CACHED_PRODUCTS) {
        productGraphIndexCache.clear();
      }
      productGraphIndexCache.put(productId, built);
    }
    return built;
  }

  private boolean isValidFilterTerm(String term) {
    if (term.isEmpty()) {
      return false;
    }
    if (term.length() >= 2) {
      return true;
    }
    // Avoid matching single ASCII letters/digits like "a" or "1", while allowing single CJK terms.
    return term.charAt(0) > 0x7F;
  }

  private boolean matchesFastFilter(String query, ProductGraphIndex graphIndex) {
    String normalizedQuery = query.trim().toLowerCase(Locale.ROOT);
    for (String entityTerm : graphIndex.entityTerms()) {
      if (normalizedQuery.contains(entityTerm)) {
        return true;
      }
    }
    if (triggerKeywordsConfig != null && !triggerKeywordsConfig.isBlank()) {
      String[] keywords = triggerKeywordsConfig.split(",");
      for (String rawKeyword : keywords) {
        String keyword = rawKeyword.trim().toLowerCase(Locale.ROOT);
        if (!keyword.isEmpty() && normalizedQuery.contains(keyword)) {
          return true;
        }
      }
    }
    return false;
  }

  private KnowledgeGraphicContextQuery.Limits cachedContextQueryLimits(int productId) {
    long ttl = Math.max(0L, productIndexTtlMs);
    if (ttl == 0L) {
      return contextQueryLimits(productId);
    }
    long now = System.currentTimeMillis();
    CachedLimits cached = productLimitsCache.get(productId);
    if (cached != null && cached.expiresAtMs() > now) {
      return cached.limits();
    }
    KnowledgeGraphicContextQuery.Limits limits = contextQueryLimits(productId);
    if (productLimitsCache.size() >= MAX_CACHED_PRODUCTS) {
      productLimitsCache.clear();
    }
    productLimitsCache.put(productId, new CachedLimits(limits, now + ttl));
    return limits;
  }

  void invalidateProductGraphIndex(int productId) {
    productGraphIndexCache.remove(productId);
    productLimitsCache.remove(productId);
  }

  @Override
  public JsonResult<?> queryKnowledgeGraphicJsonResult(String query, int productId) {
    KnowledgeGraphic knowledgeGraphic = queryKnowledgeGraphicData(query, productId);
    if (knowledgeGraphic == null) {
      return ResultTool.fail(ResultCode.COMMON_FAIL);
    }
    return ResultTool.success(knowledgeGraphic);
  }

  /** Explicit graph lookups (API, graph agent tool) keep the original wide recall. */
  private KnowledgeGraphic queryKnowledgeGraphicData(String query, int productId) {
    if (query == null || query.isBlank() || getProductGraphIndex(productId).empty()) {
      return null;
    }
    List<KnowledgeGraphicNodeEntity> matchedNodes =
        matchNodes(query, productId, EXPLICIT_QUERY_MIN_SCORE);
    if (matchedNodes == null || matchedNodes.isEmpty()) {
      return null;
    }
    KnowledgeGraphic knowledgeGraphic = new KnowledgeGraphic();
    for (KnowledgeGraphicNodeEntity node : matchedNodes) {
      try {
        KnowledgeGraphic temp = (KnowledgeGraphic) this
            .getKnowledgeGraphic(node, EXPLICIT_QUERY_MAX_DEPTH).getData();
        knowledgeGraphic.nodes.addAll(temp.nodes);
        knowledgeGraphic.relations.addAll(temp.relations);
      } catch (Exception e) {
        return null;
      }
    }
    return knowledgeGraphic;
  }

  /** @return null when retrieval itself failed, empty when nothing passed {@code minScore} */
  private List<KnowledgeGraphicNodeEntity> matchNodes(String query, int productId,
      double minScore) {
    List<EmbeddingMatch<TextSegment>> matches;
    try {
      Filter filterByProductId = metadataKey("kgProductId").isEqualTo(String.valueOf(productId));
      Embedding queryEmbedding = embeddingModel.embed(query).content();
      var searchResult = EmbeddingSearchRequest.builder()
          .queryEmbedding(queryEmbedding)
          .filter(filterByProductId)
          .minScore(minScore)
          .maxResults(QUERY_MAX_MATCHES)
          .build();
      matches = embeddingStore.search(searchResult).matches();
    } catch (Exception e) {
      log.warn("queryKnowledgeGraphic degraded, productId={}, query={}, reason={}",
          productId, safeQueryLog(query), e.getMessage());
      return null;
    }
    List<KnowledgeGraphicNodeEntity> nodes = new ArrayList<>();
    for (EmbeddingMatch<TextSegment> match : matches) {
      try {
        long nodeId = match.embedded().metadata().getLong("kgNodeId");
        log.debug("knowledge graph match productId={}, nodeId={}, score={}", productId, nodeId,
            match.score());
        knowledgeGraphicNodeRepository.findById(nodeId).ifPresent(nodes::add);
      } catch (Exception e) {
        log.warn("skip knowledge graph match, productId={}, reason={}", productId,
            e.getMessage());
      }
    }
    return nodes;
  }

  KnowledgeGraphicContextQuery.Limits contextQueryLimits(int productId) {
    double minScore = readQueryConfig(productId, "knowledge_graph.query.min_score",
        contextMinScore, Double::parseDouble);
    int maxDepth = readQueryConfig(productId, "knowledge_graph.query.max_depth",
        contextMaxDepth, Integer::parseInt);
    int maxNeighbors = readQueryConfig(productId, "knowledge_graph.query.max_neighbors",
        contextMaxNeighbors, Integer::parseInt);
    int maxChars = readQueryConfig(productId, "knowledge_graph.query.max_chars",
        contextMaxChars, Integer::parseInt);
    return new KnowledgeGraphicContextQuery.Limits(
        Math.max(0D, Math.min(1D, minScore)),
        Math.max(0, Math.min(5, maxDepth)),
        Math.max(0, Math.min(50, maxNeighbors)),
        Math.max(200, Math.min(20_000, maxChars)));
  }

  private <T> T readQueryConfig(int productId, String key, T defaultValue,
      Function<String, T> parser) {
    try {
      UserConfigEntity config = userConfigRepository.getTopByProductIdAndName(productId, key);
      if (config == null || config.getValue() == null || config.getValue().isBlank()) {
        return defaultValue;
      }
      return parser.apply(config.getValue().trim());
    } catch (Exception e) {
      log.warn("invalid knowledge graph query config, productId={}, key={}", productId, key);
      return defaultValue;
    }
  }

  private KnowledgeGraphicContextQuery.GraphAccess contextGraphAccess() {
    return new KnowledgeGraphicContextQuery.GraphAccess() {
      @Override
      public List<KnowledgeGraphicRelationEntity> outgoing(long nodeId) {
        return knowledgeGraphicRelationRepository.getAllByFrom(nodeId);
      }

      @Override
      public KnowledgeGraphicNodeEntity node(long nodeId) {
        return getNodeById(nodeId);
      }

      @Override
      public List<KnowledgeGraphicAttributeEntity> attributes(long nodeId) {
        return knowledgeGraphicAttributeRepository.getAllByBelong(nodeId);
      }
    };
  }

  /** Hit/search counters feed the forget policy, so only nodes actually injected are counted. */
  private void recordContextUse(List<KnowledgeGraphicNodeEntity> matchedNodes,
      List<KnowledgeGraphicNodeEntity> includedNodes) {
    try {
      for (KnowledgeGraphicNodeEntity node : matchedNodes) {
        node.setHitTimes(node.getHitTimes() + 1);
      }
      for (KnowledgeGraphicNodeEntity node : includedNodes) {
        node.setSearchTimes(node.getSearchTimes() + 1);
      }
      knowledgeGraphicNodeRepository.saveAll(includedNodes);
    } catch (Exception e) {
      log.warn("record knowledge graph usage failed: {}", e.getMessage());
    }
  }

  private String safeQueryLog(String query) {
    if (query == null) {
      return "";
    }
    String normalized = query.replace("\r", " ").replace("\n", " ").trim();
    if (normalized.length() > 80) {
      return normalized.substring(0, 80) + "...";
    }
    return normalized;
  }

  @Async("taskExecutor")
  public void deleteKnowledgeGraphicNodeEmbedding(long nodeId) {
    Filter filter = metadataKey("kgNodeId").isEqualTo(String.valueOf(nodeId));
    embeddingStore.removeAll(filter);
  }

  @Async("taskExecutor")
  public void deleteKnowledgeGraphicNodesEmbedding(int productId) {
    Filter filter = metadataKey("kgProductId").isEqualTo(String.valueOf(productId));
    embeddingStore.removeAll(filter);
  }

  @Async("taskExecutor")
  public void updateKnowledgeGraphicNodeEmbedding(KnowledgeGraphicNodeEntity node) {
    Filter filterNodeId = metadataKey("kgNodeId").isEqualTo(String.valueOf(node.getId()));
    Filter filterProductId =
        metadataKey("kgProductId").isEqualTo(String.valueOf(node.getProductId())).and(filterNodeId);
    embeddingStore.removeAll(filterProductId);
    this.embeddingNode(node.getProductId(), node.getId(), node.getDes());
  }

  @Override
  public JsonResult<?> getKnowledgeGraphic(KnowledgeGraphicNodeEntity rootNode, int maxDepth) {
    if (rootNode == null || maxDepth <= 0) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }

    if (maxDepth >= 20) {
      // Too deep will cause performance problem.
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }

    // Update start node hit count.
    rootNode.setHitTimes(rootNode.getHitTimes() + 1);
    knowledgeGraphicNodeRepository.save(rootNode);

    KnowledgeGraphic knowledgeGraphic = new KnowledgeGraphic();

    // Record visited node IDs for self-loop detection and deduplication.
    Set<Long> visitedNodeIds = new HashSet<>();

    // BFS queue.
    Queue<KnowledgeGraphicNodeEntity> queue = new ArrayDeque<>();

    // Add root node.
    visitedNodeIds.add(rootNode.getId());
    queue.offer(rootNode);

    // Add root node to knowledge graph.
    knowledgeGraphic.addNode(
        rootNode.getName(),
        rootNode.getDes());

    int depth = 0;

    // BFS layer traversal.
    while (!queue.isEmpty() && depth < maxDepth) {

      // Number of nodes in the current layer.
      int levelSize = queue.size();

      for (int i = 0; i < levelSize; i++) {

        // poll() is used because levelSize guarantees
        // that the current layer has this many nodes.
        KnowledgeGraphicNodeEntity node = queue.poll();

        if (node == null) {
          continue;
        }

        // Update node search count.
        node.setSearchTimes(node.getSearchTimes() + 1);
        knowledgeGraphicNodeRepository.save(node);

        // Get outgoing relations.
        List<KnowledgeGraphicRelationEntity> relationList =
            knowledgeGraphicRelationRepository.getAllByFrom(node.getId());

        for (KnowledgeGraphicRelationEntity relation : relationList) {

          KnowledgeGraphicNodeEntity to =
              this.getNodeById(relation.getTo());

          // Avoid NullPointerException if target node does not exist.
          if (to == null) {
            log.warn(
                "Skipping knowledge graph relation with missing target node: productId={}, relationId={}, fromNodeId={}, toNodeId={}",
                node.getProductId(), relation.getId(), relation.getFrom(), relation.getTo());
            continue;
          }

          // Always add the relation.
          // Even if the target node has already been visited,
          // the edge itself should not be lost.
          knowledgeGraphic.addRelation(
              node.getName(),
              relation.getDes(),
              to.getName());

          // Self-loop or already visited node.
          if (visitedNodeIds.contains(to.getId())) {
            continue;
          }

          // Mark node as visited.
          visitedNodeIds.add(to.getId());

          // Add new node to BFS queue.
          queue.offer(to);

          // Add new node to knowledge graph.
          knowledgeGraphic.addNode(
              to.getName(),
              to.getDes());
        }

        // Get attributes of current node.
        List<KnowledgeGraphicAttributeEntity> attributes =
            knowledgeGraphicAttributeRepository.getAllByBelong(node.getId());

        for (KnowledgeGraphicAttributeEntity attribute : attributes) {
          knowledgeGraphic.addAttribute(
              node.getName(),
              attribute.getName());
        }
      }

      // Move to next BFS layer.
      depth++;
    }

    return ResultTool.success(knowledgeGraphic);
  }

  @Override
  public String getKnowledgeGraphicJSON(int productId) {
    JsonResult<?> graphic = this.getKnowledgeGraphicByProductId(productId);
    if (null == graphic || !graphic.getSuccess())
      return "";
    KnowledgeGraphic knowledgeGraphic = (KnowledgeGraphic) graphic.getData();
    if (knowledgeGraphic == null)
      return "";
    return JSON.toJSONString(knowledgeGraphic);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> importKnowledgeGraphic(int productId, MultipartFile file) {
    if (file == null || file.isEmpty() || file.getOriginalFilename() == null
        || !file.getOriginalFilename().toLowerCase(Locale.ROOT).endsWith(".json")) {
      return importFailure(ResultCode.PARAM_NOT_VALID, "请选择非空的 JSON 格式知识图谱文件");
    }
    KnowledgeGraphicImport graph;
    try (var input = file.getInputStream()) {
      graph = KnowledgeGraphicImport.read(input);
    } catch (IllegalArgumentException e) {
      return importFailure(ResultCode.PARAM_NOT_VALID, e.getMessage());
    } catch (IOException e) {
      return importFailure(ResultCode.PARAM_NOT_VALID, "无法读取知识图谱，请检查 JSON 文件格式");
    }

    // An empty graph has no node row to lock. Serialize imports on the product instead.
    if (productRepository.findLockedById(productId).isEmpty()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    if (knowledgeGraphicNodeRepository.existsByProductId(productId)) {
      return importFailure(ResultCode.ENTITY_EXIST, "当前知识图谱已有数据，仅支持向空知识图谱导入");
    }

    KnowledgeGraphicSearchCountEntity searchCount =
        knowledgeGraphicSearchCountRepository.getTopByProductId(productId);
    int epoch = searchCount == null ? 0 : searchCount.getCount();
    Map<String, Long> nodeIds = new LinkedHashMap<>();
    graph.nodes().forEach((name, data) -> {
      KnowledgeGraphicNodeEntity node = new KnowledgeGraphicNodeEntity();
      node.setProductId(productId);
      node.setName(name);
      node.setDes(data.description());
      node.setCreateEpoch(epoch);
      long id = knowledgeGraphicNodeRepository.save(node).getId();
      nodeIds.put(name, id);
      for (String attributeName : data.attributes()) {
        KnowledgeGraphicAttributeEntity attribute = new KnowledgeGraphicAttributeEntity();
        attribute.setBelong(id);
        attribute.setName(attributeName);
        knowledgeGraphicAttributeRepository.save(attribute);
      }
    });
    for (var data : graph.relations()) {
      KnowledgeGraphicRelationEntity relation = new KnowledgeGraphicRelationEntity();
      relation.setFrom(nodeIds.get(data.from()));
      relation.setTo(nodeIds.get(data.to()));
      relation.setDes(data.name());
      knowledgeGraphicRelationRepository.save(relation);
    }

    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override
      public void afterCommit() {
        invalidateProductGraphIndex(productId);
        try {
          taskExecutor.execute(() -> indexImportedNodes(productId, nodeIds.values()));
        } catch (RuntimeException e) {
          log.error("Cannot schedule imported graph embedding for product {}", productId, e);
        }
      }
    });
    return ResultTool.success();
  }

  private JsonResult<?> importFailure(ResultCode code, String message) {
    JsonResult<?> result = ResultTool.fail(code);
    result.setErrorMsg(message);
    return result;
  }

  private void indexImportedNodes(int productId, Collection<Long> ids) {
    for (long id : ids) {
      try {
        // The graph may have been cleared or edited since the import committed.
        knowledgeGraphicNodeRepository.findById(id)
            .filter(node -> node.getProductId() == productId)
            .ifPresent(this::updateKnowledgeGraphicNodeEmbedding);
      } catch (RuntimeException e) {
        log.error("Cannot index imported graph node {} for product {}", id, productId, e);
      }
    }
  }

  @Override
  public JsonResult<?> getKnowledgeGraphicByNodeId(long id, int maxDepth) {
    KnowledgeGraphicNodeEntity node = knowledgeGraphicNodeRepository.findById(id).orElse(null);
    if (node == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return this.getKnowledgeGraphic(node, maxDepth);
  }

  @Override
  public JsonResult<?> getKnowledgeGraphicByProductId(int productId) {
    List<KnowledgeGraphicNodeEntity> nodes =
        knowledgeGraphicNodeRepository.findAllByProductId(productId);
    KnowledgeGraphic knowledgeGraphic = new KnowledgeGraphic();
    if (nodes.isEmpty())
      return ResultTool.success(knowledgeGraphic);
    for (KnowledgeGraphicNodeEntity node : nodes) {
      knowledgeGraphic.addNode(node.getName(), node.getDes());
      List<KnowledgeGraphicRelationEntity> outR =
          knowledgeGraphicRelationRepository.getAllByFrom(node.getId());
      for (KnowledgeGraphicRelationEntity relation : outR) {
        KnowledgeGraphicNodeEntity to = this.getNodeById(relation.getTo());
        knowledgeGraphic.addRelation(node.getName(), relation.getDes(), to.getName());
      }
      List<KnowledgeGraphicAttributeEntity> attributes =
          knowledgeGraphicAttributeRepository.getAllByBelong(node.getId());
      for (KnowledgeGraphicAttributeEntity attribute : attributes) {
        knowledgeGraphic.addAttribute(node.getName(), attribute.getName());
      }
    }
    return ResultTool.success(knowledgeGraphic);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  @Deprecated
  public JsonResult<?> addNode(KnowledgeGraphicNodeEntity node) {
    normalizeNodeEntity(node);
    if (node.getName() == null || node.getName().isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    KnowledgeGraphicNodeEntity nodeDb = knowledgeGraphicNodeRepository.save(node);
    invalidateProductGraphIndex(nodeDb.getProductId());
    this.updateKnowledgeGraphicNodeEmbedding(nodeDb);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> addNode(KnowledgeGraphicNode node) {
    String name = KnowledgeGraphicTextLimit.normalizeNodeName(node.name);
    if (name == null || name.isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    String des = normalizeNodeDescription(node.des, name);
    KnowledgeGraphicNodeEntity nodeDb = knowledgeGraphicNodeRepository
        .findFirstByNameAndProductIdOrderByIdAsc(name, node.getProductId());
    KnowledgeGraphicSearchCountEntity searchCountEntity =
        knowledgeGraphicSearchCountRepository.getTopByProductId(node.getProductId());
    int currentEpoch = 0;
    if (searchCountEntity != null) {
      currentEpoch = searchCountEntity.getCount();
    }
    if (nodeDb == null) {
      nodeDb = new KnowledgeGraphicNodeEntity();
      nodeDb.setName(name);
    }
    nodeDb.setDes(des);
    nodeDb.setProductId(node.productId);
    nodeDb.setCreateEpoch(currentEpoch);
    nodeDb = knowledgeGraphicNodeRepository.save(nodeDb);
    invalidateProductGraphIndex(nodeDb.getProductId());
    this.updateKnowledgeGraphicNodeEmbedding(nodeDb);
    if (node.attributes != null && !node.attributes.isEmpty()) {
      this.addAttributes(node.attributes, nodeDb.getId());
    }
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> addNode(String name, String des, int productId) {
    name = KnowledgeGraphicTextLimit.normalizeNodeName(name);
    if (name == null || name.isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    des = normalizeNodeDescription(des, name);
    KnowledgeGraphicNodeEntity node =
        knowledgeGraphicNodeRepository.findFirstByNameAndProductIdOrderByIdAsc(name, productId);
    KnowledgeGraphicSearchCountEntity searchCountEntity =
        knowledgeGraphicSearchCountRepository.getTopByProductId(productId);
    int currentEpoch = 0;
    if (searchCountEntity != null) {
      currentEpoch = searchCountEntity.getCount();
    }
    String historyDes;
    boolean needEmbedding = false;
    if (node == null) {
      node = new KnowledgeGraphicNodeEntity();
      node.setName(name);
      needEmbedding = true;
    } else {
      historyDes = node.getDes();
      if (!Objects.equals(historyDes, des)) {
        needEmbedding = true;
      }
    }
    node.setDes(des);
    node.setProductId(productId);
    node.setCreateEpoch(currentEpoch);
    node = knowledgeGraphicNodeRepository.save(node);
    invalidateProductGraphIndex(productId);
    if (needEmbedding)
      this.updateKnowledgeGraphicNodeEmbedding(node);
    return ResultTool.success(node);
  }

  @Override
  public JsonResult<?> getNode(String name, int productId) {
    KnowledgeGraphicNodeEntity node =
        knowledgeGraphicNodeRepository.findFirstByNameAndProductIdOrderByIdAsc(name, productId);
    if (node == null) {
      return ResultTool.fail();
    }
    return ResultTool.success(node);
  }

  @Override
  public JsonResult<?> getNodes(int productId) {
    List<KnowledgeGraphicNodeEntity> nodeList =
        knowledgeGraphicNodeRepository.findAllByProductId(productId);
    return ResultTool.success(nodeList);
  }

  @Override
  public KnowledgeGraphicNodeEntity getNodeById(long id) {
    return knowledgeGraphicNodeRepository.findById(id).orElse(null);
  }

  @Override
  public List<KnowledgeGraphicNodeEntity> getNodesById(long id) {
    return knowledgeGraphicNodeRepository.findAllById(id);
  }

  @Override
  public JsonResult<?> getNodeRelations(String name) {
    KnowledgeGraphicNodeEntity node = knowledgeGraphicNodeRepository
        .findFirstByNameOrderByIdAsc(name);
    if (node == null) {
      return ResultTool.fail();
    }
    List<KnowledgeGraphicRelationEntity> relations =
        knowledgeGraphicRelationRepository.getAllByFrom(node.getId());
    return ResultTool.success(relations);
  }

  @Override
  public JsonResult<?> getNodeRelations(long id) {
    List<KnowledgeGraphicRelationEntity> relations =
        knowledgeGraphicRelationRepository.getAllByTo(id);
    return ResultTool.success(relations);
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> addAttribute(String name, long belong) {
    name = KnowledgeGraphicTextLimit.normalizeText(name);
    if (name == null || name.isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    KnowledgeGraphicAttributeEntity attribute =
        knowledgeGraphicAttributeRepository.findFirstByNameAndBelongOrderByIdAsc(name, belong);
    if (attribute != null) {
      return ResultTool.success();
    }
    attribute = new KnowledgeGraphicAttributeEntity();
    attribute.setName(name);
    attribute.setBelong(belong);
    knowledgeGraphicAttributeRepository.save(attribute);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> addAttributes(List<String> attributes, long belong) {
    if (attributes == null) {
      return ResultTool.success();
    }
    for (String attribute : attributes) {
      String normalizedAttribute = KnowledgeGraphicTextLimit.normalizeText(attribute);
      if (normalizedAttribute != null && !normalizedAttribute.isBlank()) {
        this.addAttribute(normalizedAttribute, belong);
      }
    }
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> addAttributes(KnowledgeGraphicNode node) {
    String name = KnowledgeGraphicTextLimit.normalizeNodeName(node.name);
    if (name == null || name.isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    KnowledgeGraphicNodeEntity nodeDb = knowledgeGraphicNodeRepository
        .findFirstByNameAndProductIdOrderByIdAsc(name, node.getProductId());
    if (nodeDb == null) {
      return ResultTool.fail();
    }
    return this.addAttributes(node.attributes, nodeDb.getId());
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> addAttribute(KnowledgeGraphicAttribute attribute) {
    return this.addAttribute(attribute.name, attribute.belong);
  }

  @Override
  @Deprecated
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteNode(String name) {
    // Don't use this method unless you can make sure there is only node named what you want to
    // delete.
    KnowledgeGraphicNodeEntity node = knowledgeGraphicNodeRepository
        .findFirstByNameOrderByIdAsc(name);
    if (node == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    knowledgeGraphicNodeRepository.delete(node);
    // Relation must with from and to, whatever witch of them was deleted, the relation must be
    // deleted.
    knowledgeGraphicRelationRepository.deleteAllByFrom(node.getId());
    knowledgeGraphicRelationRepository.deleteAllByTo(node.getId());
    knowledgeGraphicAttributeRepository.deleteByBelong(node.getId());
    invalidateProductGraphIndex(node.getProductId());
    this.deleteKnowledgeGraphicNodeEmbedding(node.getId());
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteNode(String name, int productId) {
    KnowledgeGraphicNodeEntity node =
        knowledgeGraphicNodeRepository.findFirstByNameAndProductIdOrderByIdAsc(name, productId);
    if (node == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    knowledgeGraphicNodeRepository.delete(node);
    knowledgeGraphicRelationRepository.deleteAllByFrom(node.getId());
    knowledgeGraphicRelationRepository.deleteAllByTo(node.getId());
    knowledgeGraphicAttributeRepository.deleteByBelong(node.getId());
    invalidateProductGraphIndex(productId);
    this.deleteKnowledgeGraphicNodeEmbedding(node.getId());
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteNode(long id) {
    KnowledgeGraphicNodeEntity node = knowledgeGraphicNodeRepository.findById(id).orElse(null);
    if (node == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    knowledgeGraphicNodeRepository.deleteById(id);
    knowledgeGraphicRelationRepository.deleteAllByFrom(id);
    knowledgeGraphicRelationRepository.deleteAllByTo(id);
    knowledgeGraphicAttributeRepository.deleteByBelong(id);
    invalidateProductGraphIndex(node.getProductId());
    this.deleteKnowledgeGraphicNodeEmbedding(id);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteNodes(int productId) {
    List<KnowledgeGraphicNodeEntity> nodes =
        knowledgeGraphicNodeRepository.findAllByProductId(productId);
    if (nodes.isEmpty()) {
      invalidateProductGraphIndex(productId);
      this.deleteKnowledgeGraphicNodesEmbedding(productId);
      return ResultTool.success();
    }
    for (KnowledgeGraphicNodeEntity node : nodes) {
      if (!this.deleteNode(node.getId()).getSuccess()) {
        return ResultTool.fail();
      }
    }
    invalidateProductGraphIndex(productId);
    this.deleteKnowledgeGraphicNodesEmbedding(productId);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> updateNode(KnowledgeGraphicNodeEntity node) {
    normalizeNodeEntity(node);
    if (node.getName() == null || node.getName().isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    node = knowledgeGraphicNodeRepository.save(node);
    invalidateProductGraphIndex(node.getProductId());
    this.updateKnowledgeGraphicNodeEmbedding(node);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> updateNode(String name, String des, long id) {
    name = KnowledgeGraphicTextLimit.normalizeNodeName(name);
    if (name == null || name.isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    des = normalizeNodeDescription(des, name);
    KnowledgeGraphicNodeEntity node = this.getNodeById(id);
    if (node == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    node.setName(name);
    node.setDes(des);
    node = knowledgeGraphicNodeRepository.save(node);
    invalidateProductGraphIndex(node.getProductId());
    this.updateKnowledgeGraphicNodeEmbedding(node);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> updateNode(KnowledgeGraphicNode node) {
    // When updating node, you must supply node id!
    if (node.getId() <= 0)
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    KnowledgeGraphicNodeEntity nodeDb = this.getNodeById(node.getId());
    if (nodeDb == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    String name = KnowledgeGraphicTextLimit.normalizeNodeName(node.getName());
    if (name == null || name.isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    nodeDb.setName(name);
    nodeDb.setDes(normalizeNodeDescription(node.getDes(), name));
    knowledgeGraphicNodeRepository.save(nodeDb);
    invalidateProductGraphIndex(nodeDb.getProductId());
    if (node.attributes != null && !node.attributes.isEmpty()) {
      this.addAttributes(node.attributes, nodeDb.getId());
    }
    this.updateKnowledgeGraphicNodeEmbedding(nodeDb);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> addRelation(KnowledgeGraphicRelationEntity relation) {
    relation.setDes(KnowledgeGraphicTextLimit.normalizeText(relation.getDes()));
    if (relation.getDes() == null || relation.getDes().isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    knowledgeGraphicRelationRepository.save(relation);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> addRelation(String des, long from, long to) {
    des = KnowledgeGraphicTextLimit.normalizeText(des);
    if (des == null || des.isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    if (this.getNodeById(from) == null || this.getNodeById(to) == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    KnowledgeGraphicRelationEntity relation =
        knowledgeGraphicRelationRepository.findFirstByFromAndToOrderByIdAsc(from, to);
    if (relation == null) {
      relation = new KnowledgeGraphicRelationEntity();
      relation.setFrom(from);
      relation.setTo(to);
    }
    relation.setDes(des);
    knowledgeGraphicRelationRepository.save(relation);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> addRelation(KnowledgeGraphicRelation relation) {
    return this.addRelation(relation.getDes(), relation.getFrom(), relation.getTo());
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> addRelation(String des, String fromName, String toName, int productId) {
    des = KnowledgeGraphicTextLimit.normalizeText(des);
    fromName = KnowledgeGraphicTextLimit.normalizeNodeName(fromName);
    toName = KnowledgeGraphicTextLimit.normalizeNodeName(toName);
    if (des == null || fromName == null || toName == null || des.isBlank()
        || fromName.isBlank() || toName.isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    KnowledgeGraphicNodeEntity fromNode = knowledgeGraphicNodeRepository
        .findFirstByNameAndProductIdOrderByIdAsc(fromName, productId);
    KnowledgeGraphicNodeEntity toNode = knowledgeGraphicNodeRepository
        .findFirstByNameAndProductIdOrderByIdAsc(toName, productId);
    if (fromNode == null || toNode == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return this.addRelation(des, fromNode.getId(), toNode.getId());
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteRelation(KnowledgeGraphicRelationEntity relation) {
    knowledgeGraphicRelationRepository.delete(relation);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteRelation(long id) {
    knowledgeGraphicRelationRepository.deleteById(id);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteRelationsByTo(long to) {
    knowledgeGraphicRelationRepository.deleteAllByTo(to);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteRelationsByFrom(long from) {
    knowledgeGraphicRelationRepository.deleteAllByFrom(from);
    return ResultTool.success();
  }

  @Override
  public JsonResult<?> deleteRelationByFromAndTo(long from, long to) {
    KnowledgeGraphicRelationEntity relation =
        knowledgeGraphicRelationRepository.findFirstByFromAndToOrderByIdAsc(from, to);
    if (relation == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    knowledgeGraphicRelationRepository.delete(relation);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> updateRelation(KnowledgeGraphicRelationEntity relation) {
    relation.setDes(KnowledgeGraphicTextLimit.normalizeText(relation.getDes()));
    if (relation.getDes() == null || relation.getDes().isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    knowledgeGraphicRelationRepository.save(relation);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> updateRelation(String des, long id) {
    des = KnowledgeGraphicTextLimit.normalizeText(des);
    if (des == null || des.isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    KnowledgeGraphicRelationEntity relation =
        knowledgeGraphicRelationRepository.findById(id).orElse(null);
    if (relation == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    relation.setDes(des);
    knowledgeGraphicRelationRepository.save(relation);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> updateRelation(KnowledgeGraphicRelation relation) {
    return this.updateRelation(relation.des, relation.id);
  }

  @Override
  public JsonResult<?> getRelationByNodes(long from, long to) {
    KnowledgeGraphicRelationEntity relation =
        knowledgeGraphicRelationRepository.findFirstByFromAndToOrderByIdAsc(from, to);
    if (relation == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    return ResultTool.success(relation);
  }

  @Override
  @Deprecated
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteAttribute(String name) {
    // Don't use this method unless you can make sure there is only attribute named what you want to
    // delete.
    knowledgeGraphicAttributeRepository.deleteAllByName(name);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteAttribute(long id) {
    knowledgeGraphicAttributeRepository.deleteById(id);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteAttribute(String name, long belong) {
    KnowledgeGraphicNodeEntity node = knowledgeGraphicNodeRepository.findById(belong).orElse(null);
    if (node == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    knowledgeGraphicAttributeRepository.deleteByBelongAndName(belong, name);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteAttribute(KnowledgeGraphicAttribute attribute) {
    KnowledgeGraphicAttributeEntity attributeDb = knowledgeGraphicAttributeRepository
        .findFirstByNameAndBelongOrderByIdAsc(attribute.getName(), attribute.getBelong());
    if (attributeDb == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    knowledgeGraphicAttributeRepository.delete(attributeDb);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> deleteAttributesByBelong(long belong) {
    knowledgeGraphicAttributeRepository.deleteByBelong(belong);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> updateAttribute(String name, long id) {
    name = KnowledgeGraphicTextLimit.normalizeText(name);
    if (name == null || name.isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    KnowledgeGraphicAttributeEntity attribute =
        knowledgeGraphicAttributeRepository.findById(id).orElse(null);
    if (attribute == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    attribute.setName(name);
    knowledgeGraphicAttributeRepository.save(attribute);
    return ResultTool.success();
  }

  @Override
  @Transactional(rollbackFor = Exception.class)
  public JsonResult<?> updateAttribute(String oldName, String newName, long belong) {
    oldName = KnowledgeGraphicTextLimit.normalizeText(oldName);
    newName = KnowledgeGraphicTextLimit.normalizeText(newName);
    if (oldName == null || newName == null || oldName.isBlank() || newName.isBlank()) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    KnowledgeGraphicAttributeEntity attribute =
        knowledgeGraphicAttributeRepository.findFirstByNameAndBelongOrderByIdAsc(oldName, belong);
    if (attribute == null) {
      return ResultTool.fail(ResultCode.PARAM_NOT_VALID);
    }
    attribute.setName(newName);
    knowledgeGraphicAttributeRepository.save(attribute);
    return ResultTool.success();
  }

  @Override
  public JsonResult<?> getAttributes(long belong) {
    List<KnowledgeGraphicAttributeEntity> attributes =
        knowledgeGraphicAttributeRepository.findByBelong(belong);
    return ResultTool.success(attributes);
  }

  private void normalizeNodeEntity(KnowledgeGraphicNodeEntity node) {
    node.setName(KnowledgeGraphicTextLimit.normalizeNodeName(node.getName()));
    node.setDes(normalizeNodeDescription(node.getDes(), node.getName()));
  }

  private String normalizeNodeDescription(String des, String fallbackName) {
    String normalizedDes = KnowledgeGraphicTextLimit.normalizeText(des);
    if (normalizedDes == null || normalizedDes.isBlank()) {
      return fallbackName;
    }
    return normalizedDes;
  }
}
