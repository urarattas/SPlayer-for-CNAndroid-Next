package top.imsyy.splayer_next.android.power

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * 中国 ROM 特化后台保活服务（默认隐形：不驻留通知）
 *
 * 存活链路：
 * 1. 播放中：MediaSessionService 的媒体前台服务兜底，用户只看到播放器本来的通知；
 * 2. 空闲：本服务以 sticky 方式常驻；每次拉起都会短暂登记前台再撤回（零通知模式的代价），
 *    借此拿到系统对后台启动前台服务的豁免窗口，使「被杀 → 定时器拉回」真正生效；
 * 3. 被清理器杀掉：:guard 守卫进程互拉 + 周期任务 + 闹钟三重兜底；
 * 4. 用户可选「静默前台服务」：常驻一条可静音、无角标的极简通知，系统按前台对待。
 *
 * 停止入口只有两处，都属于用户显式操作：App 设置页关闭（[stopByUser]）与常驻通知上的停止按钮。
 */
class KeepAliveService : Service() {
  override fun onCreate() {
    super.onCreate()
    isRunning = true
    KeepAlivePreferences.recordServiceStart(this)
    // 必须最先履行前台义务：本服务统一通过 startForegroundService 拉起，5 秒内不转前台会被系统判超时崩溃
    runCatching { KeepAliveNotification.promote(this, KeepAlivePreferences.isSilentForegroundEnabled(this)) }
      .onFailure { Log.w(TAG, "前台服务登记失败，降级为普通后台服务：${it.message}") }
    KeepAliveWatchdog.ensurePeriodicWork(this)
    ensureGuardRunning()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_STOP_BY_USER -> {
        // 唯一合法的停止路径之一：用户在常驻通知上点「停止保活」
        KeepAlivePreferences.markUserStopped(this)
        KeepAliveNotification.demote(this)
        stopSelf()
        return START_NOT_STICKY
      }
      ACTION_UPDATE_FOREGROUND_MODE -> applyForegroundMode()
    }
    if (!KeepAlivePreferences.isEnabled(this)) {
      KeepAliveNotification.demote(this)
      stopSelf()
      return START_NOT_STICKY
    }
    ensureGuardRunning()
    return START_STICKY
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    // 从最近任务划掉不属于用户关闭保活：立即排一次自拉起
    if (KeepAlivePreferences.isEnabled(this)) KeepAliveWatchdog.scheduleImmediateRestart(this)
    super.onTaskRemoved(rootIntent)
  }

  override fun onDestroy() {
    isRunning = false
    if (KeepAlivePreferences.isEnabled(this) && !KeepAlivePreferences.isUserStopped(this)) {
      KeepAliveWatchdog.scheduleImmediateRestart(this)
      KeepAliveWatchdog.ensurePeriodicWork(this)
    }
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder = binder

  /** 按当前模式切换前台形态：静默模式常驻通知，零通知模式登记后立刻撤回 */
  private fun applyForegroundMode() {
    runCatching { KeepAliveNotification.promote(this, KeepAlivePreferences.isSilentForegroundEnabled(this)) }
      .onFailure { Log.w(TAG, "切换前台形态失败：${it.message}") }
  }

  private fun ensureGuardRunning() {
    // 守卫进程独立于主进程（:guard），存活判断互不影响
    runCatching { startService(Intent(this, KeepAliveGuardService::class.java)) }
      .onFailure { Log.w(TAG, "启动守卫进程失败：${it.message}") }
  }

  private val binder: IBinder = android.os.Binder()

  companion object {
    private const val TAG = "SPlayerKeepAlive"
    const val ACTION_START = "top.imsyy.splayer_next.android.power.START"
    const val ACTION_STOP_BY_USER = "top.imsyy.splayer_next.android.power.STOP_BY_USER"
    const val ACTION_UPDATE_FOREGROUND_MODE = "top.imsyy.splayer_next.android.power.UPDATE_FOREGROUND_MODE"

    /** 前台服务是否存活（诊断用，进程重启后由 onCreate 置位） */
    @Volatile
    var isRunning: Boolean = false
      private set

    /**
     * 用户开启保活 / 系统定时器拉回时调用
     *
     * 统一走 startForegroundService：服务在 onCreate 立刻登记前台（零通知模式登记后撤回），
     * 这样后台上下文（开机广播、JobScheduler、闹钟）拉起时不会被 Android 8+ 的后台启动限制直接拒绝。
     * @param context - 任意上下文
     * @returns 是否成功提交启动请求
     */
    fun start(context: Context): Boolean =
      runCatching {
          ContextCompat.startForegroundService(
            context,
            Intent(context, KeepAliveService::class.java).setAction(ACTION_START),
          )
          true
        }
        .getOrElse { error ->
          Log.w(TAG, "拉起保活服务失败：${error.message}")
          false
        }

    /** 切换静默前台服务模式后刷新服务形态 */
    fun updateForegroundMode(context: Context) {
      runCatching {
          ContextCompat.startForegroundService(
            context,
            Intent(context, KeepAliveService::class.java).setAction(ACTION_UPDATE_FOREGROUND_MODE),
          )
        }
        .onFailure { Log.w(TAG, "刷新前台服务形态失败：${it.message}") }
    }

    /** 仅在用户关闭保活时调用 */
    fun stopByUser(context: Context) {
      KeepAlivePreferences.markUserStopped(context)
      context.stopService(Intent(context, KeepAliveService::class.java))
      context.stopService(Intent(context, KeepAliveGuardService::class.java))
      KeepAliveWatchdog.cancel(context)
    }
  }
}
