# StarControl 通信协议 v1

手机（Android）与电脑（PC / GTA V 脚本）之间通过 **局域网** 直接通信，不依赖任何云服务。
本文件是两端唯一的协议事实来源；任何一端改动协议都必须同时更新这里和 `docs/` 下的说明。

## 1. 传输层

| 用途 | 类型 | 端口（默认） |
| --- | --- | --- |
| 控制与状态同步 | TCP | `47821` |
| 局域网自动发现 | UDP 广播 | `47820` |

* 字符集：UTF-8，**禁止 BOM**。
* 分帧：每条消息是一行 JSON，以 `\n` 结束（不包含在 JSON 内）。
* 单行长度上限：4 KiB。超过即视为协议错误并断开连接。
* 服务端（PC）为每个 TCP 连接单独维护订阅状态；一个 PC 可同时接受多个手机连接。

## 2. 自动发现

手机向 `255.255.255.255:47820`（以及本机所在子网的定向广播地址）发送：

```
STARCONTROL_DISCOVER_V1\n
```

电脑收到后回复一行 JSON：

```json
{"service":"starcontrol","version":1,"name":"DESKTOP-ABC","port":47821,"game":"GTA V"}
```

* `name`：电脑主机名，仅用于界面展示，手机不得据此做路由判断。
* 手机应兼容没有发现能力的环境：允许手动填写 IP 与端口。

## 3. 请求 / 响应

手机 → 电脑：

```json
{"id": 7, "cmd": "get_state"}
```

* `id`：客户端自增整数，回包会原样带回；同一连接内必须单调递增。
* `cmd`：命令名，见下表。
* 可选字段 `token`：当电脑端配置了访问口令时，**每条请求**都必须携带。

电脑 → 手机（成功）：

```json
{"id": 7, "ok": true, "state": { ... }}
```

电脑 → 手机（失败）：

```json
{"id": 7, "ok": false, "error": {"code": "invalid_level", "message": "level must be 0..5"}}
```

### 3.1 命令表

| `cmd` | 附带字段 | 说明 |
| --- | --- | --- |
| `get_state` | — | 只读，返回当前完整状态 |
| `set_level` | `level`: 0–5 | 直接把通缉等级设为指定值 |
| `set_mode` | `mode`: 见下；`level`: 可选 0–5 | 切换模式；`locked` 与 `max` 必须带 `level` |
| `subscribe` | — | 订阅状态推送，之后电脑以 2 Hz（每 500 ms）推送 `event: state` |
| `unsubscribe` | — | 取消推送 |
| `ping` | — | 心跳，返回 `{"id":n,"ok":true}` |

`set_mode` 的 `mode` 取值：

| `mode` | 行为 |
| --- | --- |
| `normal` | 正常模式：GTA 自己管理通缉等级 |
| `locked` | 锁定：每帧把等级钉在 `level` |
| `max` | 上限：等级被限制在 `level`（0–5）以内 |
| `never` | 永不通缉：每帧强制清零 |

* 在 `never` 模式下调用 `set_level` 会返回 `mode_conflict`，手机端应先切回 `normal`。
* `locked` / `max` 模式下调用 `set_level` 的含义：前者把锁定目标改成新等级，后者表示「`level` 不超过上限」。

三种特殊模式**互斥**；切换模式时会清除其它模式的生效状态。
`set_mode` 成功后，电脑端回包中的 `state` 即为新状态。

### 3.2 状态对象

```json
{
  "version": 1,
  "wantedLevel": 3,
  "mode": "locked",
  "lockedLevel": 3,
  "maxLevel": 5,
  "gameRunning": true,
  "playerAlive": true,
  "timestamp": 1765000000
}
```

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `version` | int | 协议版本，当前为 `1` |
| `wantedLevel` | int 0–5 | 玩家当前通缉等级（只读，来自游戏） |
| `mode` | string | `normal` / `locked` / `max` / `never` |
| `lockedLevel` | int 0–5 | 锁定模式的目标等级（即使当前不在锁定模式也保留） |
| `maxLevel` | int 0–5 | 上限模式的上限（即使当前不在上限模式也保留） |
| `gameRunning` | bool | 电脑端脚本是否已接入游戏 |
| `playerAlive` | bool | 玩家是否存活；未知时为 `false` |
| `timestamp` | int | 电脑端生成该状态的 Unix 秒 |

### 3.3 状态推送

订阅后，电脑主动发送（不带 `id`）：

```json
{"event": "state", "state": { ... }}
```

* 仅在状态发生变化或每 500 ms 时发送，二者取先到者。
* 推送与请求响应可以交错出现在同一条 TCP 连接上，手机按 `event` / `id` 区分。

### 3.4 心跳与空闲超时

* 电脑端对**超过 90 秒没有任何入站数据**的连接直接断开，用于回收半开连接。
* 手机端在连接期间每 20 秒发送一次 `ping`，因此长时间挂着也不会被踢；
  收到 `ping` 回包也算一次入站数据，会刷新计时。
* 只要订阅有效，电脑端每 500 ms 主动推送，因此**出站**流量不受该超时限制。

## 4. 错误码

| `code` | 含义 |
| --- | --- |
| `bad_request` | JSON 无法解析、缺少字段、类型错误 |
| `unknown_cmd` | 未知命令 |
| `invalid_level` | 等级超出 0–5 |
| `invalid_mode` | 未知模式 |
| `unauthorized` | 口令缺失或错误 |
| `mode_conflict` | 当前模式不允许该操作（例如「永不通缉」开启时设置等级） |
| `internal_error` | 电脑端内部异常 |

## 5. 兼容性约定

* 电脑端收到未知字段必须忽略；手机端收到未知字段/未知 `event` 必须忽略。
* 新增命令时 `version` 保持不变；只有破坏性变更才升 `version`。
* `wantedLevel` 永远以电脑端读取到的游戏状态为准，手机不做本地推算。
