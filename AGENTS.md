# AGENTS.md

本文档为在本项目中工作的 AI 编程助手（如 Codex、Claude Code、Antigravity 等）提供代码规范、架构指引与开发实践。

## Karpathy 编程原则

**Tradeoff:** 这些原则偏向谨慎而非速度。对于简单任务，自行判断。

### 1. 先思考再编码

**不要假设。不要隐藏困惑。展示权衡。**

实现之前：

- 明确说明你的假设。如果不确定，提问。
- 如果存在多种解释，展示它们 - 不要默默选择。
- 如果存在更简单的方法，说出来。必要时反驳。
- 如果某些事情不清楚，停下来。说明什么让你困惑。提问。

### 2. 简单优先

**解决问题的最小代码。不要投机。**

- 不添加超出要求的功能。
- 不为一次性使用的代码创建抽象。
- 不添加未请求的"灵活性"或"可配置性"。
- 不为不可能的场景添加错误处理。
- 如果 200 行可以是 50 行，重写它。

问自己："高级工程师会说这过度复杂了吗？" 如果是，简化。

### 3. 精确修改

**只修改必须修改的。只清理自己的遗留。**

编辑现有代码时：

- 不要"改进"相邻的代码、注释或格式。
- 不要重构没有问题的东西。
- 匹配现有风格，即使你会以不同方式做。
- 如果注意到不相关的死代码，提及它 - 不要删除它。

当你的更改产生孤立代码时：

- 删除你的更改使其未使用的导入/变量/函数。
- 除非被要求，不要删除预先存在的死代码。

测试：每一行更改都应该直接追溯到用户的请求。

### 4. 目标驱动执行

**定义成功标准。循环直到验证。**

将任务转化为可验证的目标：

- "添加验证" → "为无效输入编写测试，然后使它们通过"
- "修复 bug" → "编写重现它的测试，然后使它通过"
- "重构 X" → "确保测试在之前和之后都通过"

对于多步骤任务，说明简要计划：

```
1. [步骤] → 验证: [检查]
2. [步骤] → 验证: [检查]
3. [步骤] → 验证: [检查]
```

强大的成功标准让你能够独立循环。弱标准（"让它工作"）需要持续澄清。

---

**这些原则有效的标志：** diff 中更少不必要的更改，更少因过度复杂而重写，澄清问题在实现之前而不是错误之后提出。

---

## 项目概览

**本仓库是 SPlayer-Next 的 Android 分支**（`SPlayer-for-Android-Next`，版本 1.2.1）：以上游 SPlayer-Next 1.2.1 的渲染层为同源代码，叠加 Android（Capacitor + Kotlin）适配层，唯一的交付目标是 Android 应用。

- **Android 端（唯一构建目标）**：基于 **Capacitor + Android Kotlin**，使用 Media3/ExoPlayer 负责音频播放、Capacitor 原生插件打通底层接口，并运行内嵌 Node.js Mobile 提供在线 API、歌词解析与插件运行时。
- **渲染层**：`src/` 下的 Vue 3 + TypeScript 单页应用，由 `vite.config.android.ts` 打包进 WebView；`window.api` 契约在 Android 端由 `src/services/bridge.ts` 实现。
- **桌面端代码不在本仓库**：`electron/`（主进程 / 预加载脚本）、`native/`（Rust + NAPI-RS 原生模块）、`windows/`（独立歌词窗口）均已移除，因此没有 Electron 打包、Rust 构建与 Rust 测试命令，也没有 `build:{win,mac,linux}` 之类的桌面安装包命令。

## 常用命令

```bash
pnpm install                  # 安装依赖（postinstall 会打 nodejs-mobile-cordova 补丁）
pnpm dev                      # Android Web 预览（vite.config.android.ts）
pnpm typecheck                # 类型检查 (tsc + vue-tsc)
pnpm lint / format            # ESLint 代码检查 / Prettier 自动格式化
pnpm test:node / test:web     # 单元测试 (node:test / vitest)
pnpm build:web                # 构建 Android WebView 资源包至 dist/capacitor
pnpm cap:sync                 # 同步 dist/capacitor 资源至 android/ 目录（含原生库重铺）
pnpm prepare:nodejs-libs      # 重铺 cordova 生成工程的 CMake/libnode：cap sync 会清掉这些文件
pnpm build:android:node       # 打包嵌入式 API (API/mobile-entry.ts) 供 nodejs-mobile 使用
pnpm prepare:android:embedded # 复制嵌入式 Node 资源至 android/ 资源目录
pnpm build:android            # 完整安卓构建流水线 (build:web -> cap:sync -> build:android:node -> prepare)
pnpm android:check            # Kotlin 静态检查与编译 (ktlintCheck + compileKotlin + detekt，需 JDK 21)
pnpm android:format           # Kotlin 代码格式化 (ktlintFormat)
pnpm android:check:log        # 运行 Kotlin 检查并将输出写入 android-check.log
```

