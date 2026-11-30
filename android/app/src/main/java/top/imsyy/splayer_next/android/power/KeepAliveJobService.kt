package top.imsyy.splayer_next.android.power

import android.app.job.JobParameters
import android.app.job.JobService
import android.util.Log

/** JobScheduler 兜底：周期任务与加急重启任务都从这里拉起保活前台服务 */
class KeepAliveJobService : JobService() {
  override fun onStartJob(params: JobParameters?): Boolean {
    if (!KeepAlivePreferences.isEnabled(this)) return false
    if (!KeepAliveService.start(this)) Log.w(TAG, "任务未能拉起保活服务，等待下一次调度")
    // 任务本身立即结束：保活存活由服务自身与闹钟负责，不需要占住 JobScheduler 配额
    return false
  }

  override fun onStopJob(params: JobParameters?): Boolean = KeepAlivePreferences.isEnabled(this)

  companion object {
    private const val TAG = "SPlayerKeepAliveJob"
  }
}
