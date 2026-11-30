import { registerPlugin } from "@capacitor/core";

/** 保活运行状态（与 Kotlin 端 KeepAlivePlugin.getStatus 字段一一对应） */
export interface KeepAliveStatus {
  /** 用户是否开启保活 */
  enabled: boolean;
  /** 用户是否显式关闭过 */
  userStopped: boolean;
  /** 保活服务当前是否存活 */
  running: boolean;
  /** 是否启用静默前台服务（会多一条可静音的极简通知） */
  silentForegroundEnabled: boolean;
  /** 是否已在电池优化白名单 */
  ignoringBatteryOptimizations: boolean;
  /** 系统通知权限是否开启 */
  notificationsEnabled: boolean;
  /** 厂商名称（用于展示对应 ROM 的自启动引导） */
  oemName: string;
  /** 该 ROM 是否需要手动开启自启动 */
  requiresManualAutoStart: boolean;
  /** 最近一次服务拉起时间戳（毫秒） */
  lastStartAt: number;
  /** 服务累计拉起次数 */
  restartCount: number;
}

/** SPlayerKeepAlive 插件接口（与 Kotlin 端 KeepAlivePlugin 方法对齐） */
export interface AndroidKeepAlivePlugin {
  /** 读取保活状态与系统权限现状 */
  getStatus(): Promise<KeepAliveStatus>;
  /** 开启保活（用户操作） */
  enable(): Promise<void>;
  /** 关闭保活（仅用户操作可调用） */
  disable(): Promise<void>;
  /** 切换静默前台服务模式 */
  setSilentForeground(options: { enabled: boolean }): Promise<void>;
  /** 跳转厂商自启动管理页 */
  openAutoStartSettings(): Promise<{ opened: boolean }>;
  /** 跳转电池优化设置页 */
  openBatterySettings(): Promise<{ opened: boolean }>;
  /** 申请忽略电池优化 */
  requestIgnoreBatteryOptimizations(): Promise<{ requested: boolean }>;
}

export const AndroidKeepAlive = registerPlugin<AndroidKeepAlivePlugin>("SPlayerKeepAlive");