- **Web 预览**：`pnpm dev` 等价于 `pnpm exec vite --config vite.config.android.ts --host 0.0.0.0`，同时启动开发版嵌入式 API（`SP_API_PORT` 默认 13962）。浏览器预览不是原生容器，原生插件会降级为无操作或 HTML 音频播放。
- **原生构建**：执行 `pnpm build:android`，然后在 `android/` 目录下执行 `gradlew assembleDebug` 或 `gradlew assembleRelease`。
- **Kotlin 校验**：使用 `pnpm android:check`，环境必须为 JDK 21（JDK 17 会报 `invalid source release: 21`）。
- **补丁陷阱**：`postinstall` 必须执行 `tsx scripts/patch-nodejs-mobile-cordova.ts`，否则 Android 构建必定失败；安装依赖须在常规终端进行，避免沙盒环境报 EPERM 错误。

## 终端与环境

开发终端统一使用 Windows 下的 **Git Bash**。所有终端指令必须符合 Bash 语法（支持 `&&`、`cd` 等），禁止使用 PowerShell 特有语法；文件路径仍采用 Windows 格式（反斜杠或斜杠）。

## 架构体系

### 运行时分层

- **渲染层**（`src/`）：Vue 3 单页应用，`components` / `pages` / `stores` / `services` / `composables` 分层。
- **桥接层**（`src/services/bridge.ts`）：把 `window.api` 契约映射到 Capacitor 插件与内嵌 HTTP API；`src/main.ts` 在 Android 端执行 `(window as any).api = bridge`。
- **Android WebView**（`dist/capacitor`）：由 `vite.config.android.ts` 构建的同一份 Vue SPA，内置 `__SPLAYER_TARGET__ = "android"`。
- **Android 原生层**（`android/app/src/main/java/top/imsyy/splayer_next/android/`）：Capacitor 插件、Media3 播放管理、本地数据库/缓存/歌词、局域网服务与媒体通知。
- **嵌入式移动端 API**（`API/`）：Node.js Mobile 运行环境（`API/mobile-entry.ts`、`API/mobile-server.ts`），负责在线 API、歌词获取、插件系统以及 Kotlin 代理的接口。

### Android 运行时

Android 是基于 Capacitor 的构建目标，通过 `src/services/bridge.ts` 抽象抹平平台差异：

```
Vue App -> bridge.ts -> Capacitor 插件 / KotlinApiServer (:13962)
  -> AndroidNativePlaybackPlugin -> PlaybackManager -> Media3 ExoPlayer
  -> KotlinApiServer (:13962) -> Node.js Mobile API (:13233) 处理在线请求
```

- `capacitor.config.ts`：配置 `webDir = dist/capacitor`、透明背景、允许混合内容、状态栏全屏沉浸（`SystemBars.insetsHandling: "disable"`，安全区由 CSS 变量控制）。
- **API 桥接原则**：任何向 `window.api` 新增的方法，必须在 `bridge.ts` 中同步提供 Android 端的对应实现或降级空实现（no-op），否则在设备运行时会因找不到方法而崩溃。
- `MainActivity.kt` 注册插件：`AndroidNativePlaybackPlugin`、`AndroidClipboardPlugin`、`AndroidAppIconPlugin`、`AndroidLocalLyricPlugin`、`AndroidMainLyricPlugin`、`AndroidDownloadPlugin`、`AndroidCachePlugin`、`AndroidSongCachePlugin`、`AndroidLanSharePlugin`、`AndroidLibraryPlugin`、`ApiServerPlugin` 与 `ExternalApiPlugin`。
  - 在 `attachBaseContext` 中强制锁定 `config.fontScale = 1.0f`，防止系统辅助字体放大破坏 WebView 排版。
  - 在版本升级时（`versionCode` 变动）通过 `clearWebViewCacheOnUpgrade` 清除 WebView 资源缓存。
  - 横屏沉浸模式下同时隐藏状态栏与手势导航条（`PREF_IMMERSIVE_LANDSCAPE`）。
