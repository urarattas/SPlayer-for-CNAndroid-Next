# 正式签名配置

CI 在未配置签名 Secrets 时会回退 debug 签名（能装、但不能长期覆盖升级）。配好下面 4 个 Secrets 后，
Release APK 会用你自己的密钥签名，之后就能持续覆盖升级。

## 1. 密钥库放哪

| 文件 | 说明 |
| --- | --- |
| `android/app/release.keystore` | 密钥库本体，Gradle 按 `android/key.properties` 读取 |
| `android/key.properties` | `storeFile` / `storePassword` / `keyAlias` / `keyPassword` |

两个文件都已在 `.gitignore` 中（`android/.gitignore`），**不要提交**。

## 2. 4 个 Secrets

| Secret | 取值来源 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | `base64 -w0 android/app/release.keystore` 的单行结果 |
| `ANDROID_KEYSTORE_PASSWORD` | `key.properties` 的 `storePassword` |
| `ANDROID_KEY_ALIAS` | `key.properties` 的 `keyAlias` |
| `ANDROID_KEY_PASSWORD` | `key.properties` 的 `keyPassword`（PKCS12 下与库口令相同） |

两种写入方式：

```bash
# A. 一键脚本（读本地文件，口令不从命令行传参）
REPO=owner/repo ./tools/upload-signing-secrets.sh

# B. 网页：Settings → Secrets and variables → Actions → New repository secret
```

## 3. 校验

1. 触发一次 `build-android`，日志出现 **「已使用仓库 Secrets 中的正式签名」**；
2. 下载 APK 核对证书指纹，应与本地密钥一致：

```bash
keytool -list -v -keystore android/app/release.keystore -alias <alias> | grep SHA256
keytool -printcert -jarfile SPlayer-CN-Android-<版本>-arm64-v8a.apk | grep SHA256
```

## 4. 注意事项

- **换签名等于换应用**：已装 debug 签名包或旧密钥包的设备必须先卸载，否则报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`。
- **密钥库丢失无法找回**：之后发布的版本无法覆盖升级，务必离线备份。
- **泄露只能重签**：一旦泄露，所有用户都要卸载重装，所以不要把它放进仓库、issue 或脚本。
- PKCS12 密钥库不允许 `storePassword` 与 `keyPassword` 不同，若自定义请保持一致。
