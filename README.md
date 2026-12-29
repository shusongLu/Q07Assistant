# Q07 Assistant (Q07 助手)

Q07 车机（长安启源 Q07 / SiEngine SE1000 / Android 11）上的车机助手 App：悬浮数据面板、侧摄像头打灯弹窗、HUD 同屏合成、导航 HUD / 导航数据抓取、媒体信息与车辆数据页面。

## 功能

- **数据面板**：悬浮窗展示电量、续航、电池电压/电流/功率、挡位、车速、转速、增程器等 SOA 车辆信号；支持多屏投屏。数据页“动力电池”栏目显示电池健康度 SOH（从 BCU CAN `0x2A5` 的 `BcuSoh` 读取）。
- **转向灯摄像头**：通过虚拟车车灯服务 `vehicle.light.turnLiInfo` 回调读取转向灯信号（双闪不触发），打灯自动弹出左侧/右侧摄像头画面；支持预连接（隐藏预连只解码不渲染，打灯或 HUD 抓帧时才全速绘制）。
- **HUD 转向灯同屏合成**：将原车 SR 车道画面与摄像头画面合成为 753×254 画面推送到 HUD；打灯结束后空闲透传，避免原车 SR 闪烁。
- **HUD 常驻接管**：通过本地 VPN 代理原车 HUD 流，左侧保留原车 SR/导航地图，右侧叠加实时输出/回收功率仪表（带正负号、方向与平滑动画，数字带与数据页一致的跳动过渡）；HUD 页轻点功率仪表会弹出样式选择，可在原条形（回收 80 / 输出 150）与新条形（回收 80 / 输出 160、分隔线偏左）间选择；打转向灯自动切补盲摄像头并叠加功率角标，仪表与角标位置可拖动自定义，接管开关持久化并随开机自动启动。
- **HUD 测试/调试页**：支持摄像头源、测试图源、合成模式、原车 HUD 流劫持与预览。
- **导航数据**：捕获原车导航 HUD 数据并在界面显示。
- **自定义音效（来自 SunlightWu/q07cam fork）**：新增“自定义音效”页，支持手机浏览器上传 MP3/WAV（车机热点下访问 `http://<车机IP>:8787/`），车机端用内置 `aotuv_enc` / `wav2wem` native 转为 Wwise Vorbis `.wem`，可分别设置车外迎宾、闭锁音效，支持试听、恢复车机设置里的原车音效快照。
- **其他**：主题切换、悬浮面板编辑、媒体/歌词显示、开机自启与系统减负开关等。

## 安装（推荐用 Release）

到本仓库的 **Releases** 页面下载最新版本：

- `Q07Installer-v1.6.apk`：手机端一键安装器（内置平台签名 carapp，不需要额外 helper）
  1. 手机开热点，车机连接该热点；
  2. 确认车机已开启网络 ADB（端口 5555）；
  3. 打开安装器，点“一键搜索并安装 carapp”，首次按提示在车机上允许 ADB 调试；
  4. 安装完成后日志会显示车机已装版本，正常应为 `versionName=3.17`。
- `Q07Assistant-v3.17.apk`：车机端 APK（v3.17，versionCode 46，内置音效编码 native 库），也可以用电脑执行：
  ```bash
  adb connect <车机IP>:5555
  adb install -r Q07Assistant-v3.17.apk
  adb shell pm grant com.changan.acscenter android.permission.WRITE_SECURE_SETTINGS
  adb shell appops set com.changan.acscenter SYSTEM_ALERT_WINDOW allow
  ```

> v3.16 起 carapp 改用平台签名以直接调用 netd，不再需要 `nethelper.apk`。从旧个人签名版本（如 v3.15）升级时，直接覆盖会因签名不一致失败：请先卸载旧版 carapp（会清除车机端设置），或使用新版安装器自动处理；新版安装器也会清理旧的 `de.dsa.ford.otaflash`。

首次使用按 App 内“设置/权限”页提示开启悬浮窗、通知监听、无障碍等权限。

## 构建

环境要求：

- JDK 17
- Android SDK（compileSdk 37，minSdk 30，targetSdk 30）
- 根目录创建 `local.properties` 指向 Android SDK，例如：
  ```properties
  sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk
  ```

构建 Release APK：

```bash
./gradlew :carapp:assembleRelease
# Windows: gradlew.bat :carapp:assembleRelease
```

输出：`carapp/build/outputs/apk/release/carapp-release.apk`。

### 签名与 CA 凭据

**车机端 carapp 使用 AOSP 公开平台签名**，相关文件已随仓库提供：

- `carapp/platform-release.jks`
- `carapp/keystore.properties`

平台签名用于获取系统 `NETWORK_STACK` 权限，由 carapp 直接调用 netd 设置 `eth0 accept_local`，因此 HUD 接管不再需要单独的 helper APK。请勿替换这套 carapp 签名，否则已安装用户无法覆盖升级；也确实因为它是公开平台 key，任何人都可能签出同包名的平台应用，仅适合本项目的自用/研究场景。

**手机端安装器**和可选的 **CA SDK 凭据**仍从仓库根目录 `keystore.properties` 读取（该文件已被 `.gitignore` 忽略，不要提交个人发布密钥和 CA secret）：

```properties
storeFile=path/to/your-release.jks
storePassword=...
keyAlias=...
keyPassword=...

# 可选：长安开发者平台 CA SDK 凭据；留空则使用 guest 占位值
caClientId=
caClientSecret=
preCaClientId=
preCaClientSecret=
```

## 源码结构

- `carapp/`：车机端 Android 应用（包名 `com.changan.acscenter`），包含界面、服务、权限与资产。
- `shellplugin/src/`：插件核心代码（`com.lushu.plugin.*`、`com.lushu.q07shell.api.*`），由 `carapp` 构建时合并编译。
- `carapp/src/main/assets/`：`api-model.json` 与 SOA HIDL 的 `soa*.dex` 运行依赖，已随仓库提供，无需额外拷贝。

## 说明

本项目为面向 Q07 车机的个人研究/自用工具，不同车机软件版本或权限策略可能导致部分功能不可用；使用风险自负。车机系统限制（禁止 root、部分厂商服务无法修改）在项目中没有绕过方案。
