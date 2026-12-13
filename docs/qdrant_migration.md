# 向量库迁移指南（ChromaDB → Qdrant）

IntelliConnect 的**知识库文档检索（RAG）**与**知识图谱节点语义召回**共用同一个向量集合（默认集合名 `knowledge_chat`）。

旧版默认使用的 `chromadb/chroma:0.4.24` 为单进程 Python + SQLite 架构，高并发查询下存在明显的串行排队瓶颈；新版已默认切换为纯 Rust 实现的高并发向量库 **Qdrant**，并保留 `chroma` 兼容开关。

---

## 一、配置说明

在 `src/main/resources/application.yaml` 中：

```yaml
rag:
  # 向量库类型：qdrant（推荐）或 chroma（兼容旧部署）
  vector_store: qdrant
  embedding_modelName: bge-small-zh-v1.5-quantized
  # 仅当 rag.vector_store=chroma 时使用
  knowledge_chat_embeddingStore_url: http://localhost:8000
  qdrant:
    host: localhost
    # Qdrant gRPC 端口（REST 管理与迁移脚本默认使用 6333）
    port: 6334
    api-key:
    use-tls: false
    collection-name: knowledge_chat
    payload-text-key: text_segment
    auto-create-collection: true
```

启动后端时，若 `auto-create-collection: true` 且 Qdrant 中尚无 `knowledge_chat` 集合，系统会自动按当前 `EmbeddingModel` 维度创建 `Cosine` 集合，并为以下 4 个过滤字段建立 `Keyword` Payload 索引：

| 业务模块 | 过滤字段 | 说明 |
| :--- | :--- | :--- |
| 知识库文档分块（RAG） | `productId`、`fileName` | 按产品检索文档分块、按文件删除分块 |
| 知识图谱节点（KG） | `kgProductId`、`kgNodeId` | 按产品召回图谱节点、更新/删除节点向量 |

> 说明：LangChain4j 在 `Cosine` 距离下，Qdrant 与 ChromaDB 的相似度分数公式一致（均为 `(1 + cosine) / 2`），现有的 `minScore` 阈值（如 `0.78`、`0.6`）无需重新标定。

---

## 二、历史数据迁移步骤

如果此前已在 ChromaDB 中写入了知识库文档或知识图谱节点，请按以下步骤无损迁移到 Qdrant。

### 1. 同时启动 Qdrant 与旧 ChromaDB

在 `docker/` 目录下：

```powershell
cd docker

# 仅启动 Qdrant（若旧 ChromaDB 容器已在 8000 端口运行）
docker-compose up -d qdrant

# 若旧 ChromaDB 容器已停止，可用 legacy-chroma profile 临时拉起用于迁移
docker-compose --profile legacy-chroma up -d chromadb qdrant

cd ..
```

确认两个服务均已就绪：
- ChromaDB：`http://127.0.0.1:8000/api/v1/heartbeat` 返回 `200`
- Qdrant：`http://127.0.0.1:6333/collections` 返回 `200`

### 2. 预演迁移（DryRun）

先使用 DryRun 检查待迁移向量数量、维度以及知识库/知识图谱分类统计（不会写入 Qdrant）：

**Windows (PowerShell)：**

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\migrate-chroma-to-qdrant.ps1 -DryRun
```

**Linux / macOS (Bash + Python 3)：**

```bash
chmod +x ./scripts/migrate-chroma-to-qdrant.sh
./scripts/migrate-chroma-to-qdrant.sh --dry-run
```

示例输出：

```text
[1/5] Checking ChromaDB collection 'knowledge_chat' at http://127.0.0.1:8000 ...
      Found collection id=..., total vectors=100
      Detected vector dimension=512
[4/5] Migrating vectors in batches of 100 ...
      Progress: 100/100 (KB chunks=0, KG nodes=100, other=0)
DryRun complete! Would migrate 100 points (KB chunks=0, KG nodes=100, other=0).
```

### 3. 正式执行迁移

**Windows (PowerShell)：**

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\migrate-chroma-to-qdrant.ps1 `
  -ChromaUrl http://127.0.0.1:8000 `
  -QdrantUrl http://127.0.0.1:6333 `
  -CollectionName knowledge_chat `
  -BatchSize 100
```

**Linux / macOS (Bash + Python 3)：**

```bash
./scripts/migrate-chroma-to-qdrant.sh \
  --chroma-url http://127.0.0.1:8000 \
  --qdrant-url http://127.0.0.1:6333 \
  --collection-name knowledge_chat \
  --batch-size 100
```

脚本会自动完成：
1. 检测 ChromaDB 集合维度并在 Qdrant 创建 `Cosine` 集合（如不存在）；
2. 创建 `productId`、`fileName`、`kgProductId`、`kgNodeId` 四个 `keyword` 索引；
3. 分批读取向量、文本内容（写入 Qdrant payload 的 `text_segment` 字段）和全部 metadata，并使用基于原 ID 的确定性 UUID 写入 Qdrant（**支持幂等重跑，重复执行不会产生脏数据**）；
4. 迁移完成后自动对比 ChromaDB 与 Qdrant 的总条数。

### 脚本参数一览

| Windows 参数 | Linux 参数 | 默认值 | 说明 |
| :--- | :--- | :--- | :--- |
| `-ChromaUrl` | `--chroma-url` | `http://127.0.0.1:8000` | ChromaDB REST 地址 |
| `-QdrantUrl` | `--qdrant-url` | `http://127.0.0.1:6333` | Qdrant REST 地址 |
| `-QdrantApiKey` | `--qdrant-api-key` | 空（Linux 支持 `$QDRANT_API_KEY`） | Qdrant 开启鉴权时的 API Key |
| `-CollectionName` | `--collection-name` | `knowledge_chat` | 集合名称 |
| `-PayloadTextKey` | `--payload-text-key` | `text_segment` | 与 `rag.qdrant.payload-text-key` 保持一致 |
| `-BatchSize` | `--batch-size` | `100` | 单批迁移条数 |
| `-DryRun` | `--dry-run` | 关 | 仅检查与统计，不写入 Qdrant |

---

## 三、验证与切换

1. 确认 `application.yaml` 中 `rag.vector_store: qdrant` 且 `rag.qdrant.host/port` 指向新 Qdrant 实例；
2. 重启 IntelliConnect 后端，在日志中确认出现：
   `Initializing QdrantEmbeddingStore: host=localhost, port=6334, tls=false, collection=knowledge_chat`；
3. 在前端或 API 中验证知识库问答、文档上传/删除、知识图谱检索与节点增删均正常；
4. 确认无误后，即可停止旧 ChromaDB 容器：

```powershell
docker stop IntelliConnect-ce-chromadb
```

---

## 四、快速回滚方案

迁移过程对 ChromaDB 只读、不删除任何旧数据。如需临时回退到 ChromaDB，只需将配置改回并重启后端即可：

```yaml
rag:
  vector_store: chroma
  knowledge_chat_embeddingStore_url: http://localhost:8000
```
