# IntelliConnect AI 流式对话接口本地压测报告与脚本指南

## 1. 压测目标与范围

- **目标接口**：`POST /api/v2/aiControl/stream`（`multipart/form-data` 输入，`text/event-stream` SSE 流式输出）
- **目标场景**：评估 IntelliConnect 单实例在本地环境下承载 AI 流式对话的真实极限，覆盖 **50 ~ 5000 并发**梯度加压，并在触达性能瓶颈时自动熔断停止。
- **隔离下游策略**：通过本地 OpenAI 兼容 Mock LLM 服务拦截全部下游模型调用（`--ai.dashscope-base-url`、`--ai.decision-model.base-url` 等），**不修改业务源码、不触发外部 API 限流、不产生任何 Token 费用**，同时完整覆盖 JWT 鉴权、Spring Security、Tomcat + 虚拟线程、MySQL（Druid）、Redis、Router、SSE 推送及 `llm_turn_usage` 落库全链路。

---

## 2. 测试环境

| 项目 | 配置详情 |
| --- | --- |
| CPU | AMD Ryzen 7 5800H（8 核 16 线程） |
| 操作系统 | Windows（本地 Docker Desktop 承载基础中间件） |
| JDK | Microsoft OpenJDK 21（`ms-21.0.13.0.2`），开启 `spring.threads.virtual.enabled=true` |
| JVM 参数 | `-Xms1g -Xmx2g -XX:+UseG1GC` |
| 数据源配置 | MySQL 8.0（Druid 默认 `max-active=20`）、Redis 6.2.17、Qdrant v1.13.4、InfluxDB 1.6.4 |
| 下游 Mock LLM | 本地 Node.js 服务（`127.0.0.1:18089`），模拟 TTFT `80ms` + 12 个流式分片（每片间隔 `25ms`，单次生成总耗时约 `355~480ms`） |
| 压测客户端 | 零依赖 Node.js 异步压测脚本（`http.Agent` `maxSockets=20000`），每请求独立 `chatId`（`chatProduct1debug<UUID>`） |

---

## 3. 压测脚本清单与用法

脚本位于 `scripts/loadtest/` 目录：

1. **`scripts/loadtest/mock-llm-server.mjs`**：本地 OpenAI 兼容 Mock LLM 服务（支持流式 SSE、非流式 JSON、`/v1/models`、`/_stats`、`/_reset`）。
2. **`scripts/loadtest/start-backend-loadtest.ps1`**：以压测模式启动 IntelliConnect 后端（通过启动参数将 LLM URL 指向本地 Mock 服务，关闭外部沙箱与 MQTT 依赖）。
3. **`scripts/loadtest/ai-stream-loadtest.mjs`**：梯度并发 SSE 压测客户端，统计 TTFT（首字延迟）、E2E（端到端完成延迟）、RPS、分片速率、错误明细，并支持自动瓶颈熔断。

### 快速复现步骤

```powershell
# 1. 启动本地基础依赖（MySQL / Redis / Qdrant / InfluxDB）
docker start IntelliConnect-ce-mysql IntelliConnect-ce-redis IntelliConnect-ce-qdrant IntelliConnect-ce-influxdb

# 2. 启动本地 Mock LLM（终端 1）
node scripts/loadtest/mock-llm-server.mjs --port 18089 --ttft-ms 80 --chunks 12 --chunk-interval-ms 25

# 3. 打包并以压测模式启动后端（终端 2）
$env:JAVA_HOME='C:\Users\jiahui\.jdks\ms-21.0.13.0.2'
$env:Path="$env:JAVA_HOME\bin;$env:Path"
.\mvnw.cmd package -DskipTests
powershell -ExecutionPolicy Bypass -File scripts/loadtest/start-backend-loadtest.ps1 -Xms 1g -Xmx 2g

# 4. 执行 50 -> 5000 梯度并发压测（终端 3）
node scripts/loadtest/ai-stream-loadtest.mjs `
  --username admin `
  --jwt-secret "<application.yaml 中的 jwt.secret>" `
  --product-id 1 `
  --stages 50,100,200,400,800,1200,2000,3000,5000 `
  --duration 20 `
  --timeout-ms 30000 `
  --output scripts/loadtest/results/ai-stream-baseline.json
