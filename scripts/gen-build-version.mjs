#!/usr/bin/env node
/**
 * 生成构建版本号
 *
 * 版本格式：<上游基准版本>.<UTC 构建时间 YYMMDDHH>，例如 1.2.1.26120110。
 * - 基准版本始终跟随 package.json（由 SPlayer-Next 上游决定）
 * - 后缀精确到小时，保证 Nightly 每次构建都单调递增
 * - Android versionCode 直接取后缀（8 位、单调、远低于 2.1e9 上限）
 *
 * 产物：
 * - version.generated.json（前端构建读取，gitignore）
 * - android/version.properties（Gradle 读取，gitignore）
 */
import { readFileSync, writeFileSync } from "node:fs";

const pkg = JSON.parse(readFileSync(new URL("../package.json", import.meta.url), "utf8"));
const baseVersion = String(pkg.version || "0.0.0").split("-")[0];

/** 允许 CI 注入固定构建号，缺省取当前 UTC 时间 */
const now = new Date();
const pad = (value, length = 2) => String(value).padStart(length, "0");
const buildId =
  process.env.SPLAYER_BUILD_ID && /^\d{8}$/.test(process.env.SPLAYER_BUILD_ID)
    ? process.env.SPLAYER_BUILD_ID
    : pad(now.getUTCFullYear() % 100) +
      pad(now.getUTCMonth() + 1) +
      pad(now.getUTCDate()) +
      pad(now.getUTCHours());

const versionName = `${baseVersion}.${buildId}`;
const versionCode = Number(buildId);
const payload = { baseVersion, buildId, versionName, versionCode };

writeFileSync(new URL("../version.generated.json", import.meta.url), JSON.stringify(payload, null, 2) + "\n");
writeFileSync(
  new URL("../android/version.properties", import.meta.url),
  `versionName=${versionName}\nversionCode=${versionCode}\n`,
);

console.log(`[version] ${versionName} (versionCode ${versionCode})`);
