# IntelliConnect 开放平台接入

平台注册用户登录后自行创建应用和 API Key，选择允许应用使用的产品。第三方软件拿到 Key 后即可操作授权资源，无需另行注册、登录或刷新 JWT。每个应用可同时持有多把密钥，密钥共享应用授权的产品和日额度，各自拥有独立权限、分钟限额和到期时间。

## 升级与配置

- 旧库升级前备份，先检查 `ota_xiaozhi` 是否存在重复的 `device_id`。确认数据归属后再执行 [一次性 MySQL 迁移](sql/20261229_open_api.sql)。脚本不清理历史数据。已通过 Hibernate 自动建表或更新过的库先比对结构，避免重复执行 DDL。
- 已部署旧版开放平台且 `api_application` 尚无 `owner_user_id` 列的库，只需执行 [应用所有者增量迁移](sql/20261229_open_api_owner.sql)，不要再运行完整脚本。历史应用和硬件激活应用的所有者为空，保留原有管理方式，不按创建人名称自动分配给个人账号。
- 已部署旧版开放平台且尚无 `api_application_provider` 表的库，执行 [应用供应商授权增量迁移](sql/20261230_open_api_provider.sql)。
- 继续使用现有 Redis，配对码消费需要 Redis 6.2 或以上。生产环境通过 HTTPS、WSS 转发 `/open/v1/`、`/api/v2/` 和设备路径，并保留 Authorization、Device-Id、Client-Id 等请求头。不要把请求头、激活请求体或发放结果记入代理日志。
- 模型能力采用「用户供应商授权 + 第三方应用自主选择」的多租户模式，不再使用全局 `open-api.models` 白名单配置。用户在供应商管理页面配置自己的模型供应商，在应用管理页面勾选允许使用的供应商；第三方通过 `providerId + modelName` 选择模型，服务端实时校验用户归属、应用授权与模型归属，且不向外部暴露供应商密钥或地址。撤销供应商授权后应用立即失去调用权限。
- 固件沿用原有 `ota.bin.path`、`ota.bin.url` 配置。确认设备可以访问该下载地址。仅把固件上传和发布权限授予可信发布系统。
- 升级时统一切换后台节点。新服务能接收旧版本尚未过期的后台配对码，旧节点无法解析新的 Device Token。

## 注册用户自行创建

1. 登录平台，进入 **系统管理 → API Key 管理**。点击 **新建应用**，填写应用名称。新应用默认没有任何产品授权。
2. 在 **产品授权** 中从已绑定产品里选择需要的产品，逐个确认授权。例如，张三有 A、B、C 三个产品，只给应用授权 A 和 B。即使密钥具有 `product:read` 权限，也无法列出或直接访问 C。
3. 点击 **创建 API Key**，勾选必要的 Scope，设置有效期和每分钟请求数。保存弹窗中的完整密钥，关闭后只能看到前缀。

每把密钥可访问的已有产品取决于应用授权与账号当前绑定的交集。移除应用授权只影响该应用。账号解绑产品时会撤销该账号名下所有应用对该产品的授权，以后重新绑定也需要重新授权。授权同一产品给多个应用会共享该产品、设备和升级配置。只有需要创建新产品时才勾选 `product:write`，新产品会同时绑定到所属普通账号和当前应用，并受平台 `product-limit` 限制。

普通用户每个应用最多授权 10 个产品、100 台设备，每日最多 10000 次请求，每把密钥每分钟最多 60 次。后台按登录账号 ID 隔离个人应用、密钥与日志。管理员可管理自己的应用及历史和硬件等无个人所有者的应用，不能操作其他用户的个人应用。管理员管理自己的应用时沿用平台已有的全产品访问权限，密钥仍须逐个授权产品。

密钥由 32 个随机字节生成，服务端持久化 SHA-256 摘要及显示前缀。轮换时先发新密钥，调用方切换后撤销旧密钥。停用可以恢复，撤销不可恢复。禁用应用后所有 Key 均停止接受新请求，已绑定设备独立运行。

管理接口使用平台注册账号的 JWT，前缀为 `/api/v2/open`。

