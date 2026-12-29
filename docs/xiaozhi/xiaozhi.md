## 什么是AI小智
AI小智是由虾哥研发的一款以情感交互为核心的开源AI语音对话系统，它通过多模态交互、低延迟响应和开源生态，实现了从“工具”到“情感伙伴”的跨越。
其终端代码完全开源，并由开源社区提供了多种设备客户端，适合作为aiot平台的语音终端接入。

## 如何将AI小智接入本平台
> 注意：本平台使用的是AI小智的开源终端代码，AI小智的终端代码用于商业用途请联系作者获取授权。
> 以下接入属于开发者使用教程，如需简单体验请直接使用本平台提供的智控台进行体验。
* 1. 获取AI小智终端代码：[https://github.com/78/xiaozhi-esp32](https://github.com/78/xiaozhi-esp32)
* 2. 在后端 application.yaml 中填写设备能够访问的地址，重启后端。

```yaml
ota:
  xiaozhi:
    baseurl: https://iot.example.com
```

升级时将旧的 `ota.xiaozhi.url`（环境变量 `OTA_XIAOZHI_URL`）改为 `ota.xiaozhi.baseurl`（`OTA_XIAOZHI_BASEURL`），协议从 ws/wss 改为 http/https。可以包含端口和代理路径前缀，无需填写 OTA 路径。上例生成 `https://iot.example.com/xiaozhi/ota/`，语音与 MCP 使用 wss。反向代理须同时转发 HTTP 和 WebSocket。局域网可使用服务器的局域网 IP，127.0.0.1 和 localhost 在设备上指向设备本身。固件下载地址仍由 ota.bin.url 单独设置。

* 3. 已烧录小智固件的设备可通过 USB 数据线连接电脑。在桌面 Chrome 或 Edge 通过 HTTPS 或 localhost 打开管理页，进入小智设备管理，点击「配置设备」。关闭其他串口工具，选择串口，必要时按住 BOOT 并点按 RESET 进入下载模式。核对 OTA 地址、NVS 分区及 wifi/ota_url 后确认写入，校验完成前不要断电或拔线。仅对已确认运行小智固件的设备使用，写入中断可能导致设置丢失。若设备未自动启动，松开 BOOT 后按 RESET。也可在支持自定义 OTA 的固件配网页手动填写同一地址。

* 4. 设备联网后会请求 OTA，未绑定时会播报验证码。在「新建配置」中绑定，或使用下面的接口。
```bash
curl -X POST "http://localhost:8080/api/v2/xiaozhi/otaManage" \
   --header 'Authorization: {your token}' \
   -H "accept: */*" \
   -H "Content-Type: application/json" \
   -d "{\"code\":\"{你的验证码}\",\"productId\":0}"
```
其中code为验证码，productId为产品id。 
至此小智AI应该绑定成功后，AI小智就会开始工作，并可以无缝对接本平台的全部功能，使用其多智能体的能力。

## 批量绑定设备

在小智设备管理页选择「批量绑定设备」并下载 Excel 模板。保留首行表头，替换示例行，每行填写一台设备的 MAC 地址、设备昵称和已有的产品名称。同一个 `.xlsx` 文件可填写多个产品，最多填 100 台设备，文件大小不能超过 1 MB。

上传后点击「开始绑定」。正确的行会直接绑定，失败的行会显示原表行号和原因。修正失败行后可再次上传。绑定成功后重启设备生效。

## 高质量音频
本平台支持可配置的高质量音频参数，设备连接时可协商音频参数：
- **采样率**: 支持 16kHz、24kHz、48kHz
- **帧时长**: 支持 20ms、40ms、60ms
- 音频参数根据设备能力按连接动态协商，无需手动配置

## 设备昵称
小智设备支持设置昵称（nickname），便于区分同一产品下的多个设备：
- 昵称在OTA绑定或MCP连接时设置
- 可通过 `GET /api/v2/memoryByNickName` 接口按昵称查询设备记忆

## Rodak 与小智协议对比

IntelliConnect 同时提供小智和 RodakOS 接入。请按设备运行的固件选择接入入口。详见 [Rodak 与小智协议对比](../get_started/rodakos.md#rodak-与小智协议对比)。
