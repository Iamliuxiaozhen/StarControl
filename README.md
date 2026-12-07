# StarControl

**用手机控制 GTA V 故事模式的通缉等级。**

手机端（Android，Kotlin + Material 3）通过局域网直连电脑端的 ScriptHookVDotNet 脚本，
不需要云服务、不需要账号、不需要改游戏文件。除了随时把星级拨到 0–5，还提供三个额外模式：

| 模式 | 作用 |
| --- | --- |
| **锁定通缉等级** | 把星级钉在你选的等级上，警察既升不上去也降不下来 |
| **最大通缉等级** | 设定星级上限，例如「最多 2 星」 |
| **永不通缉** | 每帧强制清零，做任务/逛街全程没有警察 |

游戏里也能直接操作：电脑端脚本提供了一整套热键（`+` / `-` / `*` / 小键盘 1–5），
手机和键盘改的是同一份状态，两端实时同步。

<p align="center">
  <img src="docs/images/android-connected.png" width="300" alt="手机端：锁定在 3 星" />
  <img src="docs/images/android-connected-dark.png" width="300" alt="手机端深色主题" />
</p>

```
StarControl/
├── android/            # 手机端：Kotlin，Material 3，手写 TCP/UDP 客户端
├── pc/                 # 电脑端：.NET 解决方案
│   ├── src/StarControl.Core/     # 协议、JSON、状态机、局域网服务器（无游戏依赖）
│   ├── src/StarControl.Script/   # ScriptHookVDotNet 3 脚本（游戏内热键 + HUD）
│   ├── src/StarControl.Cli/      # 无游戏时的测试用控制台宿主
│   └── tests/                    # xUnit 测试
└── docs/PROTOCOL.md    # 通信协议（两端唯一事实来源）
```

## 它是怎么工作的

```
 手机 App ──── TCP 47821：命令 ────▶  PC 脚本
    │                                  │ 每帧读 Game.Player.WantedLevel
    │                                  │ 按当前模式算出「应该是几星」
    │                                  ▼ 写回 Game.Player.WantedLevel
    └───── TCP：状态推送 2 Hz ────────┘

 手机 App ──── UDP 47820：广播探测 ──▶ PC 脚本回一行 JSON（名称 + 端口）
```

* 手机不猜测星级，一切以电脑读到的游戏状态为准。
* 三种模式互斥；切换模式不会丢失你之前设定的锁定值/上限值。
* 电脑端每 500 ms 向订阅的手机推送一次状态（有变化时也会立即推送），手机界面因此始终和游戏一致。

## 快速开始

### 电脑端（需要正版 GTA V + ScriptHookV + ScriptHookVDotNet 3）