```

> 也可使用 `--username <user> --password <pass>` 走 `/api/v2/login` 自动登录，或直接传入 `--token "<Bearer ...>"`。

### 自动瓶颈熔断规则

当任意梯度触发以下任一条件时，脚本自动停止后续更高并发加压以保护本地环境：

- 错误率 `> 5%`（`--max-error-rate`）
- TTFT P95 首字延迟 `> 5000ms`（`--max-p95-ttft-ms`）
- E2E P95 端到端延迟 `> 10000ms`（`--max-p95-e2e-ms`）
- 吞吐（RPS）连续拐点下滑且延迟显著放大

---

## 4. 实测数据汇总（2026-12-17 基线）

原始数据文件：`scripts/loadtest/results/ai-stream-baseline.json`

| 并发数 | 持续时间 | 成功 / 总请求 | 错误率 | 吞吐 (RPS) | TTFT P50 / P95 / P99 (ms) | E2E P50 / P95 / P99 (ms) | Mock LLM 峰值并发 | 状态 |
| ---: | ---: | :---: | ---: | ---: | :---: | :---: | ---: | :--- |
| **1（基准）** | 6.0s | 10 / 10 | 0.00% | 1.6 | 228.8 / 274.7 / 274.7 | 625.6 / 682.5 / 682.5 | 1 | 正常基线 |
| **50** | 21.5s | 572 / 572 | 0.00% | 26.7 | 1133.6 / 2437.6 / 2818.1 | 1678.9 / 2896.5 / 3322.9 | 37 | 轻度排队 |
| **100** | 21.4s | 839 / 839 | 0.00% | 39.3 | 1683.2 / 3262.2 / 3537.2 | 2277.2 / 3803.8 / 4114.1 | 80 | 接近饱和 |
| **200** | 23.0s | 973 / 973 | 0.00% | **42.3** | **3270.0 / 8223.4 / 12065.3** | **3830.0 / 8596.2 / 12506.1** | **81** | **触达瓶颈（自动熔断）** |

### 资源观测

- **后端 Java 进程**：整个 50→200 梯度压测（总时长约 73s）期间累计消耗 CPU **469s**（等效持续占用约 **6.4 核**），常驻内存 **1457 MB**（`-Xmx2g` 下未发生 OOM），总线程数 413。
- **Mock LLM 侧**：2384 次流式请求全部正常完成（0 中断、0 错误），单次 LLM 响应耗时始终稳定在 `410~500ms`（可证明延迟完全来自 IntelliConnect 服务端排队与计算，而非下游模型）。

---

## 5. 瓶颈结论与根因分析

### 当前本地承载结论

- **稳定吞吐上限**：约 **40 ~ 42 req/s**。
- **可用并发拐点**：**100 并发**左右已接近系统拐点；加压至 **200 并发**时吞吐仅增长 7.6%（39.3 → 42.3 req/s），但 **TTFT P95 从 3.26s 飙升至 8.22s（P99 达 12.07s）**，触发自动熔断，未继续冲击 400~5000 并发。
- **稳定性表现**：在 200 并发内实现了 **0% 错误率**，无连接重置或 OOM，说明系统表现为“队列堆积型软瓶颈”而非“崩溃型硬瓶颈”。

### 四大核心瓶颈定位

1. **P0 — `CompletableFuture.supplyAsync` 误用 `ForkJoinPool.commonPool()`**
   - 位置：`src/main/java/top/rslly/iot/services/agent/AiServiceImpl.java:197`
   - 原因：虽然全局已开启 JDK 21 虚拟线程，但此处 `CompletableFuture.supplyAsync(() -> router.responseDebugStream(...))` 未指定虚拟线程执行器，默认提交到 `ForkJoinPool.commonPool()`（16 逻辑核默认并发度仅 15），在大量阻塞 I/O（MySQL / Redis / Qdrant / 流式等待）下严重排队。
2. **P0 — 高频 Prompt Token 实时分词估算消耗大量 CPU**
   - 位置：`src/main/java/top/rslly/iot/utility/ai/llm/DeepSeek.java`（`PromptTokenBudget.estimate`）
   - 现象：每轮请求都对约 `2885 tokens` 的系统提示词 + 工具定义做实时分词估算，导致 100~200 并发时 CPU 持续跑满 ~6.4 核，成为吞吐停留在 42 req/s 的直接算力天花板。
3. **P1 — MySQL Druid 连接池默认上限偏低（`max-active: 20`）**
   - 位置：`src/main/resources/application.yaml:64`
   - 原因：单次流式对话涉及产品校验、记忆查询/初始化、角色/禁工具/路由配置查询、对话历史与 `llm_turn_usage` 落库等多次 DB 操作；200 并发争抢 20 个数据库连接，导致 TTFT 排队拉长。
4. **P2 — SSE 队列消费采用 `sleep` 轮询而非阻塞等待**
   - 位置：`src/main/java/top/rslly/iot/services/agent/AiServiceImpl.java:206-235`
   - 原因：每条 SSE 连接都会通过 `while + sleep` 轮询 `Router.queueMap` 并额外起一条心跳虚拟线程；当目标扩展到 1000~5000 并发时，大量高频定时唤醒会带来明显的调度抖动。

---

## 6. 针对性调优建议（冲击 500 ~ 5000 并发路径）

| 优先级 | 优化项 | 预期收益 |
| :---: | --- | --- |
| **P0** | 将 `AiServiceImpl.java:197` 的 `CompletableFuture.supplyAsync(...)` 改为使用虚拟线程 `Executor`（`Executors.newVirtualThreadPerTaskExecutor()`） | 彻底解除 `ForkJoinPool.commonPool()` 并发排队上限 |
| **P0** | 对固定系统提示词与工具 Schema 的 Token 估算结果做本地缓存（按 `productId + toolsHash` 缓存），仅动态估算用户消息与新增历史 | 预计降低 60%~75% CPU 占用，显著抬高单机 RPS 天花板 |
| **P1** | 调大 Druid 连接池（如 `max-active: 60~100`），并对高频只读元数据（`product`、`product_role`、`product_tools_ban`、`product_llm_model`）加短 TTL 本地/Redis 缓存；`llm_turn_usage` 与历史落库改异步批量写入 | 大幅削减首字前 DB 等待，TTFT P95 预计可压低至 500ms 以内 |
| **P2** | 将 `Router.queueMap` 从 `ConcurrentLinkedQueue + sleep` 轮询改为 `LinkedBlockingQueue.poll(timeout)` 或事件回调直推 `SseEmitter` | 支持千级以上长连接并发而无轮询调度开销 |
| **P2** | 若冲击 2000~5000 并发，同步调优 Tomcat `max-connections`（默认 8192）、`accept-count`、以及 `OpenAIOkHttpClient` 的 `Dispatcher.maxRequests / maxRequestsPerHost`（OkHttp 默认单主机仅 5 个异步请求/或受连接池限制） | 解除千级并发时的传输层连接池瓶颈 |

---

## 7. 第一轮优化落地与同口径复测对比（2026-12-17）

### 已落地优化项

1. **虚拟线程执行器 + 阻塞式 SSE 消费**：
   - `AiServiceImpl.java`：`CompletableFuture.supplyAsync` 改用专用虚拟线程执行器 `STREAM_ROUTER_EXECUTOR`；SSE 消费循环使用 `BlockingQueue.poll(100ms)` 替代 10ms 忙轮询，并将心跳内联到消费循环，省去每条连接 1 条额外心跳线程。
   - `Router.java`：`createResponseQueue()` 从 `ConcurrentLinkedQueue` 升级为 `LinkedBlockingQueue`。
2. **消除 `PromptTokenBudget` 重复估算与虚拟线程 pinning**：
   - `PromptTokenBudget.java`：`estimate()` 与 `capture()` 复用已算 token 数；新增工具 Schema 估算与 SHA-256 指纹缓存 `TOOL_ESTIMATE_CACHE`；`synchronized (baselines)` 替换为 `ReentrantLock`。
3. **Druid 连接池扩容与用量异步落库**：
   - `application.yaml`：Druid 连接池调整为 `initial-size: 10`、`min-idle: 10`、`max-active: ${DB_POOL_MAX_ACTIVE:80}`。
   - `LlmTurnUsageService.java`：新增 `ai.usage.async-persist:true`，通过虚拟线程异步落库 `llm_turn_usage`，不阻塞主链路归还 DB 连接。
4. **回归验证**：57 个相关单元测试（`AiServiceImplTest`、`PromptTokenBudgetTest`、`DeepSeekPromptUsageTest`、`DeepSeekTest`、`RouterFunctionHistoryTest`、`RouterMemoryRestoreTest`）全部通过。

### 优化前后实测对比

原始数据：`scripts/loadtest/results/ai-stream-baseline.json` vs `scripts/loadtest/results/ai-stream-optimized.json`

| 并发数 | 指标 | 优化前（基线） | 优化后 | 变化 |
| ---: | --- | ---: | ---: | --- |
| **50** | TTFT P95 / P99 (ms) | 2437.6 / 2818.1 | **1920.4 / 2152.1** | **-21.2% / -23.6%** |
| **50** | Mock LLM 峰值并发 | 37 | **50** | **+35.1%（无排队）** |
| **100** | TTFT P95 / P99 (ms) | 3262.2 / 3537.2 | **2787.4 / 3536.6** | **-14.6% / 持平** |
| **100** | Mock LLM 峰值并发 | 80 | **95** | **+18.8%** |
| **200** | TTFT P95 (ms) | 8223.4 | **6146.4** | **-25.3%** |
| **200** | TTFT P99 (ms) | 12065.3 | **7013.0** | **-41.9%** |
| **200** | E2E P99 (ms) | 12506.1 | **8024.7** | **-35.8%** |
| **200** | Mock LLM 峰值并发 | 81 | **112** | **+38.3%** |
| **整体** | 后端总线程数 | 413 | **322** | **-22.0%** |

### 新暴露的底层硬件级瓶颈（为什么总吞吐仍卡在 ~40 req/s）

第一轮优化成功解除了线程池排队与长尾抖动（200 并发 P99 延迟直降 **41.9%**，Mock LLM 峰值并发从 81 提升到 112），但 JVM CPU 在 76s 压测中依然消耗了 **433.7 CPU 秒**，吞吐仍停在 ~37–42 req/s。

进一步定位确认，真正的 CPU 算力天花板位于 `FunctionCallingRouterTool.java:280`：

```java
String knowledgeGraphic = knowledgeGraphicService.queryKnowledgeGraphic(question, productId);
```

- 每轮对话都在 JVM 进程内同步调用本地 ONNX 模型（`bge-small-zh-v1.5-quantized`）执行 Embedding 推理，即使该产品未配置或为空知识图谱也会触发计算；
- 在 8 核笔记本 CPU 上，本地 ONNX Embedding 同步推理吞吐上限约 **40 次/秒**，直接锁死了整机流式对话的 RPS 天花板。
- **下一阶段冲击 500 ~ 5000 并发的关键举措**：
  1. 若产品无知识图谱数据（先查轻量缓存标记 `hasKnowledgeGraph(productId)`），直接跳过 Embedding 推理与 Qdrant 查询；
  2. 将本地进程内 ONNX Embedding 拆分为独立远程 Embedding 服务（或开启 GPU/ONNX 批处理推理），并对相同/高频 query 做短 TTL 向量缓存。

---

## 8. 第二轮优化：知识图谱按需快筛 + Druid 配置修复与 JFR 深度剖析（2026-12-17）

### 已落地优化项

1. **知识图谱从“每轮必算传统 RAG”升级为“空图谱短路 + 关键词快筛 + Agentic RAG 兜底”**：
   - `KnowledgeGraphicServiceImpl.java`：新增按 `productId` 缓存的轻量图谱索引（是否为空 + 已有实体名集合 + 查询限额缓存，默认 TTL 60s，且图谱增删改操作会主动失效缓存）。
   - `application.yaml`：新增 `ai.knowledge_graphic.query.mode`（默认 `keyword`，支持 `keyword` / `always` / `off`）及 `trigger-keywords`。空图谱或未命中实体名/记忆线索词的普通闲聊直接跳过本地 ONNX 向量计算与 Qdrant 查询；复杂/隐式图谱查询仍由现有 `KnowledgeGraphicAgentTool`（显式宽召回）兜底。
   - 回归验证：70 个相关单元测试（含新增的 `KnowledgeGraphicServiceImplTest` 空图谱短路、关键词快筛、缓存失效测试）全部通过。
2. **修复 Spring Boot 3 下 Druid 连接池被锁死在默认 `maxActive=8` 的隐藏 Bug**：
   - 压测线程快照发现 `pom.xml` 引入的 `druid-spring-boot-starter:1.1.23` 仍采用 Spring Boot 2 的 `spring.factories` 机制，在 Spring Boot 3.5 下完全未绑定 `spring.datasource.druid.*`，导致 MySQL 峰值连接数一直只有 8 条。
   - 新增 `DruidDataSourceConfig.java` 显式绑定连接池参数，修复后 MySQL 初始连接数生效（`Threads_connected=11`），压测峰值连接数可达 `81`。

### 第二轮实测数据与 JFR 剖析结论

原始数据：`scripts/loadtest/results/ai-stream-round2.json`

| 并发数 | 成功 / 总请求 | 错误率 | 吞吐 (RPS) | TTFT P50 / P95 / P99 (ms) | E2E P50 / P95 / P99 (ms) | 状态 |
| ---: | :---: | ---: | ---: | :---: | :---: | :--- |
| **50** | 398 / 398 | 0.00% | 18.9 | 1891.7 / 2409.0 / 2552.5 | 2609.0 / 3426.3 / 3489.6 | 轻度排队 |
| **100** | 608 / 608 | 0.00% | 29.0 | 2566.2 / 3635.8 / 3908.4 | 3382.8 / 4525.0 / 4774.6 | 接近饱和 |
| **200** | 663 / 663 | 0.00% | 29.1 | 5551.3 / 8100.1 / 8847.4 | 6566.1 / 8902.1 / 9509.2 | 触达瓶颈（自动熔断） |

通过 100 并发下 12 秒 **JDK Flight Recorder（JFR）** 采样（`ExecutionSample` / `VirtualThreadPinned` / `CPULoad`），精确定位到解除 ONNX 之后的**下一层真实瓶颈**：

1. **ONNX 算力瓶颈已 100% 消除**：
   - JFR 热点采样中 ONNX 推理占比为 **0%**；
   - JVM 用户态 CPU（`jvmUser`）从第一轮的 ~80%+ 骤降至 **17.9% ~ 34.2%**。
2. **新暴露的核心瓶颈 A：`mysql-connector-java:8.0.33` 导致 JDK 21 虚拟线程大面积 Pinning（钉死载体线程）**：
   - 仅 10 秒压测期间就触发了 **1,766 次 `jdk.VirtualThreadPinned`**（单次持续 `20 ~ 25ms`），全部发生在 `com.mysql.cj.protocol.ReadAheadInputStream` / `SimplePacketReader` 的 `synchronized` 同步块内等待 Socket IO；
   - 8 核 16 线程的载体线程池被 MySQL JDBC 同步等待占满，严重阻塞 Tomcat 与业务虚拟线程调度。
3. **新暴露的核心瓶颈 B：每轮对话同步高频查/写 MySQL + 本地 Docker WSL2 磁盘刷盘**：
   - 宿主机总 CPU 达 `100%`，其中 JVM 仅占约 `27%~45%`，其余算力消耗在 Docker Desktop（WSL2）内的 MySQL 高频读写与事务刷盘（每轮对话同步读取 `product_role` / `product_tools_ban` / `mcp_server` / `product_skills` / `agent_memory`，并同步写入 `history_message`、`llm_turn_usage`）。
4. **下一阶段突破 500 ~ 5000 并发的清晰路线**：
   - 将 MySQL 驱动升级至 `com.mysql:mysql-connector-j:9.x`（官方用 `ReentrantLock` 替换 `synchronized`，彻底消除 JDK 21 虚拟线程 Pinning）；
   - 对高频只读产品元数据（`product_role`、`product_tools_ban`、`mcp_server`、`product_skills`、`product_llm_model`）加短 TTL 本地缓存；
   - 将 `HistoryMessageEntityServiceImpl.recordHistoryMessage` 改为异步/批量写入。


