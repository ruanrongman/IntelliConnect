# IntelliConnect

> 一个由创万联社区开发的智慧物联网平台内核（首个专为AI智能体设计的物联网平台内核）

> 本项目正在快速开发中，文档正不断更新，欢迎提issue或email提醒作者。

## 概述
* 本项目基于springboot3.5.7开发，使用spring security作为安全框架
* 配备物模型(属性，功能和事件模块)和完善的监控模块
* 支持多种大模型(Qwen3系列，GLM系列，DeepSeek v4等先进模型)和先进的Agent智能体技术提供出色的AI智能，可以快速搭建智能物联网应用(首个基于Agent智能体设计的物联网平台)
* 支持ReAct提示词和Function Calling双模式Agent工具调用
* 支持知识库技术，可以针对专有领域构建知识库使得智能体更贴心
* 支持MCP协议（模型上下文协议），支持多端点WebSocket连接，可自由扩展智能体能力
* 支持云电脑（基于OpenSandbox沙箱），智能体可执行shell命令和文件编辑，会话级隔离，完成代码运行等复杂多步任务
* 支持快速构建智能语音应用，支持语音识别和语音合成，支持高质量音频（16/24/48kHz采样率）
* 支持多种iot协议，使用emqx exhook作为mqtt通讯，可扩展性强
* 支持OTA空中升级技术，支持设备昵称管理
* 支持微信小程序和微信服务号
* 支持小智AI硬件
* 支持 RodakOS 设备接入，提供配对绑定、实时语音、遥测、设备影子、远程控制和消息中心
* 支持AI文本调试界面，实时流式对话和历史消息持久化
* 支持系统级全局角色审核和产品级青少年保护：可编辑审核要求，支持 Jev/普通 LLM、适龄回答提示及最近两小时会话限制
* 支持 TypeSafe Jev 结构化评估，以及本地 Laya 多语言模型情绪识别
* 使用常见的mysql和redis数据库，上手简单
* 支持时序数据库influxdb

## 安装运行
> 推荐使用 Docker 安装，Compose 文件位于 `docker/docker-compose.yml`，执行 `docker-compose up -d` 可初始化
mysql,redis,emqx和influxdb环境。
* 安装mysql和redis数据库，高性能运行推荐安装时序数据库influxdb
* 安装EMQX集群,并配置好exhook，本项目使用exhook作为mqtt消息的处理器
* 安装java21环境
* 修改配置文件application.yaml(设置ddl-auto为update模式)
* java -XX:+UseZGC -XX:+ZGenerational -jar IntelliConnect-1.8-SNAPSHOT.jar

具体安装细节请看快速开始章节。

## 功能模块

