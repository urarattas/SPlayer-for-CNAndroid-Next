package top.imsyy.splayer_next.android.power

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 保活广播入口：开机、应用升级、定时器兜底、常驻通知上的停止按钮
 *
 * 该接收器在 manifest 中为 exported=false：系统广播（BOOT_COMPLETED 等以 system uid 发送）
 * 与通知的 PendingIntent 都能正常送达，而第三方应用无法构造显式广播来关闭保活。
 */
class KeepAliveReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    when (intent?.action) {
      KeepAliveService.ACTION_STOP_BY_USER -> {
        // 用户在常驻通知上点「停止保活」，属于唯一的合法停止路径之一
        KeepAliveService.stopByUser(context)
        return
      }
      ACTION_WATCHDOG_TICK,
      ACTION_REVIVE_TICK,
      Intent.ACTION_BOOT_COMPLETED,
      ACTION_QUICKBOOT_POWERON,
      Intent.ACTION_MY_PACKAGE_REPLACED,
      -> Unit
    }
    if (!KeepAlivePreferences.isEnabled(context)) return
    if (!KeepAliveService.start(context)) {
      // 后台拉起被系统拒绝时，保留定时器等下一次机会
      KeepAliveWatchdog.ensurePeriodicWork(context)
      Log.w(TAG, "保活服务未能拉起（" + intent?.action + "），已改为定时兜底")
    }
  }

  companion object {
    private const val TAG = "SPlayerKeepAliveBoot"
    const val ACTION_WATCHDOG_TICK = "top.imsyy.splayer_next.android.power.WATCHDOG_TICK"
    const val ACTION_REVIVE_TICK = "top.imsyy.splayer_next.android.power.REVIVE_TICK"
    const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
  }
}
