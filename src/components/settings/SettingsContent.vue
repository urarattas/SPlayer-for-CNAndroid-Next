<script setup lang="ts">
import { settingsSchema } from "@/settings/schema";
import { useSettingsDialog } from "@/settings/useSettingsDialog";
import { useSettingsStore } from "@/stores/settings";
import { openExternal } from "@/utils/url";
import { REPO_URL, REPO_NAME, APP_VERSION, IS_APPX } from "@/utils/config";
import { useResponsiveLayout } from "@/composables/useResponsiveLayout";
import { filterSectionsByPlatform } from "@/settings/platformFilter";
import { useQuickActions } from "@/settings/useQuickActions";
import UiZoomDialog from "@/components/modals/UiZoomDialog.vue";

const { initialCategory, initialHighlight, initialParentKeys, rememberCategory } =
  useSettingsDialog();
const { useMobileLayout } = useResponsiveLayout();
const dialog = useSettingsDialog();
const { uiZoomOpen } = useQuickActions();

// 同步后端配置
useSettingsStore().syncSystem();
const { t } = useI18n();

const activeId = ref(initialCategory.value);
const highlightKey = ref(initialHighlight.value);
const scrollRef = ref<HTMLElement>();
const isSearchActive = ref(false);
const showMobileMenu = ref(true);

const activeCategory = computed(() => settingsSchema.find((c) => c.id === activeId.value));

/** 按平台过滤 section 与其 items（含子项），统一收敛到 platformFilter */
const visibleSections = computed(() =>
  filterSectionsByPlatform(activeCategory.value?.sections ?? []),
);

/** 计算每个 section 的全局起始索引 */
const sectionStartIndices = computed(() => {
  const indices: number[] = [];
  let idx = 0;
  for (const sec of visibleSections.value) {
    indices.push(idx);
    idx += 1 + sec.items.length;
  }
  return indices;
});

const onCategorySelect = (id: string) => {
  activeId.value = id;
  highlightKey.value = undefined;
  rememberCategory(id);
  if (useMobileLayout.value) {
    showMobileMenu.value = false;
  }
  nextTick(() => scrollRef.value?.scrollTo({ top: 0 }));
};

/**
 * 定位设置项，子项收起时定位最近的父项
 * @param categoryId - 设置分类
 * @param itemKey - 设置项键名
 * @param parentKeys - 从外到内的父项键名
 */
const onSearchSelect = (categoryId: string, itemKey: string, parentKeys: string[] = []) => {
  highlightKey.value = itemKey;
  if (activeId.value !== categoryId) {
    activeId.value = categoryId;
  }
  if (useMobileLayout.value) {
    showMobileMenu.value = false;
  }
  nextTick(() => {
    setTimeout(() => {
      const el = [itemKey, ...parentKeys.toReversed()]
        .map((key) => document.getElementById(`setting-${key}`))
        .find((element) => element !== null);
      if (el) highlightKey.value = el.id.slice("setting-".length);
      el?.scrollIntoView({ block: "center", behavior: "smooth" });
      setTimeout(() => {
        highlightKey.value = undefined;
      }, 2500);
    }, 100);
  });
};

onMounted(() => {
  if (initialHighlight.value) {
    onSearchSelect(initialCategory.value, initialHighlight.value, initialParentKeys.value);
  }
});

// 页内再次定位：设置页已打开时 show() 只更新定位目标，这里响应变化
watch([initialCategory, initialHighlight], () => {
  if (initialHighlight.value) {
    onSearchSelect(initialCategory.value, initialHighlight.value, initialParentKeys.value);
  } else {
    onCategorySelect(initialCategory.value);
  }
});
</script>

<template>
  <div
    class="relative flex h-full overflow-hidden rounded-xl"
    :class="{ 'flex-col': useMobileLayout }"
  >
    <!-- 移动端不再使用抽屉 + 蒙层：分类列表与内容各占整页，避免右侧留白 -->
    <!-- 左侧（分类列表） -->
    <div
      v-show="!useMobileLayout || showMobileMenu"
      class="shrink-0 flex flex-col bg-surface-panel p-5"
      :class="useMobileLayout ? 'h-full w-full' : 'w-70'"
    >
      <div class="mb-5 px-1">
        <div v-if="useMobileLayout" class="mb-2 -ml-1">
          <SButton variant="text" size="small" @click="dialog.hide()">
            <template #icon><IconLucideArrowLeft /></template>
            {{ t("common.back") }}
          </SButton>
        </div>
        <h2 class="text-[22px] leading-tight font-bold mb-1">
          {{ t("settings.title") }}
        </h2>
        <p class="text-xs text-on-surface-variant/70">
          {{ t("settings.subtitle") }}
        </p>
      </div>

      <!-- 搜索 -->
      <SettingsSearch
        class="mb-4"
        @select="onSearchSelect"
        @active-change="isSearchActive = $event"
      />

      <!-- 菜单 -->
      <Transition name="fade">
        <div
          v-show="!isSearchActive"
          class="flex-1 min-h-0 overflow-y-auto [scrollbar-gutter:stable] -mr-5 pr-5"
        >
          <SettingsMenu
            :categories="settingsSchema"
            :active-id="activeId"
            @select="onCategorySelect"
          />
        </div>
      </Transition>

      <!-- 底部 -->
      <div class="shrink-0 mt-auto pt-4 px-1 flex items-center gap-1">
        <SButton variant="text" size="tiny" @click="openExternal(REPO_URL)">
          <template #icon><IconLucideGithub /></template>
          {{ REPO_NAME }}
        </SButton>
        <STag size="tiny">v{{ APP_VERSION }}</STag>
        <STag v-if="IS_APPX" size="tiny">{{ t("settings.storeVersion") }}</STag>
      </div>
    </div>

    <!-- 右侧 -->
    <div
      v-show="!useMobileLayout || !showMobileMenu"
      ref="scrollRef"
      class="min-w-0 flex-1 overflow-y-auto bg-surface relative"
      :class="useMobileLayout ? 'p-5' : 'py-6 px-8'"
    >
      <div v-if="useMobileLayout" class="mb-4">
        <SButton variant="text" size="small" @click="showMobileMenu = true">
          <template #icon><IconLucideArrowLeft /></template>
          返回
        </SButton>
      </div>
      <div v-if="activeCategory" :key="activeCategory.id" class="animate-fade-in">
        <component
          :is="activeCategory.component"
          v-if="activeCategory.component"
          :highlight-key="highlightKey"
        />
        <template v-else>
          <SettingsSection
            v-for="(sec, si) in visibleSections"
            :key="sec.id"
            :section="sec"
            :highlight-key="highlightKey"
            :start-index="sectionStartIndices[si] ?? 0"
          />
        </template>
      </div>
    </div>
    <!-- 界面缩放弹窗（原先挂在顶部齿轮菜单里） -->
    <UiZoomDialog v-model:open="uiZoomOpen" />
  </div>
</template>
