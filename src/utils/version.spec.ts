import { describe, expect, it } from "vitest";
import { compareAppVersion, parseAppVersion } from "./version";

describe("parseAppVersion", () => {
  it("解析上游基准版本且构建序号缺省为 0", () => {
    expect(parseAppVersion("1.2.1")).toEqual({ base: [1, 2, 1], build: 0 });
  });

  it("把夜晚构建时间戳整段作为构建序号", () => {
    expect(parseAppVersion("1.2.1.26120203")).toEqual({ base: [1, 2, 1], build: 26120203 });
  });

  it("支持带渠道前缀与 +build 元数据写法", () => {
    expect(parseAppVersion("1.2.1-nightly.26120103")?.build).toBe(26120103);
    expect(parseAppVersion("1.2.1+build.5")?.build).toBe(5);
  });

  it("忽略构建类型后缀", () => {
    expect(parseAppVersion("1.2.1.26120203-debug")?.build).toBe(26120203);
  });

  it("无法解析时返回 null", () => {
    expect(parseAppVersion("nightly")).toBeNull();
  });
});

describe("compareAppVersion", () => {
  it("先比基准版本再比构建序号", () => {
    expect(compareAppVersion("1.3.0", "1.2.9.26120203")).toBeGreaterThan(0);
    expect(compareAppVersion("1.2.1.26120203", "1.2.1.26120107")).toBeGreaterThan(0);
    expect(compareAppVersion("1.2.1.26120107", "1.2.1.26120203")).toBeLessThan(0);
  });

  it("构建序号末位更小的新构建仍判定为更新", () => {
    // 回归：旧实现只取构建序号最后一位，26120210 会被判成 build=0 从而误报「已是最新」
    expect(compareAppVersion("1.2.1.26120210", "1.2.1.26120208")).toBeGreaterThan(0);
    expect(compareAppVersion("1.2.1.26120110", "1.2.1.26120203")).toBeLessThan(0);
  });

  it("相同版本返回 0，解析失败的一侧视为更旧", () => {
    expect(compareAppVersion("1.2.1.26120203", "1.2.1.26120203-debug")).toBe(0);
    expect(compareAppVersion("nightly", "1.2.1.26120203")).toBeLessThan(0);
    expect(compareAppVersion("1.2.1.26120203", "nightly")).toBeGreaterThan(0);
  });
});
