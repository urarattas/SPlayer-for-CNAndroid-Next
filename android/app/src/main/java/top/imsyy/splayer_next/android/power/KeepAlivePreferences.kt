package top.imsyy.splayer_next.android.power

import android.content.Context
import android.content.SharedPreferences

/**
 * 保活开关的唯一权威存储
 *
 * 设计约束：保活只允许用户本人在 App 内主动关闭。任何系统/其他组件发起的停止请求都必须被忽略，
 * 因此「用户已开启」与「用户已关闭」是两份独立状态，只有设置页开关与常驻通知上的显式停止动作
 * 会写 [markUserStopped]。
 */
internal object KeepAlivePreferences {
  private const val PREFS_NAME = "splayer_keep_alive"
  private const val KEY_ENABLED = "enabled"
  private const val KEY_USER_STOPPED = "user_stopped"
  private const val KEY_LAST_START_AT = "last_start_at"
  private const val KEY_RESTART_COUNT = "restart_count"
  private const val KEY_SILENT_FOREGROUND = "silent_foreground"

  private fun prefs(context: Context): SharedPreferences =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  /** 用户是否开启保活 */
  fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

  /** 用户是否显式关闭过（用于区分「系统杀进程」与「用户关闭」） */
  fun isUserStopped(context: Context): Boolean = prefs(context).getBoolean(KEY_USER_STOPPED, false)

  /**
   * 是否启用「静默前台服务」
   *
   * 默认关闭：完全不出任何通知，靠 START_STICKY + JobScheduler + AlarmManager + 双进程互拉存活；
   * 播放时由 MediaSessionService 的前台服务兜住（那条通知是播放器本来就有的）。
   * 打开后才常驻 specialUse 前台服务，代价是通知栏会多一条可静音、无角标的极简通知。
   */
  fun isSilentForegroundEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_SILENT_FOREGROUND, false)

  fun setSilentForeground(context: Context, enabled: Boolean) {
    prefs(context).edit().putBoolean(KEY_SILENT_FOREGROUND, enabled).apply()
  }

  /** 用户开启保活，同时清除「用户已关闭」标记 */
  fun markEnabled(context: Context) {
    prefs(context).edit().putBoolean(KEY_ENABLED, true).putBoolean(KEY_USER_STOPPED, false).apply()
    writeMarker(context, true)
  }

  /** 用户关闭保活 */
  fun markUserStopped(context: Context) {
    prefs(context)
      .edit()
      .putBoolean(KEY_ENABLED, false)
      .putBoolean(KEY_USER_STOPPED, true)
      .putInt(KEY_RESTART_COUNT, 0)
      .apply()
    writeMarker(context, false)
  }

  /** 记录一次服务拉起，供诊断页展示重启次数 */
  fun recordServiceStart(context: Context) {
    val current = prefs(context)
    current.edit()
      .putLong(KEY_LAST_START_AT, System.currentTimeMillis())
      .putInt(KEY_RESTART_COUNT, current.getInt(KEY_RESTART_COUNT, 0) + 1)
      .apply()
  }

  /** 读取某类闹钟的排定时间（elapsedRealtime，毫秒） */
  fun alarmDeadline(context: Context, key: String): Long = prefs(context).getLong(key, 0L)

  /** 记录闹钟排定时间，避免同一 PendingIntent 被反复重设而后移 */
  fun setAlarmDeadline(context: Context, key: String, at: Long) {
    prefs(context).edit().putLong(key, at).apply()
  }

  fun clearAlarmDeadlines(context: Context) {
    val all = prefs(context).all.keys.filter { it.startsWith("alarm_deadline_") }
    if (all.isEmpty()) return
    val editor = prefs(context).edit()
    for (key in all) editor.remove(key)
    editor.apply()
  }

  /**
   * 跨进程读取开关状态
   *
   * :guard 进程与主进程不共享 SharedPreferences 缓存，用户在设置页关闭保活后守卫进程可能仍读到旧值
   * 而反复拉起主进程。这里额外维护一个文件标记，供 :guard 每次重新读盘判断。
   */
  fun isEnabledCrossProcess(context: Context): Boolean {
    val marker = java.io.File(context.filesDir, MARKER_FILE)
    if (!marker.exists()) return isEnabled(context)
    return runCatching { marker.readText().trim() == "1" }.getOrDefault(isEnabled(context))
  }

  private const val MARKER_FILE = "keep_alive_enabled.marker"

  private fun writeMarker(context: Context, enabled: Boolean) {
    runCatching { java.io.File(context.filesDir, MARKER_FILE).writeText(if (enabled) "1" else "0") }
  }

  /** 最近一次服务拉起时间戳（毫秒），0 表示从未拉起 */
  fun lastStartAt(context: Context): Long = prefs(context).getLong(KEY_LAST_START_AT, 0L)

  /** 服务累计拉起次数 */
  fun restartCount(context: Context): Int = prefs(context).getInt(KEY_RESTART_COUNT, 0)
}