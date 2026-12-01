<script setup lang="ts">
/**
 * 设置页
 *
 * Android 上设置是独立页面而不是弹窗：可被路由/深链直接打开、返回键自然回退，
 * 内容与弹窗版一致，复用 SettingsContent 的分类菜单 + 滚动内容区。
 */
const SettingsContent = defineAsyncComponent(
  () => import("@/components/settings/SettingsContent.vue"),
);

const { t } = useI18n();
</script>

<template>
  <div class="flex h-full min-h-0 flex-col bg-surface">
    <Suspense>
      <SettingsContent class="h-full" />
      <template #fallback>
        <div class="h-full flex items-center justify-center gap-2 text-on-surface-variant">
          <SLoading class="size-5 text-primary" />
          {{ t("common.loading") }}
        </div>
      </template>
    </Suspense>
  </div>
</template>