| 请求 | 参数 |
| --- | --- |
| `GET /applications` | `page`、`size`，默认 1、20 |
| `POST /applications` | `name` 必填。`productLimit`、`deviceLimit`、`dailyLimit` 可选，默认分别为 10、100、10000 |
| `GET /applications/{id}` | 应用、密钥元数据、已授权的 `productIds`、普通用户可选的 `products`（仅 ID 和名称）、已授权的 `providerIds`、可选的 `providers`（仅 ID、名称和类型，不含密钥）、设备数、可选 Scope |
| `PUT /applications/{id}/enabled` | 查询参数 `enabled=true` 或 `false` |
| `PUT /applications/{id}/products/{productId}` | 授权产品 |
| `DELETE /applications/{id}/products/{productId}` | 移除产品授权，保留产品和设备 |
| `PUT /applications/{id}/providers/{providerId}` | 授权模型供应商给当前应用（校验归属） |
| `DELETE /applications/{id}/providers/{providerId}` | 撤销模型供应商授权，撤销后立即失效 |
| `POST /applications/{id}/keys` | `name`、`scopes` 字符串数组、`requestsPerMinute`、可选 ISO 8601 时间 `expiresAt`，返回 `data.secret` |
| `PUT /applications/{id}/keys/{keyId}` | 查询参数 `state=DISABLE`、`ENABLE` 或 `REVOKE` |
| `GET /applications/{id}/logs` | `page`、`size`，记录通过认证和配额检查后的 HTTP 方法、路由模板、状态、耗时和 Key ID |
| `POST /activation-tickets` | 仅管理员用于硬件出厂，`deviceId`、`expiresAt`，返回一次性激活凭证 `data.secret` |

## 第三方调用

以下为 PowerShell 示例。将服务地址和密钥分别放入环境变量 `IC_BASE_URL` 和 `IC_API_KEY`，请勿将密钥硬编码到分发的软件或通用固件。

```powershell
$base = "$env:IC_BASE_URL/open/v1"
$headers = @{ Authorization = "Bearer $env:IC_API_KEY" }
Invoke-RestMethod "$base/me" -Headers $headers
```

创建智能体需要 `agent:write`。以下示例同时创建产品，需要 `product:write`。如果已有产品，可传入已授权且没有角色的 `productId`。角色审核未通过时会回滚本次创建。

```powershell
$body = @{
  assistantName = '小智'
  userName = '主人'
  role = '编程老师'
  roleIntroduction = '通过简短的例子讲解编程概念。'
  voice = 'cosy_v3_flash_longanyang'
} | ConvertTo-Json
$agent = (Invoke-RestMethod "$base/agents" -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body $body).data
$agent | Select-Object agentId, productId
```

绑定设备需要 `device:bind`。设备请求原有 `/xiaozhi/ota/` 或通过语音获取六位配对码，五分钟内使用一次。保留前导零。设备需提供稳定、非空的 Client-Id，后续 OTA 会检查该值。

```powershell
$bind = @{ agentId = $agent.agentId; code = (Read-Host '配对码'); nickName = '机器人' } | ConvertTo-Json
Invoke-RestMethod "$base/devices/bind" -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body $bind
```

发布 OTA 需要 `ota:upload` 与 `ota:publish`。上传使用 multipart/form-data，以下示例需要 PowerShell 7。发布会替换该产品当前的升级配置，设备下次检查时获取版本号与下载链接。先在测试产品上验证固件与硬件型号相符。

```powershell
$form = @{ productId = $agent.productId; name = 'board-2.1.0'; file = Get-Item ./board.bin }
$firmware = (Invoke-RestMethod "$base/firmwares" -Method Post -Headers $headers -Form $form).data
$release = @{ productId = $agent.productId; firmwareId = $firmware.firmwareId; version = '2.1.0' } | ConvertTo-Json
Invoke-RestMethod "$base/ota/publish" -Method Post -Headers $headers -ContentType 'application/json' -Body $release
```

## 接口与权限

前缀为 `/open/v1`。分页接口使用 `pageNum` 和 `pageSize`，默认 1、20，单页至多 100 条。成功响应使用项目的 `JsonResult`，读取 `success`、`data`、`errorCode` 和 `errorMsg`。先检查 HTTP 状态，再检查 `success`。部分原业务校验返回 HTTP 200 和 `success=false`。