- `KotlinApiServer`：原生 NanoHTTPD 服务（端口 13962），处理健康检查、静态资源、局域网同步及缓存查询，并代理 `/api/*` 到 Node 移动服务（端口 13233）。

### Android 功能模块划分

- **播放与音频引擎**：
  - `AndroidNativePlaybackPlugin.kt`：向前端暴露起播、暂停、跳转、音量、均衡器、动态岛悬浮歌词及前台服务控制。
  - `PlaybackManager.kt`：拥有专用的 `HandlerThread("SPlayerPlayback", Process.THREAD_PRIORITY_AUDIO)`，统一驱动 ExoPlayer、MediaSession 与 Media3 `DefaultPreloadManager`（预载下一曲开头 10s）。跨线程交互严格通过 `runOnPlaybackThread`（异步）与 `onPlaybackThread`（同步）收口，状态读取使用 volatile 线程安全快照。
  - `PlaybackService.kt`：在 `onCreate` 中立即于主线程通过轻量占位通知升级为前台服务，彻底解耦播放线程拥塞，规避 Android 14+ 前台服务启动超时（FGS Timeout）崩溃。
  - `PlaybackUrlResolver.kt` + `android-router.ts`：插件解析音源候选并行竞速，极速缩短切歌延迟。
  - `webViewVisible` 机制：当 App 切到后台时，静默高频频谱/进度推送以节省功耗。
- **本地音乐库**：`AndroidLibraryPlugin.kt`、`LibraryScanner.kt`、`LibraryDatabase.kt` 结合 SAF 目录权限与 `jaudiotagger`，使用原生 SQLite 扫描和管理本地音频。
- **缓存体系**：`AndroidCachePlugin.kt`、`AndroidSongCachePlugin.kt`、`AudioCacheProvider.kt`、`AudioPrefetchTtlIndex.kt`，管理音频流缓存、封面、歌词 DB 缓存与启动清理。
- **歌词渲染系统**：
  - `AndroidLocalLyricPlugin.kt` 管理 SAF 歌词目录、字体导入与外挂歌词检索。
  - `AndroidMainLyricPlugin.kt` + `MainPlayerLyricOverlayView.kt`：全屏歌词 Canvas 原生渲染层。
  - `LyricBlurController.kt`：逐行模糊控制器，使用 0.5x 降采样位图 LRU 缓存（上限为最大堆内存的 1/8，介于 16MB~48MB 之间）、模糊档位双位图叠化切换；API 31+ 上对退场直绘行启用 `RenderNode` + `RenderEffect` GPU 硬件模糊。
  - `AndroidMainLyricHost.vue`：宿主适配层，使用模块级所有权令牌（`activeKotlinHostToken`）解决横竖屏旋转重建时的竞态清空问题，并逐帧上报弹出层触摸避让矩形（`touchExclusionSelector`）。
- **移动端全屏播放器 (FullPlayerMobile)**：
  - `FullPlayerMobile.vue` + `PlayerData.vue`：通过单层 CSS Grid 重叠布局消除位移回流，运用 FLIP 原则实现封面与文字的 60fps 平滑过渡。
  - 缩放计算基于较大矩形高度以避免文字模糊；麦克风等子图标通过透明度与位移过渡而非改变宽度（避免 Layout Reflow）；组件销毁时在 `onBeforeUnmount` 中严格清理动画定时器与 RAF；非 Hero 的副信息元素在起飞前淡出、返回时淡入。
- **局域网与外部 API**：`AndroidLanSharePlugin.kt`、`KotlinApiServer.kt` 负责跨端同步、网页端播放控制与受限外部 API 访问。

### 播放数据流

```
用户操作 → status/media store → bridge.ts
  → AndroidNativePlayback Capacitor 插件 (派发至 SPlayerPlayback 线程)
  → PlaybackManager (runOnPlaybackThread / onPlaybackThread)
  → ExoPlayer / MediaSession / DefaultPreloadManager
  → Capacitor 原生事件 (status/progress/ended/fft) 回传渲染进程
  → playback.ts 维持非响应式时间源同步
```

_注意：Android 端音频源必须是 WebView 或 ExoPlayer 安全的有效 URL（如 `/api/cache/song/play`、`/api/lanShare/audio`），禁止传入裸文件绝对路径或 `file://` 协议。_

### 状态管理

采用高低频分离的双层架构：

