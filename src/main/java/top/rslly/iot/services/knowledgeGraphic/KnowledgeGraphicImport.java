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

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import top.rslly.iot.utility.KnowledgeGraphicTextLimit;

/** Validate the exported arrays before converting them to sets or creating database rows. */
record KnowledgeGraphicImport(Map<String, Node> nodes, Set<Relation> relations) {
  private static final ObjectReader READER = new ObjectMapper().reader()
      .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
      .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);

  record Node(String description, Set<String> attributes) {}

  record Relation(String from, String to, String name) {}

  static KnowledgeGraphicImport read(InputStream input) throws IOException {
    JsonNode graph = READER.readTree(input);
    if (graph == null || !graph.path("nodes").isArray() || !graph.path("relations").isArray()) {
      throw new IllegalArgumentException("知识图谱 JSON 必须包含 nodes 和 relations 数组");
    }
    if (graph.get("nodes").isEmpty()) {
      throw new IllegalArgumentException("知识图谱文件中没有可导入的节点");
    }
    Map<String, Node> nodes = new LinkedHashMap<>();
    for (JsonNode node : graph.get("nodes")) {
      String position = "第 " + (nodes.size() + 1) + " 个节点";
      String name = text(node.path("name"), position + "的名称",
          KnowledgeGraphicTextLimit.NODE_NAME_MAX_LENGTH);
      if (nodes.containsKey(name)) {
        throw new IllegalArgumentException(position + "的名称重复：" + name);
      }
      JsonNode des = node.get("des");
      String description = des == null || des.isNull() || (des.isTextual() && des.textValue().isBlank())
          ? name : text(des, position + "的描述", KnowledgeGraphicTextLimit.TEXT_MAX_LENGTH);
      Set<String> attributes = new HashSet<>();
      if (node.has("attributes") && !node.get("attributes").isArray()) {
        throw new IllegalArgumentException(position + "的 attributes 必须是数组");
      }
      for (JsonNode attribute : node.path("attributes")) {
        attributes.add(text(attribute, position + "的属性", KnowledgeGraphicTextLimit.TEXT_MAX_LENGTH));
      }
      nodes.put(name, new Node(description, attributes));
    }

    Set<Relation> relations = new LinkedHashSet<>();
    for (JsonNode relation : graph.get("relations")) {
      String position = "第 " + (relations.size() + 1) + " 条关系";
      String from = text(relation.path("from"), position + "的起点",
          KnowledgeGraphicTextLimit.NODE_NAME_MAX_LENGTH);
      String to = text(relation.path("to"), position + "的终点",
          KnowledgeGraphicTextLimit.NODE_NAME_MAX_LENGTH);
      if (!nodes.containsKey(from) || !nodes.containsKey(to)) {
        throw new IllegalArgumentException(position + "引用了不存在的节点");
      }
      String name = text(relation.path("name"), position + "的名称",
          KnowledgeGraphicTextLimit.TEXT_MAX_LENGTH);
      if (!relations.add(new Relation(from, to, name))) {
        throw new IllegalArgumentException(position + "重复");
      }
    }
    return new KnowledgeGraphicImport(nodes, relations);
  }

  private static String text(JsonNode value, String field, int maxLength) {
    if (!value.isTextual() || value.textValue().isBlank()) {
      throw new IllegalArgumentException(field + "必须是非空字符串");
    }
    String text = value.textValue().trim();
    if (text.length() > maxLength) {
      throw new IllegalArgumentException(field + "不能超过 " + maxLength + " 个字符");
    }
    return text;
  }
}
