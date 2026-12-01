<div align="center">

<h2>SPlayer for CN Android Next</h2>

<p>面向中国安卓魔改系统特化的 SPlayer-Next 安卓版</p>

</div>

---

> [!IMPORTANT]
> **本项目仅供个人学习与技术研究，禁止商用、禁止二次分发牟利。**
> 请支持正版音乐：音频内容与版权归各音乐平台及版权方所有，本仓库**不提供、不分发**任何音频内容。
>
> **本 fork 的代码、文档与提交信息全部由 AI（大语言模型）生成。** 本仓库实际上以**自然语言**为主要编程语言：
> 人类作者只负责描述需求、决定取舍与验收结果，具体实现由 AI 依据这些描述直接产出并提交。
> 因此代码中难免存在 AI 生成内容常见的疏漏、不一致与未覆盖的边界情况，
> **不提供任何可用性或稳定性保证，使用风险自负**。
>
> 本仓库与上游 [SPlayer-Next](https://github.com/SPlayer-Dev/SPlayer-Next)、
> [SPlayer-for-Android-Next](https://github.com/SPlayer-CE/SPlayer-for-Android-Next) 无隶属或背书关系。
> 使用前请自行确认所在地区法律法规及各音乐平台的用户协议。

## 免责声明与开发方式

### 仅供学习

本仓库是一个**个人学习性质**的技术实验：研究 Android 端 WebView + Capacitor + Kotlin 原生层的混合架构、
国产 ROM 的后台保活边界、以及上游 SPlayer-Next 的渲染层如何移植到移动端。
它不是产品，没有客服、没有版本承诺，也不对数据安全与播放可用性负责。

### AI 生成

仓库内的每一行代码、每一份文档、每一条提交信息，均由 AI 在自然语言需求驱动下生成：

| 角色 | 承担的工作 |
| --- | --- |
| 人类作者 | 提出需求、指出问题、决定方向、验证结果 |
| AI | 阅读上游源码、设计实现、修改代码、编写文档、生成提交 |

也就是说，**自然语言是这个仓库的主要编程语言**，代码只是它的编译产物。
这带来了极快的迭代速度，也带来了真实的代价：可能存在未经真机验证的改动、风格不统一、
以及「看起来合理但不能工作」的实现。请把它当作一个可读、可改、可复现的学习样本，而不是可信赖的软件。

### 与上游的关系

本仓库是 SPlayer-Next 1.2.1 渲染层与 SPlayer-for-Android-Next Android 层的合并分支，
在此之上叠加了中国 ROM 保活、应用内自更新等特化能力。上游版权与许可遵循各自仓库的声明。
## 这是什么

本仓库基于 [SPlayer-Dev/SPlayer-Next](https://github.com/SPlayer-Dev/SPlayer-Next) **1.2.1** 的渲染层源码，叠加
[SPlayer-CE/SPlayer-for-Android-Next](https://github.com/SPlayer-CE/SPlayer-for-Android-Next) 的 Android（Capacitor + Kotlin）适配层，
并针对**国产 ROM 的后台杀进程行为**做了专项特化。与上游的关系：

| 来源 | 用途 |
| --- | --- |
| SPlayer-Next `1.2.1` | Vue 3 渲染层、插件系统、设置 Schema 的最新实现 |
| SPlayer-for-Android-Next `Android` | Capacitor 容器、Kotlin 原生层（播放/歌词/缓存/局域网）、内嵌 Node.js Mobile API、手机端 UI |
| 本仓库 | 中国 ROM 保活层、合并适配、APK 构建与 Release 流水线 |

> 上游 `electron/`、`native/`、`windows/` 三个桌面目录在本分支中不存在，构建目标是**唯一的 Android APK**。

## 特性

### 1. 中国 ROM 后台保活（默认零通知）

保活分成四层，按对用户的打扰程度从低到高排列，**默认状态下不会产生任何额外通知**：

| 层 | 机制 | 可见性 |
| --- | --- | --- |
| 播放中 | Media3 `MediaSessionService` 前台服务（播放器本来就有的媒体通知） | 只有媒体通知 |
| 空闲常驻 | `KeepAliveService`：普通后台服务 + `START_STICKY` + `stopWithTask=false`，被低内存回收后由系统重建 | 完全不可见 |
| 被清理后自愈 | `:guard` 独立进程 `BIND_IMPORTANT` 绑定（抬高 oomAdj，断连即重连拉起）+ `JobScheduler` 持久任务 + `AlarmManager`；开机/包替换广播属于系统豁免路径 | 完全不可见 |
| 可选「静默前台」 | 用户手动开启后升级为 `specialUse` 前台服务，`IMPORTANCE_MIN` 通道 + 静音 + 无角标 | 一条可被系统设置隐藏的极简通知 |

配套的国产 ROM 专项能力：

- **电池优化白名单**：一键跳转系统「忽略电池优化」授权，失败自动回落到电池设置页。
- **厂商自启动跳转**：内置小米/Redmi(HyperOS)、华为(HarmonyOS)、荣耀(MagicOS)、OPPO/realme/一加(ColorOS)、vivo/iQOO(OriginOS)、魅族(Flyme)、三星(One UI)、华硕、传音的 Activity 映射，逐个尝试后回落到应用详情页。
- **开机自启**：监听 `BOOT_COMPLETED` / `QUICKBOOT_POWERON` / `MY_PACKAGE_REPLACED` / `USER_PRESENT`，用户开过保活就自动恢复。
- **关闭入口唯一**：只有 App 设置页的开关（`KeepAlivePlugin.disable`）与通知栏显式动作能真正停止。系统回收、任务划掉、第三方清理器杀掉都不会停，会在 30 秒内自拉起。

> 零通知模式有一个客观前提：Android 12+ 禁止后台应用随意启动前台服务，而「用户把本应用加入电池优化白名单」是官方豁免路径之一。因此设置页会把「电池优化白名单」作为必做项引导；完成授权后，定时器拉回才真正生效。若你的 ROM 极端激进，可打开「静默前台服务」，用一条可静音的通知换取系统级前台身份。

**能力边界（必须知道）**：Android 平台不允许任何应用绕过「设置 → 应用 → 强行停止」。该操作会清空应用的定时器与广播接收，只有你重新打开 App 才会恢复保活。除此之外的所有路径都会被自动救回，这是无需 root / 设备管理员权限前提下能做到的上限。

### 2. 官方插件系统

渲染层的 `src/stores/plugins.ts`、`src/settings/categories/plugins.ts`、`src/components/settings/custom/Plugin*.vue` 与上游 1.2.1 保持一致；
插件运行时位于内嵌 Node.js Mobile（`API/plugins/`），提供加载器、LX 兼容层、插件市场、沙箱隔离与存储。插件目录在应用私有数据区，导入 `.js` 插件即可生效。

### 3. 手机端 UI 与原生能力

沿用 Android 分支的手机端实现：`FullPlayerMobile`（FLIP 封面飞行）、`AndroidMainLyricHost`（Kotlin Canvas 原生歌词 + 横竖屏所有权令牌）、`MobilePlayerBar`、`MobileFloatingNav`、
安全区适配、沉浸式状态栏、返回键手势、局域网同步、听歌识曲、本地音乐库（SAF + SQLite）、音源缓存与预载等。

### 4. 构建与发布

- [.github/workflows/build-android.yml](.github/workflows/build-android.yml)：push / PR / 手动触发构建分架构 APK，并发布到固定标签 [`latest`](../../releases/tag/latest) 的 Release。
- 产物命名：`SPlayer-CN-Android-<version>-<abi>.apk`（`arm64-v8a` / `armeabi-v7a` / `x86` / `x86_64`）。
- 签名：仓库配置 `ANDROID_KEYSTORE_BASE64` / `ANDROID_KEYSTORE_PASSWORD` / `ANDROID_KEY_ALIAS` / `ANDROID_KEY_PASSWORD` 四个 Secrets 时使用正式签名，否则回退 debug 签名（可直接安装）。

## 版本号与发布

版本号 = **上游基准版本** + **UTC 构建时间（YYMMDDHH）**，例如 `1.2.1.26120103`：

- 基准版本跟随 [SPlayer-Next](https://github.com/SPlayer-Dev/SPlayer-Next) 上游（`package.json` 的 `version`）；
- 后缀由 `scripts/gen-build-version.mjs` 在每次构建时生成，精确到小时，保证 Nightly 单调递增；
- Android `versionCode` 直接取后缀（8 位、单调、远低于 2.1e9 上限），版本比较时先比基准版本再比后缀（`src/utils/version.ts`）。

发布标签固定为 **`nightly`**（滚动更新，`releases/tag/nightly`），每天 UTC 18:00 定时构建，push 也会触发。
应用内「设置 → 关于 → 检查更新」会比对 `nightly` 发布里的安装包版本，走应用内下载 + 系统安装器安装（需一次性允许「安装未知应用」）。

## 本地构建

```bash
pnpm install                        # postinstall 会给 nodejs-mobile-cordova 打补丁
pnpm build:android                  # build:web -> cap sync -> 内嵌 Node 服务 -> 复制资源
cd android && ./gradlew assembleRelease
```

环境要求：Node.js >= 24、pnpm 12、JDK 21、Android SDK（compileSdk 36 / build-tools 36.0.0）。
只改 UI 时可 `pnpm dev` 起浏览器预览（原生插件降级为 no-op）。

## 目录速览

```
src/                     Vue 3 渲染层（与上游 1.2.1 同源）
src/services/bridge.ts   Android 平台抽象层（window.api 的 Android 实现）
src/plugins/             Capacitor 插件的前端封装（含 androidKeepAlive.ts）
API/                     内嵌 Node.js Mobile 服务（在线接口 / 歌词 / 插件运行时）
android/                 Capacitor + Kotlin 原生工程
  app/src/main/java/top/imsyy/splayer_next/android/power/   中国 ROM 保活层
shared/                  渲染层与内嵌 API 共享的类型与默认值
docs/                    VitePress 文档
```

保活层文件：

| 文件 | 职责 |
| --- | --- |
| `KeepAlivePreferences.kt` | 开关与用户关闭标记的唯一存储 |
| `KeepAliveService.kt` | 常驻服务主体（默认不发布通知） |
| `KeepAliveGuardService.kt` | `:guard` 进程互拉守卫 |
| `KeepAliveWatchdog.kt` | JobScheduler 周期任务 + AlarmManager 闹钟 |
| `KeepAliveReceiver.kt` | 开机 / 升级 / 闹钟 / 通知栏动作 |
| `KeepAliveJobService.kt` | 周期任务回调 |
| `KeepAliveNotification.kt` | 可选的极简静默前台通知 |
| `OemAutoStart.kt` | 国产 ROM 自启动 / 电池白名单跳转 |
| `KeepAlivePlugin.kt` | Capacitor 桥接（状态 / 开关 / 跳转） |

## 许可证与合规

上游采用 **AGPL-3.0**，本分支作为衍生作品同样遵循 AGPL-3.0：分发时必须提供完整源码并保留原始版权信息。
本项目仅用于个人学习与研究，不得用于商业或违法用途；依赖的第三方接口由使用者自行承担合规责任。
