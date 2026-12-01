#!/usr/bin/env bash
# 把本地签名材料写入 GitHub Actions Secrets（不产生任何临时明文文件）
#
# 依赖：gh（已 gh auth login）、android/app/release.keystore、android/key.properties
# 用法：REPO=owner/repo ./tools/upload-signing-secrets.sh
set -euo pipefail

REPO="${REPO:-urarattas/SPlayer-for-CNAndroid-Next}"
KEYSTORE="${KEYSTORE:-android/app/release.keystore}"
PROPS="${PROPS:-android/key.properties}"

command -v gh >/dev/null 2>&1 || { echo "缺少 GitHub CLI：https://cli.github.com/"; exit 1; }
[ -f "$KEYSTORE" ] || { echo "缺少密钥库：$KEYSTORE"; exit 1; }
[ -f "$PROPS" ] || { echo "缺少 $PROPS（含 storePassword/keyAlias/keyPassword）"; exit 1; }

read_prop() { sed -n "s/^$1=//p" "$PROPS" | head -n1; }
STORE_PASSWORD="$(read_prop storePassword)"
KEY_ALIAS="$(read_prop keyAlias)"
KEY_PASSWORD="$(read_prop keyPassword)"

for name in STORE_PASSWORD KEY_ALIAS KEY_PASSWORD; do
  [ -n "${!name}" ] || { echo "$PROPS 缺少对应字段（$name）"; exit 1; }
done

# 单行 base64：CI 侧用 base64 -d 解码，带换行会解出损坏文件
printf '%s' "$(base64 < "$KEYSTORE" | tr -d '\n')" | gh secret set ANDROID_KEYSTORE_BASE64 --repo "$REPO"
printf '%s' "$STORE_PASSWORD" | gh secret set ANDROID_KEYSTORE_PASSWORD --repo "$REPO"
printf '%s' "$KEY_ALIAS" | gh secret set ANDROID_KEY_ALIAS --repo "$REPO"
printf '%s' "$KEY_PASSWORD" | gh secret set ANDROID_KEY_PASSWORD --repo "$REPO"

echo "已写入 4 个 Secrets："
gh secret list --repo "$REPO" | grep -E 'ANDROID_(KEYSTORE|KEY)' || true
echo
echo "下一步：推一次提交或手动运行 build-android workflow，日志里应出现「已使用仓库 Secrets 中的正式签名」"
