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
 * 两条硬约束：
 * 1. 加急任务（setExpedited）在 AOSP 里禁止同时设置时间约束，build() 会直接抛
 *    IllegalArgumentException，所以"30 秒后再拉起"只能用普通任务或闹钟；
 * 2. 周期的 PendingIntent 用同一个 requestCode，重复 set 会把已有闹钟往后推，
 *    因此这里用时间戳判断"已有更早的闹钟就不重设"。
 */
internal object KeepAliveWatchdog {
  private const val TAG = "SPlayerKeepAliveWatchdog"
  private const val JOB_ID_PERIODIC = 11453
  private const val JOB_ID_REVIVE = 11455
  private const val ALARM_PERIODIC = 11454
  private const val ALARM_REVIVE = 11456
  private const val PERIOD_MINUTES = 15L
  private const val REVIVE_DELAY_MS = 30_000L

  /** 注册周期任务（幂等：已有排队中的任务就不重复提交） */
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
        .onFailure { Log.w(TAG, "注册周期任务失败：" + it.message) }
    }
    scheduleAlarmOnce(context, ALARM_PERIODIC, KeepAliveReceiver.ACTION_WATCHDOG_TICK, PERIOD_MINUTES * 60_000L)
  }

  /** 被杀后快速自拉起：优先加急任务（Android 12+ 立即执行），闹钟作为兜底 */
  fun scheduleImmediateRestart(context: Context) {
    scheduleExpeditedRevive(context)
    scheduleAlarmOnce(context, ALARM_REVIVE, KeepAliveReceiver.ACTION_REVIVE_TICK, REVIVE_DELAY_MS)
  }

  private fun scheduleExpeditedRevive(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
    if (scheduler.getPendingJob(JOB_ID_REVIVE) != null) return
    // 加急任务不能带 minimumLatency / periodic，构建本身也要包在 runCatching 里
    val built =
      runCatching {
        JobInfo.Builder(JOB_ID_REVIVE, ComponentName(context, KeepAliveJobService::class.java))
          .setExpedited(true)
          .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
          .build()
      }.getOrNull()
    if (built == null) {
      Log.w(TAG, "加急重启任务构建失败，改为仅依赖闹钟")
      return
    }
    runCatching { scheduler.schedule(built) }
      .onFailure { Log.w(TAG, "注册加急重启任务失败：" + it.message) }
  }

  /** 已排定更早的闹钟时不重设，避免每次服务拉起都把 15 分钟闹钟往后推 */
  private fun scheduleAlarmOnce(context: Context, requestCode: Int, action: String, delayMs: Long) {
    val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
    val pending = pendingIntent(context, requestCode, action)
    val now = SystemClock.elapsedRealtime()
    val deadlineKey = "alarm_deadline_$requestCode"
    val existing = KeepAlivePreferences.alarmDeadline(context, deadlineKey)
    if (existing > now + 1_000L) return
    val triggerAt = now + delayMs
    runCatching {
        // setAndAllowWhileIdle 不需要 SCHEDULE_EXACT_ALARM 权限；Doze 下会被系统限流到约 9 分钟一次
        manager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
        KeepAlivePreferences.setAlarmDeadline(context, deadlineKey, triggerAt)
      }
      .onFailure { Log.w(TAG, "注册保活闹钟失败：" + it.message) }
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
    KeepAlivePreferences.clearAlarmDeadlines(context)
  }
}