| 功能模块                | 状态 | 描述                            |
|---------------------|------|-------------------------------|
| **首句响应**            | ✅ | 唤醒词响应时间 <1秒，极速响应体验            |
| **平均响应速度**          | ✅ | 平均对话响应时间 <2.5秒，流畅对话体验         |
| **双向流式交互**          | ✅ | 支持阿里,minimax流式播放，实时语音输入和回复输出  |
| **用户端**             | ✅ | 友好的用户端操作界面，列表式管理，适合多设备管理      |
| **角色配置和语义路由设置**     | ✅ | 角色设置和语义路由设置分离，用户体验更佳          |
| **MCP接入点**          | ✅ | 基于角色的MCP工具接入点，支持多端点WebSocket连接，扩展功能接入 |
| **MCP服务**           | ✅ | SSE MCP接入方式，支持更多第三方服务集成       |
| **云电脑**             | ✅ | 基于OpenSandbox沙箱的智能体云电脑，支持bash命令执行和文件编辑，会话级隔离与预热池 |
| **Function Calling**  | ✅ | 支持ReAct提示词和原生Function Calling双模式工具调用 |
| **Function Call安抚词** | ✅ | 工具调用前置安抚词，提升用户体验              |
| **长期记忆**            | ✅ | 根据用户对话，提取关键信息记录，智能记忆管理        |
| **知识库**             | ✅ | RAG检索知识库（后期拓展图知识库），文档上传，智能检索  |
| **记忆总结**            | ✅ | 基于知识库长期记忆总结，智能对话分析            |
| **多设备协同**           | ✅ | AB设备协同控制（物模型MQTT独立信道），全屋智能协同工作 |
| **OTA固件升级**         | ✅ | 固件上传，主动升级，被动升级以及远程设备管理        |
| **远程控制**            | ✅ | 支持远程控制设备，强大的物联网智能控制能力         |
| **设备数据可视化**         | ✅ | 数据可视化，设备数据可视化，设备在线/离线状态       |
| **事件告警**            | ✅ | 设备错误告警，设备异常处理，邮件下发，微信告警       |
| **Skills技能整合** | ✅ | 重磅功能，独家提供智能体Skills集成          |
| **微信小智**            | ✅ | 重磅功能，独家提供微信小程序，服务号集成          |
| **原生知识图谱**          | ✅ | 重磅功能，原生知识图谱，知识图谱可视化和智能遗忘机制    |
| **定时任务**          | ✅ | 支持仅提醒、执行命令和待办。Rodak 设备可查看、推迟和完成待办 |
| **AI文本调试**          | ✅ | SSE流式文本对话调试界面，历史消息持久化，支持实时Agent交互调试 |
| **青少年保护**         | ✅ | 产品级角色安全审核、适龄回答提示、监护人同意判断，以及按 chatId 统计最近两小时用户消息并限制对话 |
| **全局角色审核**       | ✅ | 管理员级开关和可编辑审核要求，默认安全规则不可删除，支持 Jev 与普通 LLM，异常放行并记录告警 |
| **Jev 结构化评估**     | ✅ | 支持 TypeSafe Jev 的 noul、choice、score 问题类型及有限重试 |
| **Laya 情绪识别**      | ✅ | 通过本地 Laya Jev 兼容服务为 EmotionTool 提供 CPU/GPU 情绪识别 |
| **高质量音频**          | ✅ | 支持16/24/48kHz采样率，20/40/60ms帧时长，按连接动态协商 |
| **DeepSeek v4**       | ✅ | 支持DeepSeek v4系列模型，提供更强大的推理能力 |

### 开发中功能 🚧

| 功能模块 | 状态 | 描述 |
|---------|------|------|
| **MQTT协议** | 🚧 | 支持MQTT通信协议，长连接、服务端主动唤醒 |
| **混合模式角色** | 🚧 | 支持多角色混合模式，通过不同唤醒词唤醒不同角色（自动切换） |
| **声纹识别** | 🚧 | 支持声纹识别功能，实现个性化语音助手 |
| **多语言支持** | 🚧 | 支持多语言界面，满足不同地区用户需求 |
| **自定义插件系统** | 🚧 | 支持自定义插件开发，扩展系统功能 |
| **聊天数据可视化** | 🚧 | 聊天频率统计图表等数据可视化功能，监控对话数据趋势 |

## 项目特色
* 极简主义，层次分明，符合mvc分层结构
* 完善的物模型抽象，使得iot开发者可以专注于业务本身
* AI能力丰富，支持Multi-Agent技术，快速开发AI智能应用

## 接入微信服务号使用效果

<video  controls="controls" width="500" height="200">
<source src="../video/demo.mp4" type="video/mp4">
</video>

## 小智硬件接入效果
<video  controls="controls" width="500" height="200">
<source src="../video/demo3.mp4" type="video/mp4">
</video>

## Agent语音交互效果

<video  controls="controls" width="500" height="200">
<source src="../video/demo2.mp4" type="video/mp4">
</video>

## 交流群

欢迎加入群聊一起交流讨论有关Aiot相关的话题，免费获取智控台的前端源码，链接过期了可以issue或email提醒一下作者。

<div style="width: 250px;margin: 0 auto;">
    <img src="./images/wechat-community-group-2-2026-12-21.jpg" width="250px"/>
</div>

## 相关能力文档

- [RodakOS 接入、Rodak 协议与小智协议对比](get_started/rodakos.md)
- [Rodak 协议参考](rodak/README.md)
- [全局角色审核、青少年保护、Jev 与 Laya 情绪能力](ai_safety_and_emotion.md)
- [云电脑（OpenSandbox 沙箱）](sandbox/cloud_computer.md)
- [会话工作区](ai_chat/workspace.md)
- [Jev 独立客户端](jev-client.md)
- [Laya Jev 兼容服务](../laya-jev/README.md)


## 贡献

本人正在尝试一些更加完善的抽象模式，支持更多的物联网协议和数据存储形式以及Agent智能体技术，如果你有更好的建议，欢迎一起讨论交流。
