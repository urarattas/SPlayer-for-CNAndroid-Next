<script setup lang="ts">
import { searchSettings, type SettingSearchResult } from "@/settings/searchSettings";
import { isPlatformVisible } from "@/settings/platformFilter";
import { settingsSchema } from "@/settings/schema";
import type { SettingItem } from "@/types/settings-schema";

const emit = defineEmits<{
  select: [categoryId: string, itemKey: string, parentKeys: string[]];
  "active-change": [active: boolean];
}>();

const { t, te } = useI18n();
const query = ref("");
const isFocused = ref(false);

const isSearchActive = computed(() => isFocused.value && query.value.trim().length > 0);

watch(isSearchActive, (v) => emit("active-change", v));

/** 判断搜索结果所属分类、分组与设置项在当前平台是否可见，避免 Android 端命中桌面专属项 */
const isResultVisible = (result: SettingSearchResult): boolean => {
  const category = settingsSchema.find((cat) => cat.id === result.categoryId);
  if (!category || !isPlatformVisible(category.platform)) return false;
  const findItem = (items: SettingItem[]): SettingItem | undefined => {
    for (const item of items) {
      if (item.key === result.itemKey) return item;
      const nested = item.children ? findItem(item.children) : undefined;
      if (nested) return nested;
    }
    return undefined;
  };
  for (const section of category.sections ?? []) {
    const item = findItem(section.items);
    if (item) return isPlatformVisible(section.platform) && isPlatformVisible(item.platform);
  }
  return true;
};

const results = computed(() =>
  searchSettings(
    query.value,
    (key) => t(key),
    (key) => te(key),
  ).filter(isResultVisible),
);

/**
 * 定位搜索结果并清空输入
 * @param r - 选中的设置项
 */
const handleSelect = (r: SettingSearchResult) => {
  emit("select", r.categoryId, r.itemKey, r.parentKeys);
  query.value = "";
};

const handleBlur = () => {
  setTimeout(() => (isFocused.value = false), 150);
};
</script>

<template>
  <div class="relative">
    <SInput
      v-model="query"
      :placeholder="t('settings.search')"
      clearable
      @focus="isFocused = true"
      @blur="handleBlur"
    >
      <template #prefix>
        <IconLucideSearch class="size-3.5 text-on-surface-variant/50" />
      </template>
    </SInput>

    <!-- 搜索结果 -->
    <Transition
      enter-active-class="transition-[opacity,transform] duration-200 ease-out"
      leave-active-class="transition-[opacity,transform] duration-150 ease-in"
      enter-from-class="opacity-0 -translate-y-1"
      leave-to-class="opacity-0 -translate-y-1"
    >
      <div
        v-if="isSearchActive"
        class="motion-enter absolute left-0 right-0 top-full mt-2 max-h-[calc(75vh-220px)] overflow-y-auto rounded-lg border border-solid border-outline-variant/80 z-10 p-1"
      >
        <template v-if="results.length > 0">
          <div
            v-for="r in results"
            :key="`${r.categoryId}-${r.itemKey}`"
            class="flex flex-col px-3 py-2 rounded-lg cursor-pointer transition-[background-color] duration-200 hover:bg-on-surface/8"
            @mousedown.prevent="handleSelect(r)"
          >
            <span class="text-xs text-on-surface-variant/40">{{ r.categoryLabel }}</span>
            <span class="text-sm font-medium">{{ r.label }}</span>
            <span v-if="r.description" class="text-xs text-on-surface-variant/50 truncate">
              {{ r.description }}
            </span>
          </div>
        </template>
        <div v-else class="px-3 py-4 text-sm text-on-surface-variant/50 text-center">
          {{ t("common.noData") }}
        </div>
      </div>
    </Transition>
  </div>
</template>
