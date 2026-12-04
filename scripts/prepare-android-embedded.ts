import { cp, mkdir, readFile, readdir, realpath, rm, writeFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { prepareNodejsMobileLibs } from "./prepare-nodejs-mobile-libs";

const currentFile = fileURLToPath(import.meta.url);
const rootDir = path.resolve(path.dirname(currentFile), "..");

const pluginRoot = await realpath(path.join(rootDir, "node_modules", "nodejs-mobile-cordova"));
const androidRoot = path.join(rootDir, "android");
const generatedPluginRoot = path.join(androidRoot, "capacitor-cordova-android-plugins");
const pluginAssetsRoot = path.join(pluginRoot, "install", "nodejs-mobile-cordova-assets");
const embeddedNodeProjectRoot = path.join(rootDir, "dist", "capacitor", "nodejs-project");
const appAssetsRoot = path.join(androidRoot, "app", "src", "main", "assets");
const appAssetProjectRoot = path.join(appAssetsRoot, "www", "nodejs-project");
const embeddedVendorRoot = path.join(embeddedNodeProjectRoot, "vendor");
const appAssetVendorRoot = path.join(appAssetProjectRoot, "vendor");
const embeddedVendorNodeModulesRoot = path.join(embeddedVendorRoot, "node_modules");
const appAssetVendorNodeModulesRoot = path.join(appAssetVendorRoot, "node_modules");
const appPluginAssetsRoot = path.join(appAssetsRoot, "nodejs-mobile-cordova-assets");
const generatedNodeJsFile = path.join(
  generatedPluginRoot,
  "src",
  "main",
  "java",
  "com",
  "janeasystems",
  "cdvnodejsmobile",
  "NodeJS.java",
);

const ensureNodeJsPatched = async () => {
  const original = await readFile(generatedNodeJsFile, "utf8");
  const patched = original.replace(
    "if (BuildConfig.DEBUG) {",
    "if (Log.isLoggable(LOGTAG, Log.DEBUG)) {",
  );
  if (patched !== original) {
    await writeFile(generatedNodeJsFile, patched, "utf8");
  }
};

const syncDirectoryContents = async (sourceRoot: string, targetRoot: string) => {
  await mkdir(targetRoot, { recursive: true });
  const entries = await readdir(sourceRoot, { withFileTypes: true });

  for (const entry of entries) {
    const sourcePath = path.join(sourceRoot, entry.name);
    const targetPath = path.join(targetRoot, entry.name);
    await rm(targetPath, { recursive: true, force: true });
    await cp(sourcePath, targetPath, {
      recursive: true,
      dereference: false,
      verbatimSymlinks: true,
    });
  }
};

const syncEmbeddedNodeAssets = async () => {
  await mkdir(path.join(appAssetsRoot, "www"), { recursive: true });
  await rm(appAssetProjectRoot, { recursive: true, force: true });
  await mkdir(appAssetProjectRoot, { recursive: true });
  await cp(
    path.join(embeddedNodeProjectRoot, "main.js"),
    path.join(appAssetProjectRoot, "main.js"),
  );
  await cp(
    path.join(embeddedNodeProjectRoot, "package.json"),
    path.join(appAssetProjectRoot, "package.json"),
  );
  await rm(appAssetVendorRoot, { recursive: true, force: true });
  await syncDirectoryContents(embeddedVendorRoot, appAssetVendorRoot);
  await syncDirectoryContents(embeddedVendorNodeModulesRoot, appAssetVendorNodeModulesRoot);

  // SPA 静态资源：将 cap sync 落到 assets/public 的网页拷入 node 项目 web/，
  // 供嵌入式 server 在局域网内提供同步页面（浏览器接入即成为从设备）
  const spaSourceRoot = path.join(appAssetsRoot, "public");
  const spaTargetRoot = path.join(appAssetProjectRoot, "web");
  await rm(spaTargetRoot, { recursive: true, force: true });
  try {
    await cp(spaSourceRoot, spaTargetRoot, {
      recursive: true,
      dereference: false,
      verbatimSymlinks: true,
    });
  } catch (error) {
    console.warn(
      `[prepare-android-embedded] 未找到 SPA 资源，跳过 web/ 拷贝: ${spaSourceRoot}`,
      error,
    );
  }

  await rm(appPluginAssetsRoot, { recursive: true, force: true });
  await cp(pluginAssetsRoot, appPluginAssetsRoot, {
    recursive: true,
    dereference: false,
    verbatimSymlinks: true,
  });
};

await prepareNodejsMobileLibs(pluginRoot);
await ensureNodeJsPatched();
await syncEmbeddedNodeAssets();

// 清除 Gradle 的 merged assets 缓存，强制下次 assembleDebug 重新打包 assets 目录
const gradleMergedAssets = path.join(androidRoot, "app", "build", "intermediates", "merged_assets");
await rm(gradleMergedAssets, { recursive: true, force: true });

console.log("Prepared Android embedded nodejs-mobile assets.");