1. 安装 [ScriptHookV](http://www.dev-c.com/gtav/scripthookv/) 与
   [ScriptHookVDotNet 3](https://github.com/scripthookvdotnet/scripthookvdotnet/releases)（`ScriptHookVDotNet3.dll`）。
2. 构建脚本：

   ```bash
   cd pc
   dotnet build -c Release
   ```

   产物在 `pc/src/StarControl.Script/bin/Release/net48/`：把 `StarControl.dll` 和
   `StarControl.Core.dll` 一起复制到游戏的 `scripts/` 目录。
3. 启动游戏。左下角会出现 `StarControl is running. Phone port 47821.`，
   同时生成 `scripts/StarControl.ini`，可改端口、口令和热键
   （全部可用选项见 [docs/StarControl.ini.example](docs/StarControl.ini.example)）。

> 只想验证网络功能、不启动游戏？运行 `dotnet run --project pc/src/StarControl.Cli`，
> 它会用模拟状态起一个同样的服务器（见下文「无游戏测试」）。

### 手机端

1. 用 Android Studio 打开 `android/`，或直接构建：

   ```bash
   cd android
   ./gradlew assembleDebug
   ```

   产物 `android/app/build/outputs/apk/debug/app-debug.apk`。
2. 手机与电脑连同一个 Wi-Fi，打开 App：
   * 点「搜索电脑」自动发现，或手动填写电脑 IP + 端口 `47821`；
   * 如果电脑端 `StarControl.ini` 里设置了 `Token`，在「访问口令」里填一样的值；
   * 连接后即可拖动星级、开关三种模式。

### 游戏内热键（默认值，可在 INI 中修改）

| 按键 | 功能 |
| --- | --- |
| `+` / `-` | 通缉等级 +1 / −1 |
| `*` | 清除通缉 |
| 小键盘 `5` | 直接拉满 5 星 |
| 小键盘 `1` | 锁定 / 解锁当前星级 |
| 小键盘 `2` | 最大通缉等级开关 |
| 小键盘 `3` | 永不通缉开关 |
| 小键盘 `4` | 循环切换上限星级 |

### 一次打包两端

```bash
./scripts/package.sh
```

产物在 `dist/`：`StarControl-pc/`（含两个 DLL 和 INI 示例）与 APK。
如果配置了签名，APK 叫 `StarControl.apk`；否则是 `StarControl-unsigned.apk`（需自行签名后安装）。

### 发布 APK（可选）

`assembleRelease` 默认产出未签名的 `app-release-unsigned.apk`。想直接安装的话，
在 `android/` 下创建一次密钥并写一个 `keystore.properties`：

```bash
cd android
keytool -genkeypair -v -keystore starcontrol.jks -alias starcontrol \
  -keyalg RSA -keysize 2048 -validity 10000
```

```properties
# android/keystore.properties（已被 .gitignore 忽略，不要提交）
storeFile=starcontrol.jks
storePassword=你的口令
keyAlias=starcontrol
keyPassword=你的口令
```

之后 `./gradlew assembleRelease` 就会生成可安装的 `app-release.apk`。

## 无游戏测试

```bash
cd pc
dotnet run --project src/StarControl.Cli -- --port 47821 --name MyPC
```

然后用手机 App 连接，或者直接用脚本按 `docs/PROTOCOL.md` 发请求：

```bash
printf '{"id":1,"cmd":"set_mode","mode":"never"}\n' | nc 127.0.0.1 47821
```

## 开发

```bash
# 电脑端：单元测试 + 真实 socket 集成测试
cd pc && dotnet test

# 手机端：协议、交互逻辑、客户端重连，以及在 JVM 上真实跑 Activity 的 UI 测试
cd android && ./gradlew testDebugUnitTest

# 手机端：静态检查
cd android && ./gradlew lintDebug
```

电脑端的 `StarControl.Core` 不引用 ScriptHookVDotNet，因此可以在 Linux/macOS 上编译和测试；
只有 `StarControl.Script` 需要 .NET Framework 4.8（Windows）。

手机端的 UI 测试用 [Robolectric](https://robolectric.org/) 在 JVM 上加载真实的 Material 3 布局，
并连到一个假电脑（`FakePc`，走真实协议），所以不需要模拟器或真机。
首次运行会从 Maven 下载 Robolectric 的 Android 运行时 jar（约 145 MB）；
网络受限时可以设置镜像：

```bash
./gradlew testDebugUnitTest \
  -Drobolectric.dependency.repo.url=https://repo.huaweicloud.com/repository/maven
```

## 常见问题

**手机显示「未连接」，也搜不到电脑**

* 确认游戏已进入故事模式，并且左下角出现过 `StarControl is running. Phone port 47821.`。
* Windows 首次运行会弹防火墙询问，请允许「专用网络」；如果当时点了取消，
  到「Windows 安全中心 → 防火墙 → 允许应用通过防火墙」里给 `GTA5.exe` 放行 TCP+UDP。
* 路由器开了「AP 隔离」时广播发现会失效，直接在 App 里填电脑 IP。
* 端口被占用时脚本会启动失败并提示，改 `StarControl.ini` 里的 `Port` 即可（手机端填同样的值）。

**能连上但星级没反应**

* 看状态卡上的「Game not attached / 游戏未接入」：游戏在暂停菜单或加载中时脚本会暂停，
  这是正常的，回到游戏立即恢复。
* 注意手机与键盘改的是同一份状态：如果在游戏里按了 `*`（清空），App 会在 500 ms 内跟着变。
* 「永不通缉」开启时不能设置等级（会提示冲突），先把它关掉。

**想彻底确认没动存档**

脚本只写 `Game.Player.WantedLevel` 这个内存值，不读写存档文件，也不改游戏本体。

## 安全说明

* 默认没有口令：同一网络里能连到这台电脑的设备都可以控制星级。
  在意的话请在 `StarControl.ini` 里设置 `Token`，手机端填同样的口令。
* 脚本监听所有网卡：不要在有公网 IP 的机器上关掉防火墙；建议只放行「专用网络」，
  或在防火墙里把 TCP 47821 限制为本地子网。
* 只改内存中的通缉等级，不写存档、不改游戏文件；联机模式（GTA Online）不可用也不要去用。

## 许可证

[MIT](LICENSE)
