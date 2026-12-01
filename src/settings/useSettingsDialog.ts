import router from "@/router";
import { useStatusStore } from "@/stores/status";

const initialCategory = ref("general");
const initialHighlight = ref<string>();
const initialParentKeys = ref<string[]>([]);

/** 设置是否处于打开状态；由路由驱动，保证返回键/深链行为一致 */
const open = computed(() => router.currentRoute.value.name === "settings");

/**
 * 设置页控制
 *
 * 全局单例：任何组件都可以调用 show() 打开设置页。Android 上设置是独立路由页，
 * 因此 open 是路由的派生状态，hide() 走浏览器/Android 返回。
 */
export const useSettingsDialog = () => ({
  open,
  initialCategory,
  initialHighlight,
  initialParentKeys,

  /**
   * 打开设置页
   * @param category - 本次定向到的分类
   * @param highlight - 需高亮定位的设置项 key
   * @param parentKeys - 高亮项从外到内的父项键名，子项收起时回退定位父项
   */
  show: (category?: string, highlight?: string, parentKeys: string[] = []) => {
    initialCategory.value = category ?? (useStatusStore().settingsCategory || "general");
    initialHighlight.value = highlight;
    initialParentKeys.value = parentKeys;
    // 已在设置页时只更新定位目标，由 SettingsContent 的 watch 响应，不再压栈
    if (open.value) return;
    void router.push({ name: "settings" });
  },

  /** 关闭设置页 */
  hide: () => {
    if (!open.value) return;
    const back = (window.history.state as { back?: string } | null)?.back;
    if (back) router.back();
    else void router.replace({ name: "home" });
  },

  /** 记忆用户手动选择的大分类 */
  rememberCategory: (category: string) => {
    useStatusStore().settingsCategory = category;
  },
});
