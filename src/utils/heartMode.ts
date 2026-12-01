import type { Track } from "@shared/types/player";

/**
 * 计算队列签名（长度 + 首尾曲目 id）
 *
 * 心动模式的标记与播放队列分开持久化，二者可能漂移；用签名比对即可判断
 * 「当前队列是否仍是心动模式生成的那一份」。
 * @param tracks - 当前播放队列
 * @returns 队列签名
 */
export const heartModeQueueSignature = (tracks: readonly Track[]): string =>
  `${tracks.length}:${tracks[0]?.id ?? ""}:${tracks[tracks.length - 1]?.id ?? ""}`;
