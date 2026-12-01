/** 首屏交接的最长等待；超时也交出启动层，避免任何后端问题把用户留在启动图 */
const BOOTSTRAP_HANDOFF_TIMEOUT_MS = 8000;

/** 显示启动层并在首屏就绪后移交播放控制，避免静态导入 Vue 或业务模块 */
export const bootstrap = async (): Promise<void> => {
  const splash = document.getElementById("app-loading")!;
  const root = document.getElementById("app")!;
  const logo = splash.querySelector<HTMLImageElement>(".splash-logo")!;
  /** 跟随页面可见性暂停启动动画 */
  const syncVisibility = (): void => {
    splash.classList.toggle("paused", document.hidden);
  };
  document.addEventListener("visibilitychange", syncVisibility);
  syncVisibility();

  try {
    await Promise.allSettled([document.fonts.load('36px "logo"'), logo.decode()]);
    // Android 没有 Electron preload，window.api 由渲染层注入；必须在 ready() 之前完成，
    // 否则启动层会抛 TypeError 并永久停在启动图
    if (!window.api) {
      const { default: bridge, isAndroid } = await import("@/services/bridge");
      if (isAndroid) (window as unknown as Record<string, unknown>).api = bridge;
    }
    await window.api?.window?.ready?.();
    splash.classList.add("started");
    // 只等待有限入场动画，循环圆点不参与就绪判定。
    const entrance = Promise.allSettled(
      Array.from(splash.querySelectorAll(".entrance")).flatMap((element) =>
        element.getAnimations().map((animation) => animation.finished),
      ),
    );
    // 先提交动画首帧，再解析业务模块，避免热缓存下模块求值抢占入场。
    await new Promise<void>((resolve) =>
      requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
    );
    const application = await import("./main");
    // 超时护栏：首屏挂载或播放后端初始化挂起时也要交出启动层，避免永久停在启动图
    await Promise.all([
      Promise.race([
        application.mountApplication(),
        new Promise<void>((resolve) => setTimeout(resolve, BOOTSTRAP_HANDOFF_TIMEOUT_MS)),
      ]),
      entrance,
    ]);
    // Vue 更新完成不代表浏览器已布局，保留一帧让底层界面完成绘制。
    await new Promise<void>((resolve) =>
      requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
    );
    const fade = splash.animate([{ opacity: 1 }, { opacity: 0 }], {
      duration: matchMedia("(prefers-reduced-motion: reduce)").matches ? 0 : 200,
      easing: "ease-out",
      fill: "forwards",
    });
    await fade.finished;
    splash.remove();
    fade.cancel();
    root.inert = false;
    root.removeAttribute("aria-hidden");
    await window.api.window.startupComplete();
    application.startApplication();
  } finally {
    document.removeEventListener("visibilitychange", syncVisibility);
  }
};

void bootstrap().catch((error) => {
  console.error("[app] 初始化失败", error);
  const detail = error instanceof Error ? error.stack || String(error) : String(error);
  // window.api 可能尚未注入（Android 端由渲染层提供），失败路径不能再依赖它
  window.api?.window?.startupFailed?.(detail);

  // 兜底：启动层未能移交时把错误直接显示出来，避免停在启动图无法判断原因
  const splash = document.getElementById("app-loading");
  if (!splash || splash.classList.contains("started")) return;
  const box = document.createElement("div");
  box.className = "splash";
  const title = document.createElement("div");
  title.className = "splash-name";
  title.textContent = "启动失败";
  const pre = document.createElement("pre");
  pre.style.maxWidth = "82vw";
  pre.style.whiteSpace = "pre-wrap";
  pre.style.fontSize = "12px";
  pre.style.opacity = "0.7";
  pre.textContent = detail;
  box.append(title, pre);
  splash.replaceChildren(box);
});