- `src/stores/status.ts`：Pinia 响应式状态（`position / duration / state / volume`），约 5Hz 低频更新，驱动进度条、播放按钮与基础 UI。
- `src/services/playback.ts`：非响应式普通变量。`getCurrentTime()` 在推送间隙进行线性插值；`usePlaybackTime()` 在 RAF 循环中读取，为歌词滚动与频谱提供 60fps 无额外 Vue 响应式开销的高性能驱动。
- `src/stores/media.ts`：Pinia + `shallowRef`，维护当前轻量 `Track` 及按需加载的 `TrackDetail`（只将当前曲目基本信息持久化到 sessionStorage，切勿持久化庞大的 TrackDetail 歌词对象）。

### 流媒体子系统 (Streaming)

流媒体能力统一从 `window.api.streaming` 进入，`src/stores/streaming.ts` 只保存服务器列表与浅响应式快照，不直连媒体服务器：

- 协议适配（Subsonic 协议族 / Jellyfin / Emby）与库同步由宿主侧实现；本仓库的 Android `bridge.ts` 目前对整族方法降级：`loadServers` 返回空列表，新增、连接、同步等写操作抛出 `STREAMING_NOT_SUPPORTED_ON_ANDROID`。新增流媒体 UI 时不要假设真机可用。
- 凭证与鉴权请求不进入渲染层；渲染层只传服务器与条目标识。

### 歌词系统

渲染管线（`src/services/lyric/`，Android WebView 与浏览器预览共享）：

- `loader.ts`：加载核心。按优先级调度：预载歌词 → 本地 TTML 库 → 在线首选平台 → 插件兜底 → 内嵌歌词。通过 `currentToken` 守卫并发竞态；已渲染有效歌词时若后续尝试失败绝不清空现有歌词。
- **TTML 自动升级机制**：仅在 `lyricSourcePreference === "auto"` 且网络 TTML 优于普通格式时触发尝试。用户显式指定的音源不会被静默篡改。单个平台失败仅丢弃该候选，不中断跨平台兜底。
- **解析与格式**：`ttml / qrc / krc / yrc / lrc / lys / ass / srt`，TTML 优先级最高。统一定义为 `LyricData`（`LyricLine/LyricWord/LyricSpan`）。
- **歌词渲染表面选择**：

| 条件（自上而下匹配）               | 渲染组件                              | 渲染机制                                                |
| ---------------------------------- | ------------------------------------- | ------------------------------------------------------- |
| `settings.lyric.engine === "amll"` | `Lyrics/AMLLLyrics.vue`               | `@applemusic-like-lyrics/core` LyricPlayer              |
| `isAndroid` (安卓环境)             | `FullPlayer/AndroidMainLyricHost.vue` | 双模适配器（Kotlin 原生 / Legacy Web）                  |
| 其它情况                           | `Lyrics/index.vue`                    | 自研物理动效引擎（逐词/逐行构建器、弹簧系统、间奏动画） |

`AndroidMainLyricHost` 细节：

- **kotlin 模式**：将解析好的歌词推送至原生 `MainPlayerLyricOverlayView.kt` 进行 Canvas 绘制。前端停止自身 RAF 歌词时钟（由原生主导），宿主负责视口同步、字体测量、弹窗触摸避让及所有权令牌保护。
- **legacy 模式**：在 WebView 内部渲染 Web 版 `Lyrics/index.vue`。

### 设置 Schema

声明式配置：分类定义在 `src/settings/categories/*.ts`，汇总于 `src/settings/schema.ts`（独立分区在 `src/settings/sections/`），类型在 `src/types/settings-schema.ts`（`SettingCategory → SettingSection → SettingItem`）。条目通过 `{ store: "settings" | "theme", path: "nested.path" }` 绑定，`system.*` 路径落到底层配置；i18n key 约定为 `settings.section.{id}` 与 `settings.{itemKey}.{label,description}`。

- `platform: "desktop"` 的分区与条目在 Android 端整体隐藏，桌面专属能力一律用它过滤；`visible: () => false` 用于隐藏后端尚未实现的能力。

### 类型与路径别名

| 别名        | 指向      | 使用方                 |
| ----------- | --------- | ---------------------- |
| `@/`        | `src/`    | 渲染层（tsconfig.web） |
| `@shared/*` | `shared/` | 渲染层与嵌入式 API     |

桌面时代的 `@main/`、`@windows/`、`@splayer/*` 别名随对应目录一并移除。

## Android 关键踩坑经验与核心禁忌

