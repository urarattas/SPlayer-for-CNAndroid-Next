<script setup lang="ts">
import { toast } from "@/composables/useToast";
import bridge from "@/services/bridge";
import type { KeepAliveStatus } from "@/plugins/androidKeepAlive";
import IconLucideActivity from "~icons/lucide/activity";
import IconLucideBatteryCharging from "~icons/lucide/battery-charging";
import IconLucideRocket from "~icons/lucide/rocket";
import IconLucideShieldCheck from "~icons/lucide/shield-check";

defineOptions({ inheritAttrs: false });

const { t } = useI18n();

const loading = ref(false);
const status = ref<KeepAliveStatus | null>(null);

/** 读取保活与系统权限现状 */
const refresh = async (): Promise<void> => {
  try {
    status.value = await bridge.keepAlive.getStatus();
  } catch {
    status.value = null;
  }
};

let refreshTimer: ReturnType<typeof setInterval> | null = null;
onMounted(() => {
  void refresh();
  refreshTimer = setInterval(() => void refresh(), 30000);
});
onUnmounted(() => {
  if (refreshTimer) clearInterval(refreshTimer);
});

/** 开启 / 关闭保活（关闭等价于用户显式操作） */
const toggleEnabled = async (enabled: boolean): Promise<void> => {
  loading.value = true;
  try {
    await bridge.keepAlive.setEnabled(enabled);
    await refresh();
    toast.success(
      enabled ? t("settings.keepAlive.toast.enabled") : t("settings.keepAlive.toast.disabled"),
    );
  } catch {
    toast.error(t("settings.keepAlive.toast.failed"));
  } finally {
    loading.value = false;
  }
};

/** 切换静默前台服务模式 */
const toggleSilentForeground = async (enabled: boolean): Promise<void> => {
  loading.value = true;
  try {
    await bridge.keepAlive.setSilentForeground(enabled);
    await refresh();
  } catch {
    await refresh();
    toast.error(t("settings.keepAlive.toast.failed"));
  } finally {
    loading.value = false;
  }
};

/** 申请忽略电池优化 */
const requestIgnoreBattery = async (): Promise<void> => {
  const result = await bridge.keepAlive.requestIgnoreBatteryOptimizations();
  await refresh();
  if (!result.requested) toast.error(t("settings.keepAlive.toast.failed"));
};

/** 跳转厂商自启动管理页 */
const openAutoStart = async (): Promise<void> => {
  const result = await bridge.keepAlive.openAutoStartSettings();
  if (!result.opened) toast.error(t("settings.keepAlive.toast.failed"));
};

/** 最近一次拉起时间的人类可读描述 */
const lastStartText = computed(() => {
  const at = status.value?.lastStartAt ?? 0;
  if (!at) return t("settings.keepAlive.status.never");
  return new Date(at).toLocaleString();
});
</script>

<template>
  <div class="flex flex-col gap-3">
    <SCard variant="settings" :bordered="true">
      <div class="flex items-start justify-between gap-3">
        <div class="min-w-0 flex flex-col gap-1">
          <span class="text-sm font-medium text-on-surface">
            {{ t("settings.keepAlive.toggle.label") }}
          </span>
          <span class="text-xs text-on-surface-variant leading-relaxed">
            {{ t("settings.keepAlive.toggle.desc") }}
          </span>
        </div>
        <SSwitch
          :model-value="status?.enabled ?? false"
          :disabled="loading"
          @update:model-value="toggleEnabled"
        />
      </div>
      <div class="mt-3 flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-on-surface-variant">
        <span class="inline-flex items-center gap-1">
          <IconLucideActivity
            class="size-3.5"
            :class="status?.running ? 'text-primary' : 'text-on-surface-variant/60'"
          />
          {{
            status?.running
              ? t("settings.keepAlive.status.running")
              : t("settings.keepAlive.status.stopped")
          }}
        </span>
        <span>{{ t("settings.keepAlive.status.restarts", { count: status?.restartCount ?? 0 }) }}</span>
        <span>{{ t("settings.keepAlive.status.lastStart", { time: lastStartText }) }}</span>
      </div>
    </SCard>

    <SCard variant="settings" :bordered="true">
      <div class="flex items-start justify-between gap-3">
        <div class="min-w-0 flex flex-col gap-1">
          <span class="text-sm font-medium text-on-surface inline-flex items-center gap-1.5">
            <IconLucideBatteryCharging class="size-4" />
            {{ t("settings.keepAlive.battery.label") }}
          </span>
          <span class="text-xs text-on-surface-variant leading-relaxed">
            {{ t("settings.keepAlive.battery.desc") }}
          </span>
        </div>
        <SButton
          v-if="!status?.ignoringBatteryOptimizations"
          size="small"
          variant="secondary"
          round
          @click="requestIgnoreBattery"
        >
          {{ t("settings.keepAlive.battery.action") }}
        </SButton>
        <span v-else class="text-xs text-primary inline-flex items-center gap-1 shrink-0">
          <IconLucideShieldCheck class="size-3.5" />
          {{ t("settings.keepAlive.battery.ok") }}
        </span>
      </div>
    </SCard>

    <SCard v-if="status?.requiresManualAutoStart" variant="settings" :bordered="true">
      <div class="flex items-start justify-between gap-3">
        <div class="min-w-0 flex flex-col gap-1">
          <span class="text-sm font-medium text-on-surface inline-flex items-center gap-1.5">
            <IconLucideRocket class="size-4" />
            {{ t("settings.keepAlive.autostart.label", { oem: status?.oemName ?? "" }) }}
          </span>
          <span class="text-xs text-on-surface-variant leading-relaxed">
            {{ t("settings.keepAlive.autostart.desc") }}
          </span>
        </div>
        <SButton size="small" variant="secondary" round @click="openAutoStart">
          {{ t("settings.keepAlive.autostart.action") }}
        </SButton>
      </div>
    </SCard>

    <SCard variant="settings" :bordered="true">
      <div class="flex items-start justify-between gap-3">
        <div class="min-w-0 flex flex-col gap-1">
          <span class="text-sm font-medium text-on-surface">
            {{ t("settings.keepAlive.silent.label") }}
          </span>
          <span class="text-xs text-on-surface-variant leading-relaxed">
            {{ t("settings.keepAlive.silent.desc") }}
          </span>
        </div>
        <SSwitch
          :model-value="status?.silentForegroundEnabled ?? false"
          :disabled="loading || !status?.enabled"
          @update:model-value="toggleSilentForeground"
        />
      </div>
    </SCard>

    <div class="rounded-lg bg-surface-alt/60 px-3 py-2 text-xs leading-relaxed text-on-surface-variant">
      {{ t("settings.keepAlive.limit") }}
    </div>
  </div>
</template>