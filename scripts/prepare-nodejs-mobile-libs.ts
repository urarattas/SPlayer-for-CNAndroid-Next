import { cp, mkdir, readFile, realpath, rm, stat, writeFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { gunzipSync } from "node:zlib";

const currentFile = fileURLToPath(import.meta.url);
const rootDir = path.resolve(path.dirname(currentFile), "..");

const ABIS = ["arm64-v8a", "armeabi-v7a", "x86", "x86_64"];

/**
 * 重铺 cordova 生成工程里的 nodejs-mobile 原生库
 *
 * `cap sync android` 会整目录重建 android/capacitor-cordova-android-plugins，而 Gradle 的
 * CMake 路径指向其中的 libs/cdvnodejsmobile（CMakeLists / native-lib.cpp / cordova-bridge.cpp /
 * libnode），重建后这些文件一并消失，configureCMakeDebug 直接报 CXX1400。
 * 这里按插件 install 钩子的布局，从生成工程的 src/main/libs 与插件自带 libnode 复原。
 *
 * @param pluginRoot nodejs-mobile-cordova 的实际包目录（pnpm 下为符号链接目标）
 * @returns 复原后的目标目录
 */
export const prepareNodejsMobileLibs = async (pluginRoot: string): Promise<string[]> => {
  const androidRoot = path.join(rootDir, "android");
  const generatedPluginRoot = path.join(androidRoot, "capacitor-cordova-android-plugins");
  const generatedBridgeRoot = path.join(
    generatedPluginRoot,
    "src",
    "main",
    "libs",
    "cdvnodejsmobile",
  );
  const pluginLibnodeRoot = path.join(pluginRoot, "libs", "android", "libnode");
  const targetRoots = [
    path.join(androidRoot, "app", "libs", "cdvnodejsmobile"),
    path.join(generatedPluginRoot, "libs", "cdvnodejsmobile"),
  ];

  for (const targetRoot of targetRoots) {
    await mkdir(path.dirname(targetRoot), { recursive: true });
    await rm(targetRoot, { recursive: true, force: true });
    await cp(generatedBridgeRoot, targetRoot, {
      recursive: true,
      dereference: false,
      verbatimSymlinks: true,
    });
    // 生成工程里的 libnode 是 cap sync 摊平过的，统一换成插件原始结构再解压 .so
    await rm(path.join(targetRoot, "libnode"), { recursive: true, force: true });
    await cp(pluginLibnodeRoot, path.join(targetRoot, "libnode"), {
      recursive: true,
      dereference: false,
      verbatimSymlinks: true,
    });
    for (const abi of ABIS) {
      const gzPath = path.join(targetRoot, "libnode", "bin", abi, "libnode.so.gz");
      const soPath = path.join(targetRoot, "libnode", "bin", abi, "libnode.so");
      await writeFile(soPath, gunzipSync(await readFile(gzPath)));
    }
  }

  return targetRoots;
};

// 作为独立命令运行时（pnpm prepare:nodejs-libs）校验前置产物，避免静默铺出半套文件
if (process.argv[1] && path.resolve(process.argv[1]) === currentFile) {
  const androidRoot = path.join(rootDir, "android");
  const generatedBridgeRoot = path.join(
    androidRoot,
    "capacitor-cordova-android-plugins",
    "src",
    "main",
    "libs",
    "cdvnodejsmobile",
  );
  const bridgeReady = await stat(generatedBridgeRoot)
    .then(() => true)
    .catch(() => false);
  const pluginRoot = await realpath(
    path.join(rootDir, "node_modules", "nodejs-mobile-cordova"),
  ).catch(() => "");

  if (!pluginRoot) {
    console.log("nodejs-mobile-cordova is not installed. Skipping native libs preparation.");
  } else if (!bridgeReady) {
    console.log(
      "android/capacitor-cordova-android-plugins is not generated yet. Run `pnpm cap:sync` first.",
    );
  } else {
    const targets = await prepareNodejsMobileLibs(pluginRoot);
    console.log(
      `Prepared nodejs-mobile native libs: ${targets.map((target) => path.relative(rootDir, target)).join(", ")}`,
    );
  }
}
