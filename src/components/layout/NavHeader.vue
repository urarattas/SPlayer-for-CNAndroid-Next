<script setup lang="ts">
import { isAndroid } from "@/services/bridge";
import { useSettingsDialog } from "@/settings/useSettingsDialog";
import { useWindowControls } from "@/composables/useWindowControls";
import { useUpdateStore } from "@/stores/update";

const { t } = useI18n();
const { show: showSettings } = useSettingsDialog();
const update = useUpdateStore();
const { isBorderless } = useWindowControls();
</script>

<template>
  <div class="flex items-center justify-between flex-1 h-full min-w-0 app-drag-region relative">
    <!-- 左侧：搜索 + 更新提示（无前进/后退，移动端靠手势与页面内返回按钮） -->
    <div class="flex items-center gap-2 sm:gap-3 min-w-0 shrink-0">
      <NavSearch />
      <SButton
        v-if="update.hasUpdate"
        class="app-no-drag shrink-0 lt-md:hidden"
        variant="tertiary"
        circle
        :size="40"
        :icon-size="20"
        :title="t('update.dialogTitle')"
        @click="update.openDialog()"
      >
        <template #icon><IconLucideCircleArrowUp /></template>
      </SButton>
    </div>
    <!-- 中间 -->
    <div class="flex-1 h-full min-w-4" />
    <!-- 右侧：账号 + 设置（点击直接进入设置页） -->
    <div class="flex items-center gap-2 sm:gap-3 shrink-0">
      <NavUser />
      <SButton
        class="app-no-drag shrink-0"
        variant="tertiary"
        circle
        :size="40"
        @click="showSettings()"
      >
        <template #icon><IconLucideSettings /></template>
      </SButton>
      <template v-if="!isAndroid && isBorderless">
        <SDivider vertical />
        <WindowControls />
      </template>
    </div>
  </div>
</template>
