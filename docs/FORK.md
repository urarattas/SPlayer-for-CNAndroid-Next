# 创建 / Fork 仓库并发布 APK

本仓库是 [SPlayer-Next](https://github.com/SPlayer-Dev/SPlayer-Next) 的衍生分支（AGPL-3.0），同时参考了
[SPlayer-for-Android-Next](https://github.com/SPlayer-CE/SPlayer-for-Android-Next) 的 Android 适配层。
由于 GitHub 的 fork 关系只能在服务端建立，下面三种方式任选其一。

## 方式 A：网页端 fork（最贴近「fork SPlayer-Next」）

1. 打开 <https://github.com/SPlayer-Dev/SPlayer-Next>，右上角 **Fork** → 选择你的账号，取消勾选「Copy the `dev` branch only」。
2. 在你的 fork 里新建分支：`git clone https://github.com/<你>/SPlayer-Next.git && cd SPlayer-Next`
3. 把本目录的内容覆盖进去（保留 fork 的 `.git`），然后提交推送：

   ```bash
   git checkout -b Android-CN
   rsync -a --exclude .git /path/to/SPlayer-for-CNAndroid-Next/ ./
   git add -A
   git commit -m "feat: 中国安卓魔改系统特化（保活 / 插件 / APK 流水线）"
   git push -u origin Android-CN
   ```

4. 仓库 **Settings → Branches** 把 `Android-CN` 设为默认分支（workflow 已适配 `main / master / Android / dev` 之外的任意分支，只需改 `build-android.yml` 的 `on.push.branches`）。
5. **Actions** 标签页允许 workflow 运行。

## 方式 B：`gh` 命令行 fork

```bash
gh auth login
gh repo fork SPlayer-Dev/SPlayer-Next --clone=false      # 建立 fork 关系
git clone https://github.com/<你>/SPlayer-Next.git
cd SPlayer-Next
git checkout -b Android-CN
rsync -a --exclude .git /path/to/SPlayer-for-CNAndroid-Next/ ./
git add -A && git commit -m "feat: 中国安卓魔改系统特化" && git push -u origin Android-CN
```

## 方式 C：独立仓库（不愿意动上游 fork 时）

```bash
git init -b main && git add -A
git commit -m "feat: SPlayer CN Android Next 初始版本"
gh repo create splayer-cn-android-next --public --source=. --push
```

## 发布 APK（自动）

workflow [.github/workflows/build-android.yml](../.github/workflows/build-android.yml) 会在 push / PR / 手动触发时：

1. `pnpm install --no-frozen-lockfile` → `pnpm build:android`（Web 资源 + Capacitor 同步 + 内嵌 Node 服务）
2. `./gradlew assembleRelease` 产出四个 ABI 的 APK
3. 收集为 `SPlayer-CN-Android-<version>-<abi>.apk` 并上传 artifact
4. 非 PR 事件会把产物发布到固定标签 **`latest`** 的 Release（滚动覆盖）

### 配置正式签名（可选）

在仓库 **Settings → Secrets and variables → Actions** 添加：

| Secret | 说明 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | `base64 -w0 release.keystore` 的结果 |
| `ANDROID_KEYSTORE_PASSWORD` | keystore 口令 |
| `ANDROID_KEY_ALIAS` | 密钥别名 |
| `ANDROID_KEY_PASSWORD` | 密钥口令 |

不配置也能出包：`android/app/build.gradle` 在 `key.properties` 缺失时回退 debug 签名。

### 手动发一个版本 tag

```bash
git tag v1.2.1-cn.1 && git push origin v1.2.1-cn.1
```

`v*` tag 会触发一次构建；`latest` 标签始终指向最近一次非 PR 构建的产物，因此下载链接可以固定为：

```
https://github.com/<你>/<仓库>/releases/latest
```