1. **接口冷启动超时拒绝**：`apiFetch` 在 Node.js Mobile 未就绪时会**直接 reject** 抛出 `[bridge] embedded API is not ready`，绝不会 resolve `{ok: false}`。所有带 loading 的异步调用必须包裹在 `try ... finally` 中结束 loading 态。
2. **前台服务启动超时崩溃（Android 14+ FGS Timeout）**：Android 14+ 要求调用 `startForegroundService()` 后约 10 秒内必须调用 `Service.startForeground()`。若将该调用排队到专属音频线程，慢速设备在初始化 ExoPlayer/PreloadManager 时会直接触发 `ForegroundServiceDidNotStartInTimeException` 导致 App 闪退。**解决方案**：`PlaybackService.onCreate` 必须在主线程立即使用轻量级占位通知提升为前台服务，之后再异步连接音频线程并在就绪后更新为 MediaStyle 完整通知。
3. **Media3 播放线程安全铁律**：ExoPlayer、MediaSession 与 `DefaultPreloadManager` 必须且只能在专属 `SPlayerPlayback` HandlerThread 上操作，绝对禁止从 Android 主线程或 Capacitor 桥接线程直接触碰！所有公开 API 必须通过 `runOnPlaybackThread`（异步）或 `onPlaybackThread`（同步锁）派发；跨线程状态读取走 volatile 缓存快照。
4. **屏幕旋转导致原生歌词空白（所有权令牌机制）**：在移动端横竖屏切换时，竖屏与横屏两个 `AndroidMainLyricHost.vue` 实例会在同一次 Vue Patch 中相继卸载与挂载。如果旧实例卸载时的 `clear()` 比新实例的 `setLyrics()` 晚一步到达原生层，刚装载的歌词就会被清空且不再恢复。**解决方案**：使用模块作用域所有权令牌 `activeKotlinHostToken`，旧实例在 `onBeforeUnmount` 发现令牌已被新实例接管时，主动跳过清理。
5. **原生歌词 Canvas 模糊与功耗控制**：在 Canvas 上逐帧生成大半径模糊位图会引发剧烈的 GC 抖动和掉帧。`LyricBlurController.kt` 规范：
   - 位图 LRU 缓存预算上限严格限制为堆内存的 1/8（16MB~48MB）。
   - 采用 0.5x 降采样渲染模糊位图（计算开销降至 1/8，视觉近无损）。
   - 档位变化过渡期采用「起点档 + 目标档」双位图叠化，禁止逐帧新建位图。
   - 处于退场浮动衰减态的动态行，在 API 31+ 上录入 `RenderNode` 并通过 GPU `RenderEffect` 进行硬件模糊（限制最多 3 个实例），低版本则直绘无模糊。
6. **移动端 Hero FLIP 动效防抖与无泄漏**：
   - 严禁对 `width`、`font-size` 等引发 Layout Reflow（重排）的属性做动画，一律使用 CSS `transform: translate3d(...) scale(...)` 与 `opacity`。
   - 文本缩放的基准矩形（layoutRect）必须选择字号较大的那一侧，从大到小 scale 保持清晰，从小放大必定失真。
   - 麦克风等伴随图标通过透明度渐隐并让相邻文字平移覆盖其空间，不要压缩宽度。
   - 组件卸载时（`onBeforeUnmount`）必须清理 `heroTransitionTimer` 和 `cancelAnimationFrame`。
   - 不参与飞行的副信息（标签、专辑、来源等）在动画起飞前先行淡出，返回时淡入。
7. **原生歌词层全局置顶误触避让**：原生歌词 View 叠加在 WebView 之上，默认优先吞噬所有触摸事件。当展示竖屏快捷操作弹窗时，必须由前端通过 `touchExclusionSelector` 获取 DOM 物理像素矩形，逐帧推送给原生层注册避让区，避免弹窗点击被穿透识别为歌词点击定位。
8. **内嵌 Node API 禁止劫持全局 DNS**：切勿在 `API/mobile-entry.ts` 中猴子补丁篡改全局 `dns.lookup`，否则会导致 `listen(13233, "127.0.0.1")` 被 Fake-IP 代理篡改造成端口绑定失败。DNS 覆盖已收敛于 `API/public-dns.ts` 中的 Agent 级控制。内嵌环境为 **Node 12.19.0**，不支持全局 fetch、`node:` 协议前缀（靠 esbuild 插件剥离）和现代 API。
9. **依赖安装后补丁链条**：`postinstall` 必须执行 `tsx scripts/patch-nodejs-mobile-cordova.ts`，否则 Android 构建必定失败。安装依赖须在常规终端进行，避免沙盒环境报 EPERM 错误。同一链条上还有 `cap sync`：它会整目录重建 `android/capacitor-cordova-android-plugins`，把 Gradle CMake 依赖的 `libs/cdvnodejsmobile`（CMakeLists / native-lib.cpp / cordova-bridge.cpp / libnode.so）一起删掉，随后 `configureCMakeDebug` 直接报 CXX1400。`pnpm cap:sync` 已内置 `prepare:nodejs-libs` 复原这一步，绕过它直接跑 `npx cap sync android` 后必须补跑一次。
10. **WebView 字体与缓存规范**：`MainActivity` 必须锁定 `config.fontScale = 1.0f`，版本升级时必须清理 WebView 缓存。

