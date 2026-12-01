# 交付说明

## 一、代码基线

| 项 | 值 |
| --- | --- |
| 上游渲染层 | `SPlayer-Dev/SPlayer-Next` `dev` @ 1.2.1 |
| Android 适配层 | `SPlayer-CE/SPlayer-for-Android-Next` `Android` 分支 |
| 合并基点 | `dc8eab18496faa41d5c8e72d12927b5fcb29e845` |
| 远端仓库 | `urarattas/SPlayer-for-CNAndroid-Next`（main） |

## 二、中国 ROM 保活层（`android/.../android/power/`，9 个文件）

| 文件 | 职责 |
| --- | --- |
| `KeepAlivePreferences.kt` | 开关、用户关闭标记、静默前台开关、拉起计数、闹钟时间戳、跨进程标记文件 |
| `KeepAliveService.kt` | sticky 常驻；每次 `startForegroundService` 都在 5 秒内登记前台；登记失败即自停并抑制重排 |
| `KeepAliveNotification.kt` | 常驻/瞬态两种前台登记；`specialUse`（14+）/ `MANIFEST`（10~13）；静默模式带停止按钮 |
| `KeepAliveGuardService.kt` | `:guard` 进程 `BIND_IMPORTANT` 绑定主服务，断连重连并兜底 |
| `KeepAliveWatchdog.kt` | 周期 Job + 加急 Job（无时间约束）+ 闹钟（不自我推迟） |
| `KeepAliveReceiver.kt` | 开机 / 包替换 / 定时器 / 通知停止按钮；`exported=false` |
| `KeepAliveJobService.kt` | 任务执行入口 |
| `OemAutoStart.kt` | 9 家国产 ROM 自启动跳转 + 电池白名单申请 |
| `KeepAlivePlugin.kt` | Capacitor 桥接；`enable` 失败回滚 |

## 三、验证结果（本轮真实执行，非纸面）

| 环节 | 命令 | 结果 |
| --- | --- | --- |
| 类型检查（含模板） | `vue-tsc --noEmit -p tsconfig.web.json` | **0 错误** |
| Web 构建 | `vite build --config vite.config.android.ts` | 成功（仅 chunk 体积等 warning） |
| Capacitor 同步 | `cap sync android` | 成功（3 个 Capacitor 插件 + nodejs-mobile-cordova） |
| 内嵌 Node 打包 | `tsx scripts/build-android-node.ts` | 成功 |
| 资源注入 | `tsx scripts/prepare-android-embedded.ts` | 成功 |
| Kotlin 编译 | `gradlew compileReleaseKotlin` | **BUILD SUCCESSFUL** |
| 打包 APK | `gradlew assembleRelease` | **BUILD SUCCESSFUL**，4 个 ABI |
| APK 校验 | `aapt2 dump badging` | `top.imsyy.splayer_next` / versionCode 121 / versionName 1.2.1 / 保活权限齐全 |

本地产出（自签名，仅用于验证；CI 会用 Secrets 或 debug 签名）：

- `dist-android/SPlayer-CN-Android-1.2.1-arm64-v8a.apk (83.2MB)`
- `dist-android/SPlayer-CN-Android-1.2.1-armeabi-v7a.apk (82.6MB)`
- `dist-android/SPlayer-CN-Android-1.2.1-x86.apk (83.4MB)`
- `dist-android/SPlayer-CN-Android-1.2.1-x86_64.apk (87.1MB)`

## 四、本轮修复的真实问题

### 类型/接口（vue-tsc 驱动）

- `shared/types/lyrics.ts` 重新导出 `LyricLine/LyricWord/LyricSpan/LyricLanguage`
- `playFrom` 兼容上游 `{ startIndex, context }` 调用（恢复 6 个页面播放全部）
- `bridge` 补齐 20+ 上游新增 API 的 Android 占位；`update` 段返回合法 `UpdateState`
- 播放内核补 `getActiveDeviceId`；`preset.fuckDjMode`、`player.coverLayout` 补类型与默认值
- 用户 store 乐观更新局部变量、`toggleLike` 可选曲目、`currentLikedPlaylistId` 取 `.value`、`ensureLikedPlaylist` 改 async
- `UiZoomDialog` 接受 `number | null`；`Artist/Collection` 模板空值收窄；`plugins` store 清理未用变量

### 构建（vite / esbuild / gradle 驱动）

- `QuickActionsMenu.vue` 的 `var(--s-surface-variant / 0.3, …)` 非法 CSS → 改为 `rgb(var(--s-surface-bright) / 0.3)`
- `shared/types/plugin.ts` 补回 `PLUGIN_TYPES`/`PluginType` 与 `PluginManifest.type`（内嵌插件运行时依赖）
- **CI 缺少 NDK/CMake**：nodejs-mobile-cordova 通过 CMake 构建 JNI，AGP 默认要求 NDK r27 + CMake 3.22.1 → 已加入 workflow
- **CI 的 ABI 正则错误**：`app-<abi>-release.apk` 原正则匹配不到，会把 4 个包覆盖成 1 个 `universal` → 已改为 `s/^app-(.*)-release$/\1/` 并加 4 包数量校验
- 删除上游重构后的 `FullPlayer/{background,layouts,shared,context.ts}`、`AutoMixComponents/automix` 死代码与 4 个只测桌面预载体系的 spec

### 保活层（两轮审阅驱动）

- Capacitor `reject` 重载误用、`bridge.ts` 缺 import
- 导出广播可被第三方关闭保活 → `exported=false`
- `stopSelf` 未登记前台导致 FGS 超时崩溃 → 登记失败自停并抑制重排
- 闹钟被周期任务覆盖 → 独立 requestCode + 时间戳去重
- 加急 Job 同时设 `setMinimumLatency` 必抛异常（划掉任务即闪退）→ 移除延迟约束
- 守卫进程改用 `bindService`；开关状态跨进程读旧值 → 增加标记文件

## 五、仍需真机验证

1. 保活实际存活（开机、划任务、清理器、Doze）：`adb shell dumpsys activity services top.imsyy.splayer_next | grep -i keepalive`
2. 播放/歌词/局域网的端到端行为（本仓库只做到「能编译能打包」）
3. CI 首次运行（推送已完成，Actions 页面可看）

## 六、本地环境说明（仅本机验证用，未入库）

- JDK 21 / Android SDK 36 / NDK 27.0.12077973 / CMake 3.22.1 均临时装在 `.work/tools` 与 `.work/android-sdk`
- `android/local.properties`、`android/key.properties`、`android/app/release.keystore` 均为本地临时文件，已在 `.gitignore`
- 若要在本机复跑：`npm install`（会跑 postinstall 打 nodejs-mobile 补丁）→ `npm run build:web` → `npx cap sync android` → `npx tsx scripts/build-android-node.ts` → `npx tsx scripts/prepare-android-embedded.ts` → `gradlew assembleRelease`
