# AI 流式对话压测脚本使用指南

本目录提供针对 `POST /api/v2/aiControl/stream`（SSE 流式对话接口）的零依赖本地压测工具集，通过本地 Mock LLM 隔离外部大模型接口，**不消耗真实 Token、不触发上游 QPS/RPM 限流**，同时完整覆盖 JWT 鉴权、Tomcat + 虚拟线程、MySQL（Druid）、Redis、Router、SSE 推送及异步落库全链路。

完整压测方法与四轮优化对比报告见：[docs/ai_stream_loadtest.md](../../docs/ai_stream_loadtest.md)。

---

## 文件清单

| 文件 | 用途 |
| --- | --- |
| `mock-llm-server.mjs` | 本地 OpenAI 兼容 Mock LLM 服务（支持流式 SSE、非流式 JSON、`/_stats`、`/_reset`） |
| `start-backend-loadtest.ps1` | Windows (PowerShell) 压测模式启动后端脚本（自动检测 `JAVA_HOME` / `PATH`） |
| `start-backend-loadtest.sh` | Linux / macOS (Bash) 压测模式启动后端脚本（自动检测 `JAVA_HOME` / `PATH`） |
| `ai-stream-loadtest.mjs` | 梯度并发 SSE 压测客户端，统计 TTFT/E2E（P50/P95/P99）、RPS、错误率并支持自动瓶颈熔断 |
| `results/*.json` | 各轮压测导出的原始 JSON 报告 |

---

## 环境前提

1. **JDK 21**（已配置 `JAVA_HOME` 或在 `PATH` 中可见 `java`）。
2. **Node.js 18+**（两个 `.mjs` 脚本零第三方依赖，无需 `npm install`）。
3. **基础中间件已启动**：MySQL 8.0+、Redis（以及项目当前启用的向量库/InfluxDB）。
4. 已有至少一个可用的登录账号与产品 ID（例如 `productId=1`）。

---

## 快速开始

### 1. 启动本地 Mock LLM（终端 1，跨平台通用）

```bash
node scripts/loadtest/mock-llm-server.mjs --port 18089 --ttft-ms 80 --chunks 12 --chunk-interval-ms 25
```

### 2. 打包并以压测模式启动后端（终端 2）

**Windows (PowerShell)：**

```powershell
.\mvnw.cmd clean package -DskipTests
powershell -ExecutionPolicy Bypass -File scripts/loadtest/start-backend-loadtest.ps1 -Xms 1g -Xmx 2g
```

**Linux / macOS (Bash)：**

```bash
./mvnw clean package -DskipTests
chmod +x scripts/loadtest/start-backend-loadtest.sh
./scripts/loadtest/start-backend-loadtest.sh --xms 1g --xmx 2g
```

> 如需指定特定 JDK 路径，可分别传 `-JdkHome "<path>"`（Windows）或 `--jdk-home "<path>"`（Linux/macOS）。

### 3. 运行梯度并发压测（终端 3，跨平台通用）

**方式 A：使用账号密码自动登录（最推荐）**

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

**方式 B：直接传已有 Token 或本地签发 JWT**

```bash
# 直接使用 Bearer Token
node scripts/loadtest/ai-stream-loadtest.mjs --token "<JWT_TOKEN>" --product-id 1 --stages 50,100,200

# 或使用 application.yaml 中的 jwt.secret 本地签发测试 Token
node scripts/loadtest/ai-stream-loadtest.mjs --username admin --jwt-secret "<jwt.secret>" --product-id 1 --stages 50,100,200
```

---

## 常用参数说明

### `ai-stream-loadtest.mjs`

| 参数 | 默认值 | 说明 |
| --- | --- | --- |
| `--base-url` | `http://127.0.0.1:8080` | IntelliConnect 后端地址 |
| `--product-id` | `0`（必填） | 压测目标产品 ID |
| `--username` / `--password` | 空 | 通过 `/api/v2/login` 自动获取 Token |
| `--token` | 空 | 直接传入现成 JWT Token |
| `--jwt-secret` | 空 | 配合 `--username` 本地签发测试 JWT |
| `--stages` | `50,100,200,400,800,1200,2000,3000,5000` | 并发梯度列表 |
| `--duration` | `20` | 每个并发梯度的持续秒数 |
| `--chat-mode` | `request` | 会话模式：`vu`（每虚拟用户复用多轮会话，最贴近真实业务）/ `request`（每请求新会话）/ `shared`（全员共享会话） |
| `--timeout-ms` | `30000` | 单次 SSE 请求超时毫秒数 |
| `--max-error-rate` | `0.05` | 自动熔断错误率阈值（5%） |
| `--max-p95-ttft-ms` | `5000` | 自动熔断 TTFT P95 阈值（ms） |
| `--max-p95-e2e-ms` | `10000` | 自动熔断 E2E P95 阈值（ms） |
| `--no-stop-on-bottleneck` | 关闭 | 传此参数则触发阈值后不自动停止，继续跑完所有梯度 |
| `--output` | 空 | 导出 JSON 报告路径 |

### `mock-llm-server.mjs`

| 参数 | 默认值 | 说明 |
| --- | --- | --- |
| `--host` | `127.0.0.1` | 监听地址 |
| `--port` | `18089` | 监听端口 |
| `--ttft-ms` | `80` | 模拟大模型首字延迟（ms） |
| `--chunks` | `12` | 每次流式回复的分片数 |
| `--chunk-interval-ms` | `25` | 相邻分片间隔（ms） |
| `--jitter-ms` | `10` | 随机抖动幅度（ms） |
