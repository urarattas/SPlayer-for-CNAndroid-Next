import { registerPlugin } from "@capacitor/core";

/** 挖孔（display cutout）适配模式 */
export type CutoutMode = "default" | "shortEdges" | "never" | "always";

/** AppDisplay 插件接口（与 Kotlin 端 AppDisplayPlugin 对齐） */
export interface AndroidDisplayPlugin {
  /** 设置窗口是否延伸到挖孔区域 */
  setCutoutMode(options: { mode: CutoutMode }): Promise<void>;
  /** 读取当前挖孔模式 */
  getCutoutMode(): Promise<{ mode: string; supported: boolean }>;
}

export const AndroidDisplay = registerPlugin<AndroidDisplayPlugin>("AppDisplay");
