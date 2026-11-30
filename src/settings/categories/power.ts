import type { SettingCategory } from "@/types/settings-schema";
import KeepAlivePanel from "@/components/settings/custom/KeepAlivePanel.vue";
import IconLucideBatteryCharging from "~icons/lucide/battery-charging";

const powerCategory: SettingCategory = {
  id: "power",
  icon: IconLucideBatteryCharging,
  platform: "android",
  sections: [
    {
      id: "power",
      items: [
        {
          key: "keepAlivePanel",
          type: "custom",
          component: KeepAlivePanel,
          fullWidth: true,
        },
      ],
    },
  ],
};

export default powerCategory;