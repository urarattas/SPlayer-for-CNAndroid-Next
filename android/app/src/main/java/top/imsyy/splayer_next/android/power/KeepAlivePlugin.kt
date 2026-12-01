package top.imsyy.splayer_next.android.power

import androidx.core.app.NotificationManagerCompat
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin

/**
 * 后台保活桥接插件
 *
 * 前端只允许通过本插件开启/关闭保活，关闭动作等价于用户显式操作；
 * getStatus 返回的 running/restartCount 用于设置页展示真实存活状态。
 */
@CapacitorPlugin(name = "SPlayerKeepAlive")
class KeepAlivePlugin : Plugin() {
  /** 读取保活状态与系统权限现状 */
  @PluginMethod
  fun getStatus(call: PluginCall) {
    val appContext = context
    val result = JSObject()
    result.put("enabled", KeepAlivePreferences.isEnabled(appContext))
    result.put("userStopped", KeepAlivePreferences.isUserStopped(appContext))
    result.put("running", KeepAliveService.isRunning)
    result.put("silentForegroundEnabled", KeepAlivePreferences.isSilentForegroundEnabled(appContext))
    result.put("ignoringBatteryOptimizations", OemAutoStart.isIgnoringBatteryOptimizations(appContext))
    result.put("notificationsEnabled", NotificationManagerCompat.from(appContext).areNotificationsEnabled())
    result.put("oemName", OemAutoStart.vendorName())
    result.put("requiresManualAutoStart", OemAutoStart.requiresManualAutoStart())
    result.put("lastStartAt", KeepAlivePreferences.lastStartAt(appContext))
    result.put("restartCount", KeepAlivePreferences.restartCount(appContext))
    call.resolve(result)
  }

  /** 开启保活（用户操作）；拉起失败时如实返回错误，避免面板显示已开启但服务未运行 */
  @PluginMethod
  fun enable(call: PluginCall) {
    KeepAlivePreferences.markEnabled(context)
    if (KeepAliveService.start(context)) {
      call.resolve()
    } else {
      // 拉起失败时回滚开关，避免面板显示"已开启"而服务并未运行
      KeepAlivePreferences.markUserStopped(context)
      call.reject("KEEP_ALIVE_START_FAILED")
    }
  }

  /** 关闭保活（仅用户操作可调用） */
  @PluginMethod
  fun disable(call: PluginCall) {
    KeepAliveService.stopByUser(context)
    call.resolve()
  }

  /** 切换「静默前台服务」模式（默认关闭：完全不出通知） */
  @PluginMethod
  fun setSilentForeground(call: PluginCall) {
    val enabled = call.getBoolean("enabled", false) ?: false
    KeepAlivePreferences.setSilentForeground(context, enabled)
    // 未开启保活时不触碰服务：startForegroundService 后立刻 stopSelf 会触发 FGS 超时崩溃
    if (KeepAlivePreferences.isEnabled(context)) {
      if (enabled) KeepAliveService.start(context) else KeepAliveService.updateForegroundMode(context)
    }
    call.resolve()
  }

  /** 跳转厂商自启动管理页 */
  @PluginMethod
  fun openAutoStartSettings(call: PluginCall) {
    val result = JSObject()
    result.put("opened", OemAutoStart.openAutoStart(context))
    call.resolve(result)
  }

  /** 跳转电池优化设置页 */
  @PluginMethod
  fun openBatterySettings(call: PluginCall) {
    val result = JSObject()
    result.put("opened", OemAutoStart.openBatterySettings(context))
    call.resolve(result)
  }

  /** 申请忽略电池优化 */
  @PluginMethod
  fun requestIgnoreBatteryOptimizations(call: PluginCall) {
    val result = JSObject()
    result.put("requested", OemAutoStart.requestIgnoreBatteryOptimizations(context))
    call.resolve(result)
  }
}