package top.imsyy.splayer_next.android.power

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log

/**
 * 保活定时器：JobScheduler（周期 + 加急一次性）与 AlarmManager 双层兜底
 *
 * 国产 ROM 会清理 JobScheduler 队列，因此再加一层 AlarmManager。两层的 PendingIntent / JobId
 * 相互独立：立即重启与周期兜底不能共用同一 requestCode，否则后者会把前者的闹钟覆盖掉。
 */
internal object KeepAliveWatchdog {
  private const val TAG = "SPlayerKeepAliveWatchdog"
  private const val JOB_ID_PERIODIC = 11453
  private const val JOB_ID_REVIVE = 11455
  private const val ALARM_PERIODIC = 11454
  private const val ALARM_REVIVE = 11456
  private const val PERIOD_MINUTES = 15L
  private const val REVIVE_DELAY_MS = 30_000L

  /** 注册周期任务（幂等：已有排队中的任务就不重复提交，避免把自己的执行挤掉） */
  fun ensurePeriodicWork(context: Context) {
    val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
    if (scheduler.getPendingJob(JOB_ID_PERIODIC) == null) {
      val job =
        JobInfo.Builder(JOB_ID_PERIODIC, ComponentName(context, KeepAliveJobService::class.java))
          .setPersisted(true)
          .setPeriodic(PERIOD_MINUTES * 60_000L)
          .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
          .setBackoffCriteria(60_000L, JobInfo.BACKOFF_POLICY_LINEAR)
          .build()
      runCatching { scheduler.schedule(job) }
        .onFailure { Log.w(TAG, "注册周期任务失败：${it.message}") }
    }
    scheduleAlarm(context, ALARM_PERIODIC, KeepAliveReceiver.ACTION_WATCHDOG_TICK, PERIOD_MINUTES * 60_000L)
  }

  /** 被杀后快速自拉起：优先走加急任务（Android 12+ 可拿到前台服务启动豁免），闹钟作为兜底 */
  fun scheduleImmediateRestart(context: Context) {
    scheduleExpeditedRevive(context)
    scheduleAlarm(context, ALARM_REVIVE, KeepAliveReceiver.ACTION_REVIVE_TICK, REVIVE_DELAY_MS)
  }

  private fun scheduleExpeditedRevive(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
    if (scheduler.getPendingJob(JOB_ID_REVIVE) != null) return
    val job =
      JobInfo.Builder(JOB_ID_REVIVE, ComponentName(context, KeepAliveJobService::class.java))
        .setExpedited(true)
        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
        .setMinimumLatency(REVIVE_DELAY_MS)
        .build()
    runCatching { scheduler.schedule(job) }
      .onFailure { Log.w(TAG, "注册加急重启任务失败：${it.message}") }
  }

  private fun scheduleAlarm(context: Context, requestCode: Int, action: String, delayMs: Long) {
    val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
    val pending = pendingIntent(context, requestCode, action)
    val triggerAt = SystemClock.elapsedRealtime() + delayMs
    runCatching {
        // setAndAllowWhileIdle 不需要 SCHEDULE_EXACT_ALARM 权限；Doze 下会被系统限流到约 9 分钟一次
        manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
      }
      .onFailure { Log.w(TAG, "注册保活闹钟失败：${it.message}") }
  }

  private fun pendingIntent(context: Context, requestCode: Int, action: String): PendingIntent =
    PendingIntent.getBroadcast(
      context,
      requestCode,
      Intent(context, KeepAliveReceiver::class.java).setAction(action),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

  /** 用户关闭保活后清理所有定时器 */
  fun cancel(context: Context) {
    val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
    scheduler?.cancel(JOB_ID_PERIODIC)
    scheduler?.cancel(JOB_ID_REVIVE)
    val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
    if (manager != null) {
      runCatching { manager.cancel(pendingIntent(context, ALARM_PERIODIC, KeepAliveReceiver.ACTION_WATCHDOG_TICK)) }
      runCatching { manager.cancel(pendingIntent(context, ALARM_REVIVE, KeepAliveReceiver.ACTION_REVIVE_TICK)) }
    }
  }
}
