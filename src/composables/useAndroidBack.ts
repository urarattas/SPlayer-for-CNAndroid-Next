import type { Ref } from "vue";
import { App as CapacitorApp } from "@capacitor/app";
import bridge, { isAndroid, isAndroidNative } from "@/services/bridge";
import { useStatusStore } from "@/stores/status";
import { useSettingsDialog } from "@/settings/useSettingsDialog";
import { toast } from "@/composables/useToast";

// ─── 返回处理栈 ────────────────────────────────────────────────────────────

type BackHandler = () => boolean | void;

/** 模块级返回处理栈，栈顶优先消费 */
const backHandlerStack: BackHandler[] = [];

/** 注册 back 处理器，返回反注册函数 */
export const pushBackHandler = (handler: BackHandler): (() => void) => {
  backHandlerStack.push(handler);
  return () => {
    const idx = backHandlerStack.lastIndexOf(handler);
    if (idx !== -1) backHandlerStack.splice(idx, 1);
  };
};

/** setup 自动绑定：onMounted 推栈，onBeforeUnmount 出栈 */
export const useBackHandler = (handler: BackHandler): void => {
  if (!isAndroid) return;
  let off: (() => void) | null = null;
  onMounted(() => {
    off = pushBackHandler(handler);
  });
  onBeforeUnmount(() => {
    off?.();
    off = null;
  });
};

/**
 * v-model:show 接入返回键
 * - showRef 为 true 时自动注册 handler
 * - 返回键按下时调 onBack，若 onBack 返回 true 则消费不关
 * - 否则直接设 showRef.value = false
 */
export const useBackClosable = (
  showRef: Ref<boolean>,
  options?: { onBack?: () => boolean | void },
): void => {
  if (!isAndroid) return;
  let off: (() => void) | null = null;
  const detach = () => {
    off?.();
    off = null;
  };
  const stop = watch(
    showRef,
    (visible) => {
      if (visible) {
        if (off) return;
        off = pushBackHandler(() => {
          if (options?.onBack?.() === true) return true;
          detach();
          showRef.value = false;
          return true;
        });
      } else {
        detach();
      }
    },
    { immediate: true },
  );
  onBeforeUnmount(() => {
    stop();
    detach();
  });
};

// ─── 路由可回退判定 ────────────────────────────────────────────────────────

const ROOT_PATHS = new Set(["/", "/home"]);

const canRouterBack = (currentPath: string): boolean => {
  if (ROOT_PATHS.has(currentPath)) return false;
  const state = window.history.state as { back?: string | null } | null;
  return !!state && typeof state.back === "string" && state.back.length > 0;
};

// ─── 顶层入口 ──────────────────────────────────────────────────────────────

/**
 * Android 返回键处理
 *
 * 在 App.vue 顶层调用一次，注册 Capacitor backButton 监听。
 * 分发优先级：栈分发 → 设置弹窗 → 全屏播放器 → 外层队列 → 搜索 → 路由回退 → 连续两次返回退出
 */
export const useAndroidBack = () => {
  if (!isAndroidNative) return;

  const router = useRouter();
  const status = useStatusStore();
  const settingsDialog = useSettingsDialog();
  const { t } = useI18n();

  /** 连续返回退出的时间窗（毫秒），与主流安卓应用一致 */
  const EXIT_BACK_WINDOW_MS = 2000;

  /** 上一次按下返回键的时间戳；0 表示退出窗口未开启 */
  let exitArmedAt = 0;

  const closeWindowOrExit = async (): Promise<void> => {
    const status = await bridge.lanShare
      .getStatus()
      .catch(() => ({ enabled: false, collabEnabled: false, shareUserInfo: false }));
    if (status.enabled) {
      bridge.window.minimize();
      toast.success("局域网分享仍在后台运行");
      return;
    }
    // 调用原生 shutdownApp：停 PlaybackService + DynamicIslandService 前台服务，
    // 再 finishAndRemoveTask + System.exit，避免 Activity 关闭后音乐仍在后台播放
    bridge.window.quit();
  };

  /**
   * 根页面连续两次返回退出
   *
   * 首次返回只提示并在时间窗内待命，窗口内再按一次直接退出，不再弹确认框；
   * 局域网分享开启时，退出退化为最小化窗口（分享继续在后台运行）。
   */
  const handleExitBack = async (): Promise<void> => {
    if (exitArmedAt !== 0 && Date.now() - exitArmedAt <= EXIT_BACK_WINDOW_MS) {
      exitArmedAt = 0;
      await closeWindowOrExit();
      return;
    }
    exitArmedAt = Date.now();
    const lanStatus = await bridge.lanShare
      .getStatus()
      .catch(() => ({ enabled: false, collabEnabled: false, shareUserInfo: false }));
    toast.show(t(lanStatus.enabled ? "common.pressAgainToExitLan" : "common.pressAgainToExit"), {
      duration: EXIT_BACK_WINDOW_MS,
    });
  };

  /** 从栈顶向下分发，返回 true 表示已消费 */
  const dispatchBackStack = (): boolean => {
    for (let i = backHandlerStack.length - 1; i >= 0; i--) {
      try {
        if (backHandlerStack[i]?.()) return true;
      } catch {
        return true; // 抛错视为已处理，防卡死
      }
    }
    return false;
  };

  const handleBack = async (): Promise<void> => {
    // 0) 栈分发（所有 useBackClosable / pushBackHandler 注册的浮层）
    if (dispatchBackStack()) return;

    // 1) 关闭设置弹窗
    if (settingsDialog.open.value) {
      settingsDialog.hide();
      return;
    }

    // 2) 关闭全屏播放器（先关播放队列）
    if (status.isPlayerExpanded) {
      if (status.fullQueueOpen) {
        status.fullQueueOpen = false;
        return;
      }
      status.isPlayerExpanded = false;
      return;
    }

    // 3) 关闭外层播放队列
    if (status.outerQueueOpen) {
      status.outerQueueOpen = false;
      return;
    }

    // 4) 关闭搜索
    if (status.searchOpen) {
      status.searchOpen = false;
      return;
    }

    // 5) 路由回退
    if (canRouterBack(router.currentRoute.value.path)) {
      await router.back();
      return;
    }

    // 6) 已到根：连续两次返回退出
    await handleExitBack();
  };

  let listener: { remove: () => Promise<void> } | null = null;
  let cancelled = false;

  onMounted(async () => {
    listener = await CapacitorApp.addListener("backButton", () => {
      if (cancelled) return;
      void handleBack();
    });
  });

  onBeforeUnmount(() => {
    cancelled = true;
    listener?.remove();
    listener = null;
  });
};
