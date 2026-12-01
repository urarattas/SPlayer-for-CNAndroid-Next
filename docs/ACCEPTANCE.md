# 验收清单

## 已实际执行的验证（本机）

| 检查 | 方式 | 结果 |
| --- | --- | --- |
| 合并冲突 | 全仓库 grep | 0 |
| 类型检查（含 Vue 模板） | `vue-tsc --noEmit -p tsconfig.web.json` | 0 错误 |
| Web 打包 | `vite build --config vite.config.android.ts` | 成功 |
| Capacitor 同步 | `cap sync android` | 成功 |
| 内嵌 Node 服务 | `tsx scripts/build-android-node.ts` | 成功 |
| 原生资源注入 | `tsx scripts/prepare-android-embedded.ts` | 成功 |
| Kotlin 编译 | `gradlew compileReleaseKotlin` | BUILD SUCCESSFUL |
| APK 打包 | `gradlew assembleRelease` | BUILD SUCCESSFUL，4 ABI |
| APK 元数据 | `aapt2 dump badging` | 包名/版本号/保活权限/abi 正确 |
| 模块引用 | 扫描全部 import | 0 缺失、0 未声明依赖 |
| JSON / YAML | 全量解析 | 0 错误 |
| Manifest | 标签平衡 | 平衡（21 开 / 21 闭 / 36 自闭合） |

## 移动端交互与更新（本轮新增）

| 项 | 内容 |
| --- | --- |
| 去横滑 | 登录弹窗按钮改换行 + 视口宽度上限；收藏页移动端 tab 改等宽分段；MCP 配置代码块改自动换行 |
| 设置成页面 | 新增 `/settings` 路由页（复用 SettingsContent），深链与 Android 返回键走路由；移除旧弹窗外壳 |
| 应用自更新 | `AppUpdatePlugin.kt` 负责下载与拉起系统安装器；`bridge.update` 比对 `nightly` Release 的版本号，支持下载进度与「安装未知应用」引导 |
| 版本号 | `1.2.1.YYMMDDHH`，versionCode 取同一串数字，发布标签 `nightly`，每天 UTC 18:00 定时构建 |

## 启动链路修复（真机反馈驱动）

现象：真机停在启动图（只有 logo），无法进入应用。

根因：`src/bootstrap.ts` 在 `window.api` 尚未注入时就调用 `window.api.window.ready()`。Electron 端由 preload 预置，
Android 端却是 `main.ts` 模块初始化时才 `(window).api = bridge`，而 `main.ts` 是 bootstrap 之后才动态导入的；
于是启动层抛 `TypeError: Cannot read properties of undefined (reading 'window')`，`catch` 里又调用 `window.api.window.startupFailed`
再抛一次，最终永久停在启动图。

修复：

1. `bootstrap.ts` 在 `ready()` 之前按需动态 `import("@/services/bridge")`，Android 端先注入 `window.api`；
2. `ready()`/`startupFailed()` 全部改成可选调用，失败路径不再依赖 `window.api`；
3. 启动失败时把错误堆栈直接渲染到启动层，避免再次出现「只有 logo 的冻结屏」；
4. 首屏交接超时护栏（8s）：`initPlayer()` 或原生桥挂起时也交出启动层；
5. `mountApplication` 只记录 `initPlayer()` 的错误，播放后端异常不再阻塞首屏。

## 单元测试现状（本机 vitest）

`npx vitest run --config vitest.config.ts`：**35 个文件 / 161 个用例，145 通过、16 失败**。失败分类：

| 类别 | 数量 | 原因 | 影响 |
| --- | --- | --- | --- |
| `@material/material-color-utilities` 模块解析失败 | 4 个套件 | 本机用 npm 安装，该包 ESM 入口与 pnpm 安装结果不同（CI/真机构建正常，vite 构建已通过） | 仅本机测试环境 |
| 测试环境缺少 `window.api` | 3 个套件 | `bridge` 在模块初始化时读取 `installType/platform/osInfo`（Android 下短路，不会崩） | 需要补 mock 才能跑 |
| `sourceRecovery.spec.ts` | 9 个用例 | 合并后播放内核与本用例期望的行为漂移 | 需按新内核重写用例 |
| `user.spec.ts` 等 | 3 个用例 | 用例仍按上游 `song_like` + 单参 `toggleLike` 断言 | 需按合并后的实现更新 |

CI 不跑单测（桌面时代的 test workflow 已删除），因此这些失败**不影响 APK 产出**，但属于后续要还的技术债。

## 仍需真机

```bash
adb install -r dist-android/SPlayer-CN-Android-1.2.1-arm64-v8a.apk
# 设置 → 后台保活 → 开启（通知栏不应新增任何通知）
adb shell dumpsys activity services top.imsyy.splayer_next | grep -i keepalive
adb shell am kill top.imsyy.splayer_next    # 模拟系统回收，30 秒内应自愈
adb shell dumpsys activity services top.imsyy.splayer_next | grep -i keepalive
```

关注点：

1. 默认模式空闲无通知；播放时只有媒体通知。
2. 划掉最近任务 / `am kill` 后服务被 JobScheduler、闹钟或 `:guard` 拉回。
3. 设置页「静默前台服务」打开后出现一条静音无角标通知，被系统按前台对待。
4. 关闭开关后不再自启（重启手机也不恢复）。
5. 播放、歌词（原生 Canvas / Web 双模）、局域网同步、插件安装与音源解析的端到端行为。

## CI

推送已触发 `.github/workflows/build-android.yml`：

1. `verify`：`pnpm install --no-frozen-lockfile` → `build:web` → `typecheck:web`（`continue-on-error`）
2. `build`：装 SDK（含 NDK r27 + CMake 3.22.1）→ `pnpm build:android` → `assembleRelease` → 收集 4 ABI → 发布 `latest`

若失败，优先看：`postinstall` 的 nodejs-mobile 补丁、`build:android:node` 的 esbuild 打包、Gradle 的 NDK/CMake 版本。
