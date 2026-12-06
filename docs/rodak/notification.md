# 设备通知协议

RodakOS 的消息中心通过 HTTPS 同步通知、已读状态和待办。启用 MQTT 时，IntelliConnect 在列表版本更新后发送变化提示。设备离线期间生成的通知会在后续 HTTPS 同步时出现。

## 变化提示和快照

开启 `rodak.aiot.enabled` 后，设备可从 Bootstrap 的 `endpoints.inbox` 和 `endpoints.inboxActions` 取得 HTTPS 路径。启用 MQTT 后，设备凭据的 `unifiedMqtt.topics.inbox_changed` 下发设备专属主题，例如 `devices/aa:bb:cc:dd:ee:ff/inbox/changed`。设备按 QoS 0 订阅。服务端在订阅后和列表版本更新时发送非保留消息，正文通过 HTTPS 获取。

```json
{"schemaVersion":1,"inboxRevision":3,"unreadCount":1}
```

提示可能重复或丢失。设备收到新版本提示时拉取完整快照，启动、重新绑定或定期同步时也可主动拉取。

```http
GET /api/v1/aiot/devices/inbox
Authorization: Bearer <device-token>
```

```json
{
  "code": 200,
  "message": "ok",
  "data": {
    "schemaVersion": 1,
    "inboxRevision": 3,
    "unreadCount": 1,
    "items": [
      {
        "noticeId": "f31db83b-2c67-347c-89b2-733dafd8bc3c",
        "kind": "notice",
        "title": "阳台浇水",
        "summary": "阳台浇水提醒时间到了",
        "body": "阳台浇水提醒时间到了",
        "createdAt": 1795929000,
        "unread": true,
        "revision": 1
      }
    ]
  }
}
```

`inboxRevision` 是当前设备绑定的列表版本，`revision` 是单条通知的版本，`createdAt` 是 Unix 秒。通知按时间从新到旧返回，最多 40 条，整个响应不超过 48 KiB。`unreadCount` 统计当前绑定的所有未读通知。

## 标记已读

```http
POST /api/v1/aiot/devices/inbox/actions
Authorization: Bearer <device-token>
Content-Type: application/json
```

```json
{"opId":"op-001","action":"read","noticeId":"f31db83b-2c67-347c-89b2-733dafd8bc3c","expectedRevision":1}
```

```json
{
  "code": 200,
  "message": "ok",
  "data": {
    "outcome": "applied",
    "inboxRevision": 4,
    "item": {
      "noticeId": "f31db83b-2c67-347c-89b2-733dafd8bc3c",
      "kind": "notice",
      "title": "阳台浇水",
      "summary": "阳台浇水提醒时间到了",
      "body": "阳台浇水提醒时间到了",
      "createdAt": 1795929000,
      "unread": false,
      "revision": 2
    }
  }
}
```

请求超时后，使用原 `opId` 和相同请求重试，服务端返回首次结果。同一 `opId` 配合不同请求返回业务码 `409`。如果单条通知的版本已更新，服务端返回 `outcome: "conflict"` 和当前的 `item`。记录不在当前设备绑定中，或对普通通知请求 `complete`、`snooze` 时，返回 `outcome: "rejected"`。

## 定时任务通知

定时任务支持仅提醒、执行命令和待办。Rodak 语音创建的任务发回当前设备，智控台新建待办时可以指定同一产品下已绑定的 Rodak 设备。微信和小智渠道的待办按普通提醒投递。面向 Rodak 的仅提醒和执行命令任务在触发时生成普通通知。 [创建和处理待办](../get_started/rodakos.md#创建和处理待办)

## Rodak 待办

服务端在创建待办时就写入消息中心，设备通过下一次快照取得记录。首次到点或重复提醒到点时，该条记录重新标为未读。标记已读不会改变提醒时间。完成待办会停止后续提醒，已完成记录仍可查看。取消日程会从设备撤下待办。设备重新绑定后使用新的消息中心。

待办记录沿用普通通知字段，并包含以下内容。

```json
{
  "noticeId": "d54f7e42-df93-4f14-ac6f-883dfac6d772",
  "kind": "todo",
  "title": "阳台浇水",
  "summary": "阳台浇水提醒时间到了！！！",
  "body": "阳台浇水提醒时间到了！！！",
  "createdAt": 1796032800,
  "unread": true,
  "revision": 1,
  "todo": {
    "taskId": "42",
    "occurrenceId": "42:1796036400",
    "state": "open",
    "dueAt": 1796036400
  }
}
```

`taskId` 标识待办，`occurrenceId` 标识当前提醒，`dueAt` 和推迟时返回的 `snoozedUntil` 均为 Unix 秒。`state` 取 `open`、`snoozed` 或 `done`。每次重复提醒都会更新当前提醒标识。

完成待办时向同一个动作接口提交 `taskId`。

```json
{"opId":"op-003","action":"complete","noticeId":"d54f7e42-df93-4f14-ac6f-883dfac6d772","expectedRevision":1,"taskId":"42"}
```

推迟时提交当前 `occurrenceId` 和 `snoozeMinutes`，支持 10、30、60 分钟。到期前从原提醒时间算起，到期后从服务端当前时间算起。下一次重复提醒仍按原计划触发。

```json
{"opId":"op-004","action":"snooze","noticeId":"d54f7e42-df93-4f14-ac6f-883dfac6d772","expectedRevision":1,"occurrenceId":"42:1796036400","snoozeMinutes":30}
```

完成或推迟成功时，服务端返回 `applied` 和更新后的记录，该记录同时标为已读。动作继续使用快照中的记录版本。记录版本或当前提醒已更新时，服务端返回 `conflict` 和当前记录。遇到冲突时用当前记录刷新界面，用户确认后可用新 `opId` 提交。请求结果未知时，沿用原 `opId` 和请求内容重试。

提醒到点时，在线设备也可通过主动播报朗读通知的正文。播报结束后，消息中心仍保留原有已读状态。[主动播报协议](announce.md)
