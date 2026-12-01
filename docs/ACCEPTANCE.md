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
