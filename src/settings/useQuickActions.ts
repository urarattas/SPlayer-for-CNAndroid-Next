/** 设置页里的快捷操作状态（界面缩放弹窗等） */
const uiZoomOpen = ref(false);

/**
 * 设置页快捷操作
 *
 * 原先挂在顶部齿轮下拉菜单里的「界面缩放 / 重新加载 / 开发者工具」统一收进设置页，
 * 避免同一个入口出现两套菜单。
 */
export const useQuickActions = () => ({
  uiZoomOpen,
  openUiZoom: () => {
    uiZoomOpen.value = true;
  },
  reloadApp: () => {
    location.reload();
  },
  openDevTools: () => {
    void window.api.system.toggleDevTools();
  },
});
