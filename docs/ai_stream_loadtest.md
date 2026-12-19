# AI 流式对话压测与性能参考

## 1. 概述

本文档介绍如何对 IntelliConnect 的流式对话接口 `POST /api/v2/aiControl/stream`（`multipart/form-data` 输入，`text/event-stream` SSE 输出）进行本地压测，并给出当前版本的单机基准性能参考。

- **下游隔离**：使用本地 OpenAI 兼容 Mock LLM 拦截模型调用，不修改业务源码、不触发上游限流、不产生 Token 费用，同时完整覆盖 JWT 鉴权、Tomcat 虚拟线程、MySQL、Redis、Router、SSE 推送及异步落库全链路。
- **自动保护**：压测客户端支持梯度加压，并在错误率超过 `5%`、TTFT P95 超过 `5s` 或 E2E P95 超过 `10s` 时自动熔断停止。
- **脚本目录**：压测脚本与完整参数说明见 [scripts/loadtest/README.md](../scripts/loadtest/README.md)。

---

## 2. 快速开始

确保本地已安装 **JDK 21**、**Node.js 18+**，并已启动 MySQL、Redis 等基础中间件。

### 第一步：启动本地 Mock LLM

```bash
node scripts/loadtest/mock-llm-server.mjs --port 18089 --ttft-ms 80 --chunks 12 --chunk-interval-ms 25
```

### 第二步：打包并以压测模式启动后端

Windows（PowerShell）：

```powershell
.\mvnw.cmd clean package -DskipTests
powershell -ExecutionPolicy Bypass -File scripts/loadtest/start-backend-loadtest.ps1 -Xms 1g -Xmx 2g
```

Linux / macOS（Bash）：

```bash
./mvnw clean package -DskipTests
./scripts/loadtest/start-backend-loadtest.sh --xms 1g --xmx 2g
```

### 第三步：执行梯度并发压测

```bash
node scripts/loadtest/ai-stream-loadtest.mjs \
  --username admin \
  --password "<你的登录密码>" \
  --product-id 1 \
  --chat-mode vu \
  --stages 50,100,200,500 \
  --duration 20 \
  --output scripts/loadtest/results/my-test.json
```

> 也支持直接传入 `--token "<JWT_TOKEN>"` 或使用 `--jwt-secret "<jwt.secret>"` 本地签发测试 Token，更多参数见 [scripts/loadtest/README.md](../scripts/loadtest/README.md)。

---

## 3. 单机基准性能参考

### 测试环境

- **硬件与系统**：AMD Ryzen 7 5800H（8 核 16 线程），Windows，单机同机部署后端、Docker 中间件（MySQL 8.0 / Redis / Qdrant / InfluxDB）、Mock LLM 与压测客户端
- **JVM**：JDK 21（开启虚拟线程 `spring.threads.virtual.enabled=true`），`-Xms1g -Xmx2g -XX:+UseG1GC`
- **Mock LLM 模型耗时**：TTFT `80ms` + 12 个分片（间隔 `25ms`），单次流式生成约 `355 ~ 480ms`
- **压测模式**：`--chat-mode vu`（每个虚拟用户复用独立多轮会话），每梯度持续 `20s`

### 实测数据

| 并发数 | 成功 / 总请求 | 错误率 | 吞吐 (RPS) | TTFT P50 / P95 (ms) | E2E P50 / P95 (ms) | 状态 |
| ---: | :---: | ---: | ---: | :---: | :---: | :--- |
| **50** | 963 / 963 | 0.00% | 45.6 | 653.5 / 1119.8 | 1038.2 / 1514.8 | 流畅通过 |
| **100** | 1289 / 1289 | 0.00% | 58.5 | 1104.0 / 2266.7 | 1490.5 / 2698.4 | 流畅通过 |
| **200** | 1681 / 1683 | 0.12% | **72.9** | 1906.1 / 4344.2 | 2269.9 / 4931.2 | 稳定通过 |
| **500** | 1971 / 1974 | 0.15% | 41.3 | 3942.7 / 9361.7 | 4600.7 / 10261.1 | 低错误率，延迟触达熔断 |

### 结论摘要

- **200 并发内稳定承载**：吞吐峰值达 **72.9 req/s**，错误率仅 `0.12%`，TTFT P95 为 `4.34s`，E2E P95 为 `4.93s`。
- **500 并发不崩溃**：错误率保持在 `0.15%`，但受限于单台 8 核开发机同时承载 JVM、Docker MySQL/Redis、Mock LLM 与压测端，整机 CPU 跑满导致排队延迟触达熔断阈值。
- **更高并发建议**：如需冲击千级以上并发，建议将数据库/Redis 与应用实例拆分部署，并横向扩展多个后端实例。

---

## 4. 关键性能配置项

当前版本已在 `application.yaml` 中启用高并发默认优化，可按实际部署规模调整：

| 配置项 / 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `DB_POOL_MAX_ACTIVE` | `80` | Druid 数据库连接池最大连接数 |
| `server.tomcat.max-connections` / `accept-count` | `10000` / `1000` | Tomcat 最大连接数与等待队列长度 |
| `ai.metadata-cache.ttl-ms` | `30000` | 产品、角色、工具等热点配置本地短缓存 TTL（设为 `0` 可关闭） |
| `ai.knowledge_graphic.query.mode` | `keyword` | 知识图谱检索策略：`keyword`（按需快筛）/ `always` / `off` |
| `ai.history.async-persist` / `ai.usage.async-persist` | `true` | 对话历史与 Token 用量异步微批落库（设为 `false` 可改回同步） |

---

## 5. 多实例部署注意事项

横向扩容为多实例集群时需注意以下几点（完整说明见 [系统架构文档](architecture.md#多实例集群部署注意事项与演进备忘)）：

1. **本地缓存同步**：热点元数据默认使用 JVM 本地 30s 短缓存；多实例下如需配置修改即时生效，可将 `ai.metadata-cache.ttl-ms` 设为 `0`，或接入 Redis Pub/Sub 失效广播。
2. **数据库连接配额**：确保 `实例数 × DB_POOL_MAX_ACTIVE < MySQL max_connections`。
3. **优雅停机**：异步微批落库依赖 `SIGTERM` 刷盘，滚动发布时避免直接 `kill -9`。
4. **上游模型限流**：第三方 LLM API 的 RPM/TPM 通常按主账号合并计算，扩容前需同步评估上游配额。
