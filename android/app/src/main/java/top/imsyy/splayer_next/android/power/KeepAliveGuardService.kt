package top.imsyy.splayer_next.android.power

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log

/**
 * 双进程互拉守卫（运行在 :guard 进程）
 *
 * 绑定 [KeepAliveService]，对端进程被杀时 ServiceConnection.onServiceDisconnected/onBindingDied
 * 会立即回调，此时主动拉起主进程前台服务。国产 ROM 清理后台时往往只杀主进程，
 * 该机制能把 App 拉回来；若守卫进程自身被清理，主进程的 onDestroy 也会重新 startService 拉起它。
 */
class KeepAliveGuardService : Service() {
  private var bound = false

  private val connection =
    object : ServiceConnection {
      override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
        if (binder == null) return
        Log.d(TAG, "主进程保活服务已连接")
      }

      override fun onServiceDisconnected(name: ComponentName?) {
        revive()
      }

      override fun onBindingDied(name: ComponentName?) {
        revive()
      }

      override fun onNullBinding(name: ComponentName?) {
        revive()
      }
    }

  override fun onCreate() {
    super.onCreate()
    bind()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (!KeepAlivePreferences.isEnabled(this)) {
      stopSelf()
      return START_NOT_STICKY
    }
    bind()
    // 守卫进程自身也要 sticky：被回收后系统重建时继续绑定主服务
    return START_STICKY
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun bind() {
    if (bound) return
    bound =
      runCatching {
        bindService(
          Intent(this, KeepAliveService::class.java),
          connection,
          Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT,
        )
      }.getOrDefault(false)
  }

  private fun revive() {
    if (!KeepAlivePreferences.isEnabled(this)) return
    Log.i(TAG, "主进程保活服务断开，尝试拉起")
    runCatching { KeepAliveService.start(this) }
      .onFailure { Log.w(TAG, "拉取主进程失败：${it.message}") }
  }

  override fun onDestroy() {
    if (bound) {
      runCatching { unbindService(connection) }
      bound = false
    }
    super.onDestroy()
  }

  companion object {
    private const val TAG = "SPlayerKeepAliveGuard"
  }
}