| 请求 | 所需 Scope | 说明 |
| --- | --- | --- |
| `GET /me` | 有效 Key | 查看当前应用和资源用量 |
| `GET /permissions` | 有效 Key | 查看当前 Key 授权 |
| `GET /usage` | 有效 Key | 查看当天请求用量（包含本次） |
| `GET /products` | `product:read` | 产品分页 |
| `GET /products/{id}` | `product:read` | 产品详情 |
| `POST /products` | `product:write` | 新建产品并自动授权，传 `name` |
| `GET /agents` | `agent:read` | 智能体分页 |
| `GET /agents/{id}` | `agent:read` | 智能体详情 |
| `POST /agents` | `agent:write` | 新建智能体，省略 `productId` 时另需 `product:write` |
| `PUT /agents/{id}` | `agent:write` | 完整更新角色，修改音色另需 `voice:write` |
| `DELETE /agents/{id}` | `agent:delete` | 删除角色，保留产品 |
| `GET /voices` | `voice:read` | 可用音色 |
| `GET /providers` | `model:read` | 当前应用已授权的模型供应商列表（脱敏，不含密钥） |
| `GET /providers/{providerId}/models` | `model:read` | 查询指定已授权供应商下的可用模型列表 |
| `GET /models` | `model:read` | 按已授权供应商分组返回可用模型列表 |
| `PUT /agents/{id}/voice` | `voice:write` | 提交 `voice` 切换音色 |
| `PUT /agents/{id}/voice-settings` | `voice:write` | 提交 `pitch` 和 `speed`，均在 0.5 到 2.0 之间 |
| `PUT /agents/{id}/model` | `model:write` | 提交 `providerId`、`modelName`、`toolsId`，服务端实时校验用户归属、应用授权与模型归属 |
| `GET /devices` | `device:read` | 设备分页 |
| `GET /devices/{id}` | `device:read` | 按绑定记录 ID 查询设备 |
| `PUT /devices/{id}` | `device:write` | 提交 `nickName` 改名 |
| `GET /devices/stats` | `device:read` | 在线数与总数 |
| `POST /devices/bind` | `device:bind` | 按配对码绑定 |
| `POST /devices/unbind` | `device:unbind` | 传绑定记录 `id` 解绑 |
| `GET /firmwares` | `ota:read` | 固件分页 |
| `GET /firmwares/{id}` | `ota:read` | 固件详情 |
| `POST /firmwares` | `ota:upload` | 上传 `.bin` 文件 |
| `DELETE /firmwares/{id}` | `ota:delete` | 删除未被引用的固件 |
| `POST /ota/publish` | `ota:publish` | 按产品设置升级包 |
| `GET /ota/releases` | `ota:read` | 升级配置分页 |
| `DELETE /ota/releases/{id}` | `ota:publish` | 取消指定升级配置 |

智能体路径中的 ID 是角色记录 ID，设备路径中的 ID 是绑定记录 ID。固件返回 `firmwareId`，升级配置返回 `id`、`productId`、`otaId` 和 `versionName`。产品密钥、设备连接凭证和供应商密钥不会出现在这些列表里。

| HTTP 状态 | 处理 |
| --- | --- |
| 400 | 检查请求字段、模型、音色和激活码 |
| 401 | 检查 Key 格式、有效期、应用状态或激活凭证 |
| 403 | 缺少操作权限 |
| 404 | 资源不存在或未授权 |
| 409 | 产品或设备额度不足、重复绑定或已撤销 |
| 429 | 触发每把 Key 的分钟限额或应用每日限额 |
| 503 | 认证或限流存储不可用，稍后重试 |

Redis 以 UTC 自然日和自然分钟为窗口，一次原子操作检查两个计数器。通过限流后，即使业务校验失败也计入额度。调用 `/usage` 同样计数。API Key 不作为登录凭据，不可用于管理后台。

## 硬件免注册激活

1. 管理员在 API Key 管理页为指定设备签发 `ic_act_` 凭证，通过可信出厂流程或独立渠道交付给配套软件。每台设备使用不同凭证。
2. 配套软件在首次激活时调用 `POST /open/v1/activate`。这是唯一无需 API Key 的开放接口，必须提交有效凭证、匹配的设备 ID 和设备后续 OTA 请求使用的稳定 Client-Id。此接口独立于原小智协议的激活轮询。
3. 服务端在同一事务内消费凭证、创建独立应用和默认智能体、绑定设备，返回 `appId`、`productId`、`agentId`、`bindingId` 和一次性显示的 `apiKey`。若响应丢失，由管理员为该应用轮换密钥。
4. 默认配置为 1 个产品、1 台设备、每日 1000 次、每分钟 30 次。自动发放的密钥可读产品、设备、固件，可读写人设和音色，不含固件发布、设备解绑、模型切换或新建产品权限。

```json
{
  "deviceId": "board-001",
  "clientId": "replace-with-stable-device-client-id",
  "ticket": "ic_act_REPLACE_WITH_TICKET"
}
```

## 设备连接

已绑定设备继续从 OTA 响应的 `websocket.token` 读取连接凭证。独立的 `ic_dt_` 凭证在 Redis 中按摘要存储，有效期 24 小时。重连前若凭证过期或 Redis 数据丢失，需要重新请求 OTA。连接时校验绑定记录、产品和 Device-Id，设备视觉仅可调用 `POST /api/v2/vision/explain`。历史用户 JWT 连接仍按原有产品权限校验。

应用新绑定会记录 Client-Id 摘要。历史记录和原后台按 MAC 绑定的设备沿用原 OTA 识别流程，不强制补录。Client-Id 是兼容现有协议的标识，硬件出厂凭证承担首次自动授权。解绑后旧 Device Token 无法再建立连接，当前节点的对应会话在事务提交后关闭。多节点部署需要另行同步活动连接关闭事件。

## 验证

使用 JDK 21。测试使用 H2 和 Spring Security，配置独立的本地测试 Redis 端口时会额外执行真实限流和 OTA 链路测试。不要连接生产 Redis。

```powershell
.\mvnw.cmd "-Dtest=OpenApiIntegrationTest,OtaXiaozhiServiceImplTest,OtaXiaozhiImportServiceTest,XiaoZhiWebsocketMessageTest" "-Dopen.redis.port=16479" test
```