---

## 编码规范与最佳实践

### 注释规范

- 项目内所有业务代码注释**统一使用中文**。
- 导出方法使用规范 JSDoc 标注参数与返回值说明。
- 严禁出现无意义的分隔线（如 `// ────`）、冗长叙述性废话、显而易见的废话注释。仅在**设计原因不直观**时撰写注释。

### 代码组织与精简

- 提倡通过合理拆分文件组织代码，禁止使用大块注释分隔单个巨型文件。
- 拒绝为仅有 1~2 处调用的场景过度封装通用 Helper 函数。
- 严禁添加“以防万一”的臆想防御性代码，不预设不可达分支的兜底。
- 无需配置化的数值直接写死为具名常量，不要增加配置复杂度。

### 内存与性能纪律

- **图片按显示尺寸取用**：高斯模糊、取色及列表场景一律使用 300px 的 `cover` 缩略图；原图仅用于全屏大封面与海报导出。大图增加 `decoding="async"`。
- **严控合成层**：严禁在未定长列表中滥用 CSS `will-change`；全屏 `filter: blur` 和 `backdrop-filter` 必须克制使用。
- **后台与隐藏静默**：高频数据推送（`position` / `fftData`）在窗口隐藏或 App 切后台时必须静默停止；Canvas 渲染与 RAF 循环在不可见时必须暂停。
- **内存缓存必须有界**：所有模块级 Map/Array 缓存必须配备淘汰机制（LRU / 计数驱逐），严禁常驻保存单曲以外的庞大对象。

### 数据类型与存储规范

- 统一使用 **毫秒（ms）** 作为前端时间基准；原生侧给出的秒值必须在前端边界换算为毫秒，不要让秒值流入 UI 与歌词管线。
- 存储轻量曲目集合使用 `shallowRef`，避免 Deep Proxy 深度劫持引发的卡顿。
- 保存至 IndexedDB 前必须使用 `toRaw` 脱除 Vue 响应式代理，规避 `DataCloneError`。

### 弹窗体系 (Popup Layers)

- `SDialog`、`SDrawer`、`SPopover` 内部同时承载着上游的统一层级管理（`usePopupZIndex`）与 Android 平台特化（返回键关闭 `useBackClosable`、防自动聚焦 `preventOpenAutoFocus`、悬停转点击降级等），修改弹窗组件时切勿漏掉任意一方的逻辑。

### 自动导入与生成文件

- 模板中可直接使用 `src/components/` 下的 UI 组件、`vue / pinia / vue-router / @vueuse/core / vue-i18n` 组合式 API 与图标；脚本中需要引用图标或工具函数时才显式 `import`（现有页面两种写法并存，改动时保持文件内一致）。
- 不要手改 `auto-imports.d.ts` 与 `components.d.ts`，它们由构建期插件生成。

### i18n

- 渲染层使用 `vue-i18n`，词条位于 `src/i18n/locales/{zh-CN,en-US}.json`；新增文案必须同时补齐两种语言。

### 验证流程 (Verification Loop)

在完成代码修改后，必须按需运行对应检查：

- 涉及 TS/Vue 改动：`pnpm typecheck`。
- 涉及代码风格改动：`pnpm lint`。
- 涉及测试覆盖模块：`pnpm test:node` / `pnpm test:web`。
- 涉及 Android Kotlin：`pnpm android:check`（需要 JDK 21）。
- 提交前确保 Prettier 格式化（双引号、分号、100 字符宽、尾随逗号）。

### Git 提交规范

遵循 Conventional Commits 规范，使用**中文单行摘要**：`<type>: <summary>`（例如：`feat: ...`、`fix: ...`、`refactor: ...`、`perf: ...`）。
