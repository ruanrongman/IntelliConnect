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
package top.rslly.iot.services.knowledgeGraphic.dbo;

import lombok.AccessLevel;
import lombok.Data;
import lombok.Getter;
import lombok.Setter;
import top.rslly.iot.utility.ai.llm.usage.LlmUsageAccumulator;
import top.rslly.iot.utility.ai.llm.usage.LlmUsageSummary;

@Data
public class KnowledgeGraphicFileProgress {
  private String taskId;

  private String status;

  private String message;

  private String fileName;

  private int percent;

  private int currentChunk;

  private int totalChunks;

  private boolean finished;

  private boolean success;

  private String errorMessage;

  /** Nodes / relations merged by the model so far, for tokens-per-item efficiency. */
  private int mergedNodeCount;

  private int mergedRelationCount;

  @Getter(AccessLevel.NONE)
  @Setter(AccessLevel.NONE)
  private LlmUsageAccumulator usageAccumulator = new LlmUsageAccumulator();

  public static KnowledgeGraphicFileProgress create(String taskId, String fileName) {
    KnowledgeGraphicFileProgress progress = new KnowledgeGraphicFileProgress();
    progress.setTaskId(taskId);
    progress.setFileName(fileName);
    progress.update("pending", 0, "任务已创建");
    return progress;
  }

  public synchronized void update(String status, int percent, String message) {
    if (finished)
      return;
    this.status = status;
    this.percent = Math.max(0, Math.min(100, percent));
    this.message = message;
  }

  public synchronized void updateChunk(String fileName, int currentChunk, int totalChunks,
      int percent, String message) {
    if (finished)
      return;
    this.fileName = fileName;
    this.currentChunk = currentChunk;
    this.totalChunks = totalChunks;
    update("extracting", percent, message);
  }

  public synchronized void updateMerged(int nodeCount, int relationCount) {
    if (finished)
      return;
    this.mergedNodeCount = nodeCount;
    this.mergedRelationCount = relationCount;
  }

  /** Receives the model calls made by this task; not serialized. */
  public LlmUsageAccumulator usageAccumulator() {
    return usageAccumulator;
  }

  /** Token usage of this task so far; null before the first model call returns. */
  public LlmUsageSummary getUsage() {
    return usageAccumulator.isEmpty() ? null : usageAccumulator.summary();
  }

  public synchronized void complete(String message) {
    if (finished)
      return;
    update("success", 100, message);
    this.finished = true;
    this.success = true;
    this.errorMessage = null;
  }

  public synchronized void fail(String message) {
    if (finished)
      return;
    update("error", this.percent, message);
    this.finished = true;
    this.success = false;
    this.errorMessage = message;
  }

  public synchronized boolean cancel() {
    if (finished)
      return false;
    update("cancelled", percent, "已取消生成，已写入的图谱数据会保留");
    finished = true;
    return true;
  }

  /** Publish a consistent polling response while the worker updates the progress. */
  public synchronized KnowledgeGraphicFileProgress snapshot() {
    KnowledgeGraphicFileProgress copy = new KnowledgeGraphicFileProgress();
    copy.taskId = taskId;
    copy.status = status;
    copy.message = message;
    copy.fileName = fileName;
    copy.percent = percent;
    copy.currentChunk = currentChunk;
    copy.totalChunks = totalChunks;
    copy.finished = finished;
    copy.success = success;
    copy.errorMessage = errorMessage;
    copy.mergedNodeCount = mergedNodeCount;
    copy.mergedRelationCount = mergedRelationCount;
    copy.usageAccumulator = usageAccumulator;
    return copy;
  }
}
