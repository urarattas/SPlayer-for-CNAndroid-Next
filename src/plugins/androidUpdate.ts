import { registerPlugin, type PluginListenerHandle } from "@capacitor/core";

/** 安装包自身的版本与 ABI 信息 */
export interface AppUpdateBuildInfo {
  /** versionName，形如 1.2.1.26120103 */
  versionName: string;
  /** Android versionCode */
  versionCode: number;
  /** 应用包名 */
  packageName: string;
  /** 当前设备首选 ABI */
  abi: string;
}

/** 下载进度事件负载 */
export interface AppUpdateProgress {
  percent: number;
  received: number;
  total: number;
}

/** SPlayerUpdate 插件接口（与 Kotlin 端 AppUpdatePlugin 方法对齐） */
export interface SPlayerUpdatePlugin {
  /** 读取安装包版本与 ABI */
  getBuildInfo(): Promise<AppUpdateBuildInfo>;
  /** 是否已允许安装未知来源应用 */
  canInstallPackages(): Promise<{ allowed: boolean }>;
  /** 跳转「安装未知应用」授权页 */
  openInstallPermissionSettings(): Promise<void>;
  /** 下载安装包到应用私有目录 */
  downloadApk(options: { url: string; fileName: string }): Promise<{ fileName: string; bytes: number }>;
  /** 取消进行中的下载 */
  cancelDownload(): Promise<void>;
  /** 拉起系统安装器 */
  installApk(options: { fileName: string }): Promise<{ started: boolean }>;
  /** 下载进度监听 */
  addListener(
    eventName: "downloadProgress",
    listener: (payload: AppUpdateProgress) => void,
  ): Promise<PluginListenerHandle>;
}

export const SPlayerUpdate = registerPlugin<SPlayerUpdatePlugin>("SPlayerUpdate");
