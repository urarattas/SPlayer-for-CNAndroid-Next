package top.imsyy.splayer_next.android.power

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import top.imsyy.splayer_next.android.R

/**
 * 保活前台通知
 *
 * 两条路径：
 * - 用户开启「静默前台服务」：常驻一条 IMPORTANCE_MIN、静音、无角标的极简通知；
 * - 默认（零通知）模式：为满足 Android 对 startForegroundService 的 5 秒义务，先登记前台再立刻撤回，
 *   通知不会驻留。这条路径同时让系统把进程视为「刚启动过前台服务」，后台拉起才不会被拒。
 */
object KeepAliveNotification {
  private const val TAG = "SPlayerKeepAliveNotif"
  const val CHANNEL_ID = "splayer_keep_alive_silent"
  const val NOTIFICATION_ID = 11452

  /** 创建极低打扰通道（IMPORTANCE_MIN：不响铃、不亮屏、无角标） */
  private fun ensureChannel(context: Context) {
    val manager = ContextCompat.getSystemService(context, NotificationManager::class.java) ?: return
    if (manager.getNotificationChannel(CHANNEL_ID) != null) return
    val channel =
      NotificationChannel(CHANNEL_ID, "后台常驻（静默）", NotificationManager.IMPORTANCE_MIN).apply {
        description = "仅在开启静默前台服务时使用，可随时在系统通知设置中关闭"
        setShowBadge(false)
        enableVibration(false)
        enableLights(false)
        setSound(null, null)
        lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
      }
    manager.createNotificationChannel(channel)
  }

  /** 构建通知；仅常驻模式下附带「停止保活」按钮 */
  private fun build(context: Context, persistent: Boolean): android.app.Notification {
    val builder =
      NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_splayer)
        .setContentTitle("SPlayer 正在后台运行")
        .setSilent(true)
        .setOngoing(persistent)
        .setOnlyAlertOnce(true)
        .setShowWhen(false)
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setVisibility(NotificationCompat.VISIBILITY_SECRET)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
    if (persistent) {
      val stopIntent =
        PendingIntent.getBroadcast(
          context,
          1,
          Intent(context, KeepAliveReceiver::class.java).setAction(KeepAliveService.ACTION_STOP_BY_USER),
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
      builder.addAction(0, "停止保活", stopIntent)
    }
    return builder.build()
  }

  /**
   * 履行前台服务义务
   * @param service - 保活服务
   * @param persistent - true 常驻静默通知；false 登记后立即撤回（零通知模式）
   */
  fun promote(service: Service, persistent: Boolean) {
    ensureChannel(service)
    ServiceCompat.startForeground(
      service,
      NOTIFICATION_ID,
      build(service, persistent),
      foregroundType(),
    )
    if (!persistent) ServiceCompat.stopForeground(service, ServiceCompat.STOP_FOREGROUND_REMOVE)
  }

  /** 退出前台状态并移除通知 */
  fun demote(service: Service) {
    runCatching { ServiceCompat.stopForeground(service, ServiceCompat.STOP_FOREGROUND_REMOVE) }
      .onFailure { Log.w(TAG, "退出前台服务失败：${it.message}") }
  }

  /**
   * 前台服务类型
   *
   * Android 14+ 保活必须声明 specialUse；Android 10~13 用 MANIFEST 交给系统按声明取值
   * （低版本不认识 specialUse 位，直接传该位会被判为非法类型）。
   */
  fun foregroundType(): Int =
    when {
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST
      else -> 0
    }
}
