/** 解析后的应用版本：基准 x.y.z + 构建序号（YYMMDDHH） */
export interface ParsedAppVersion {
  /** 上游基准版本 */
  base: [number, number, number];
  /** 构建序号，缺省为 0 */
  build: number;
}

/**
 * 解析应用版本号
 *
 * 支持 `1.2.1`、`1.2.1.26120103`、`1.2.1-nightly.26120103`、`1.2.1+build` 等写法：
 * 前三位是跟随上游的基准版本，之后任意数字段视为构建序号。
 * @param raw - 原始版本号
 * @returns 解析结果，无法识别时返回 null
 */
export const parseAppVersion = (raw: string): ParsedAppVersion | null => {
  // 构建序号必须整段捕获：早期写法用 \w*\.?(\d+)，贪婪的 \w* 会把数字段吃掉只剩最后一位
  // （1.2.1.26120203 被解析成 build=3），导致 nightly 的版本比较只比最后一位，误报「已是最新」
  const match = /^(\d+)\.(\d+)\.(\d+)(?:[.\-+](?:[A-Za-z][\w-]*\.)?(\d+))?/.exec(raw.trim());
  if (!match) return null;
  return {
    base: [Number(match[1]), Number(match[2]), Number(match[3])],
    build: Number(match[4] ?? 0),
  };
};

/**
 * 比较两个应用版本
 * @param left - 左侧版本
 * @param right - 右侧版本
 * @returns 大于 0 表示 left 更新
 */
export const compareAppVersion = (left: string, right: string): number => {
  const a = parseAppVersion(left);
  const b = parseAppVersion(right);
  if (!a && !b) return 0;
  if (!a) return -1;
  if (!b) return 1;
  for (let index = 0; index < 3; index++) {
    if (a.base[index] !== b.base[index]) return a.base[index] - b.base[index];
  }
  return a.build - b.build;
};
