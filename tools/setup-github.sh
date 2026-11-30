#!/usr/bin/env bash
# 一键把当前目录初始化为 GitHub 仓库并触发首次 APK 构建
# 需要：git、gh（已 gh auth login）、rsync 可不用
set -euo pipefail

REPO_NAME="${REPO_NAME:-splayer-cn-android-next}"
MODE="${MODE:-standalone}"   # standalone | fork
BRANCH="${BRANCH:-main}"

if ! command -v git >/dev/null; then echo "需要 git"; exit 1; fi
if ! command -v gh >/dev/null; then echo "需要 GitHub CLI: https://cli.github.com/"; exit 1; fi

if [ "$MODE" = "fork" ]; then
  # 方式 B：先建立 fork 关系，再把当前目录的内容推到新分支
  gh repo fork SPlayer-Dev/SPlayer-Next --clone=false
  OWNER="$(gh api user --jq .login)"
  REMOTE="https://github.com/${OWNER}/SPlayer-Next.git"
else
  # 方式 C：独立仓库
  gh repo create "$REPO_NAME" --public --source=. --remote=origin --push
  REMOTE="$(git remote get-url origin)"
fi

if [ ! -d .git ]; then
  git init -b "$BRANCH" >/dev/null
  echo "已初始化 git（分支 $BRANCH）"
fi

git add -A
git -c user.name="${GIT_AUTHOR_NAME:-$(git config user.name || echo splayer)}" \
    -c user.email="${GIT_AUTHOR_EMAIL:-$(git config user.email || echo splayer@example.com)}" \
    commit -m "feat: 中国安卓魔改系统特化（后台保活 / 插件系统 / APK 流水线）" || true

if [ "$MODE" = "fork" ]; then
  git remote remove origin 2>/dev/null || true
  git remote add origin "$REMOTE"
  git push -u origin "$BRANCH"
fi

echo
echo "下一步："
echo "  1) 打开仓库 Actions 页面允许 workflow 运行"
echo "  2) （可选）配置 ANDROID_KEYSTORE_BASE64 等签名 Secrets"
echo "  3) 等 build-android 完成，APK 会发布在 releases/tag/latest"