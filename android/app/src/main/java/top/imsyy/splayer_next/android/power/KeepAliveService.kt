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
 * 2. 空闲：本服务以 sticky 方式常驻，被系统因低内存回收后会由 START_STICKY 重建；
 *    零通知模式下会短暂登记前台再撤回——它不提供"后台启动前台服务"的豁免，
 *    真正的拉回能力依赖：开机/包替换广播、用户已把本应用加入电池优化白名单（属于官方豁免）、
 *    :guard 进程的 BIND_IMPORTANT 绑定，以及系统对 sticky 服务的自动重建；
 * 3. 被清理器杀掉：:guard 守卫进程互拉 + 周期任务 + 闹钟三重兜底；
 * 4. 用户可选「静默前台服务」：常驻一条可静音、无角标的极简通知，系统按前台对待。
 *
 * 停止入口只有两处，都属于用户显式操作：App 设置页关闭（[stopByUser]）与常驻通知上的停止按钮。
 */
class KeepAliveService : Service() {
  private var aborting = false

  override fun onCreate() {
    super.onCreate()
    isRunning = true
    KeepAlivePreferences.recordServiceStart(this)
    // 必须最先履行前台义务：本服务统一通过 startForegroundService 拉起，5 秒内不转前台会被系统判超时崩溃。
    // 登记失败时主动自停（否则系统侧仍会计时并在到期后抛 RemoteServiceException），并抑制 onDestroy 的立即重排，
    // 避免"重启 → 再失败"的死循环
    runCatching { KeepAliveNotification.promote(this, KeepAlivePreferences.isSilentForegroundEnabled(this)) }
      .onFailure {
        Log.w(TAG, "前台服务登记失败，自停以避免崩溃循环：" + it.message)
        aborting = true
        stopSelf()
      }
    KeepAliveWatchdog.ensurePeriodicWork(this)
    ensureGuardRunning()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    // 每次 startForegroundService 都必须在 5 秒内登记前台：服务已在运行时 onStartCommand 会再被调用，
    // 而 onCreate 不会重跑，因此这里必须再登记一次，否则系统按 FGS 超时判定崩溃
    runCatching { KeepAliveNotification.promote(this, KeepAlivePreferences.isSilentForegroundEnabled(this)) }
      .onFailure { Log.w(TAG, "前台服务登记失败：${it.message}") }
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
    if (aborting) {
      // 前台登记失败的自停不做重排，等用户下次手动打开
      super.onDestroy()
      return
    }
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
