package top.imsyy.splayer_next.android.power

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log

/**
 * 国产 ROM 后台存活相关入口
 *
 * 各家 ROM 的自启动/后台运行开关没有统一 API，只能按厂商逐个尝试跳转 Activity。
 * 全部带 try-catch 与兜底：跳转失败时回落到系统「应用详情页」，避免用户点按钮无反应。
 */
object OemAutoStart {
  private const val TAG = "SPlayerOemAutoStart"

  /** 自启动管理页候选（同一厂商不同 ROM 版本可能不同，按顺序尝试） */
  private val AUTO_START_TARGETS =
    listOf(
      // 小米 / Redmi / POCO（HyperOS、MIUI）
      "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",
      // 华为 HarmonyOS / EMUI
      "com.huawei.systemmanager/com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
      "com.huawei.systemmanager/com.huawei.systemmanager.optimize.process.ProtectActivity",
      // 荣耀 MagicOS
      "com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
      // OPPO ColorOS / realme UI / 一加 ColorOS
      "com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity",
      "com.oppo.safe/com.oppo.safe.permission.startup.StartupAppListActivity",
      "com.coloros.safecenter/com.coloros.safecenter.startupapp.StartupAppListActivity",
      // vivo OriginOS / FuntouchOS
      "com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
      "com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
      // 魅族 Flyme
      "com.meizu.safe/com.meizu.safe.permission.SmartBGActivity",
      // 三星 One UI
      "com.samsung.android.lool/com.samsung.android.sm.ui.battery.BatteryActivity",
      // 一加旧版氢 OS
      "com.oneplus.security/com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
      // 华硕
      "com.asus.mobilemanager/com.asus.mobilemanager.powersaver.PowerSaverSettings",
      // 传音 Infinix / TECNO / itel
      "com.transsion.phonemaster/com.transsion.phonemaster.bootapp.BootAppRevokePermission",
    )

  /** 读取厂商名（用于设置页展示对应引导文案） */
  fun vendorName(): String {
    val brand = Build.BRAND.orEmpty().lowercase()
    val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
    return when {
      brand.contains("redmi") || brand.contains("poco") || manufacturer.contains("xiaomi") -> "小米 / Redmi（HyperOS）"
      manufacturer.contains("honor") || brand.contains("honor") -> "荣耀（MagicOS）"
      manufacturer.contains("huawei") -> "华为（HarmonyOS / EMUI）"
      brand.contains("realme") -> "realme UI"
      brand.contains("oneplus") -> "一加（ColorOS）"
      manufacturer.contains("oppo") -> "OPPO（ColorOS）"
      brand.contains("iqoo") -> "iQOO（OriginOS）"
      manufacturer.contains("vivo") -> "vivo（OriginOS）"
      manufacturer.contains("meizu") -> "魅族（Flyme）"
      manufacturer.contains("samsung") -> "三星（One UI）"
      manufacturer.contains("asus") -> "华硕"
      manufacturer.contains("transsion") || brand.contains("infinix") || brand.contains("tecno") -> "传音（Infinix / TECNO）"
      else -> Build.MANUFACTURER.orEmpty().ifBlank { "未知厂商" }
    }
  }

  /** 该 ROM 是否需要手动开启自启动（国产 ROM 基本都是） */
  fun requiresManualAutoStart(): Boolean {
    val m = (Build.MANUFACTURER.orEmpty() + Build.BRAND.orEmpty()).lowercase()
    return listOf("xiaomi", "redmi", "poco", "huawei", "honor", "oppo", "realme", "oneplus", "vivo", "iqoo", "meizu", "samsung", "asus", "transsion", "infinix", "tecno", "lenovo", "zte", "nubia", "smartisan", "letv")
      .any { m.contains(it) }
  }

  /** 打开自启动管理页，返回是否成功跳转 */
  fun openAutoStart(context: Context): Boolean {
    for (target in AUTO_START_TARGETS) {
      val parts = target.split("/")
      if (parts.size != 2) continue
      val intent = Intent().setComponent(ComponentName(parts[0], parts[1])).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      if (launch(context, intent)) return true
    }
    return openAppDetails(context)
  }

  /** 打开电池优化设置页 */
  fun openBatterySettings(context: Context): Boolean {
    val intents =
      listOf(
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
      )
    for (intent in intents) {
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      if (launch(context, intent)) return true
    }
    return false
  }

  /** 申请忽略电池优化（部分 ROM 会直接弹系统授权框，失败时回落到设置页） */
  fun requestIgnoreBatteryOptimizations(context: Context): Boolean {
    if (isIgnoringBatteryOptimizations(context)) return true
    val packageUri = Uri.parse("package:" + context.packageName)
    val direct =
      Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (launch(context, direct)) return true
    return openBatterySettings(context)
  }

  /** 是否已在电池优化白名单 */
  fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    val manager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
    return manager.isIgnoringBatteryOptimizations(context.packageName)
  }

  private fun openAppDetails(context: Context): Boolean {
    val intent =
      Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return launch(context, intent)
  }

  private fun launch(context: Context, intent: Intent): Boolean =
    runCatching {
        context.startActivity(intent)
        true
      }
      .getOrElse { error ->
        Log.d(TAG, "跳转失败：" + intent.component + " / " + error.message)
        false
      }
}