package top.imsyy.splayer_next.android.update

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用自更新插件
 *
 * 只负责「下载安装包」与「拉起系统安装器」两件原生才能做的事：
 * 版本检查、ABI 选择、进度状态归集都在渲染层（bridge.update）完成。
 * 下载目录固定为应用私有 files/updates，安装通过 FileProvider 授权给系统安装器。
 */
@CapacitorPlugin(name = "SPlayerUpdate")
class AppUpdatePlugin : Plugin() {
  private val executor = Executors.newSingleThreadExecutor()
  private val cancelled = AtomicBoolean(false)

  @Volatile private var activeConnection: HttpURLConnection? = null

  override fun handleOnDestroy() {
    cancelled.set(true)
    runCatching { activeConnection?.disconnect() }
    executor.shutdownNow()
    super.handleOnDestroy()
  }

  /** 读取安装包自身的版本与 ABI 信息 */
  @PluginMethod
  fun getBuildInfo(call: PluginCall) {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    val result = JSObject()
    result.put("versionName", info.versionName ?: "")
    result.put("versionCode", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong())
    result.put("packageName", context.packageName)
    result.put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "")
    call.resolve(result)
  }

  /** 是否已允许本应用安装未知来源应用 */
  @PluginMethod
  fun canInstallPackages(call: PluginCall) {
    val allowed =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.packageManager.canRequestPackageInstalls()
      else true
    val result = JSObject()
    result.put("allowed", allowed)
    call.resolve(result)
  }

  /** 跳转「安装未知应用」授权页 */
  @PluginMethod
  fun openInstallPermissionSettings(call: PluginCall) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      runCatching { context.startActivity(intent) }
    }
    call.resolve()
  }

  /**
   * 下载安装包到私有目录
   * 调用参数：url、fileName；下载过程通过 downloadProgress 事件回传百分比
   */
  @PluginMethod
  fun downloadApk(call: PluginCall) {
    val url = call.getString("url")
    val fileName = call.getString("fileName")
    if (url.isNullOrBlank() || fileName.isNullOrBlank()) {
      call.reject("INVALID_ARGS")
      return
    }
    cancelled.set(false)
    executor.execute {
      try {
        val dir = File(context.filesDir, UPDATES_DIR).apply { mkdirs() }
        val target = File(dir, fileName)
        if (target.exists()) target.delete()
        val temp = File(dir, fileName + ".part")
        if (temp.exists()) temp.delete()

        var connection = openConnection(url)
        var redirects = 0
        while (connection.responseCode in 300..399 && redirects < 5) {
          val location = connection.getHeaderField("Location") ?: break
          connection.disconnect()
          connection = openConnection(location)
          redirects++
        }
        activeConnection = connection
        if (connection.responseCode !in 200..299) {
          throw IllegalStateException("HTTP " + connection.responseCode)
        }
        val total = connection.contentLengthLong.coerceAtLeast(0L)
        connection.inputStream.use { input ->
          FileOutputStream(temp).use { output ->
            val buffer = ByteArray(BUFFER_SIZE)
            var received = 0L
            var lastPercent = -1
            while (true) {
              if (cancelled.get()) {
                temp.delete()
                rejectOnMain(call, "DOWNLOAD_CANCELLED")
                return@execute
              }
              val read = input.read(buffer)
              if (read <= 0) break
              output.write(buffer, 0, read)
              received += read
              val percent = if (total > 0) ((received * 100) / total).toInt() else 0
              if (percent != lastPercent) {
                lastPercent = percent
                val payload = JSObject()
                payload.put("percent", percent)
                payload.put("received", received)
                payload.put("total", total)
                notifyListeners("downloadProgress", payload)
              }
            }
            output.flush()
          }
        }
        if (temp.length() <= 0) {
          temp.delete()
          throw IllegalStateException("EMPTY_RESPONSE")
        }
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) throw IllegalStateException("RENAME_FAILED")

        val result = JSObject()
        result.put("fileName", fileName)
        result.put("bytes", target.length())
        resolveOnMain(call, result)
      } catch (error: Exception) {
        Log.w(TAG, "下载安装包失败：" + error.message)
        rejectOnMain(call, "DOWNLOAD_FAILED", error)
      } finally {
        runCatching { activeConnection?.disconnect() }
        activeConnection = null
      }
    }
  }

  /** 取消进行中的下载 */
  @PluginMethod
  fun cancelDownload(call: PluginCall) {
    cancelled.set(true)
    runCatching { activeConnection?.disconnect() }
    call.resolve()
  }

  /** 拉起系统安装器 */
  @PluginMethod
  fun installApk(call: PluginCall) {
    val fileName = call.getString("fileName")
    if (fileName.isNullOrBlank()) {
      call.reject("INVALID_ARGS")
      return
    }
    val file = File(File(context.filesDir, UPDATES_DIR), fileName)
    if (!file.exists()) {
      call.reject("APK_NOT_FOUND")
      return
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
      call.reject("INSTALL_PERMISSION_REQUIRED")
      return
    }
    try {
      val uri: Uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
      val intent =
        Intent(Intent.ACTION_VIEW).apply {
          setDataAndType(uri, "application/vnd.android.package-archive")
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
      context.startActivity(intent)
      val result = JSObject()
      result.put("started", true)
      call.resolve(result)
    } catch (error: Exception) {
      Log.w(TAG, "拉起安装器失败：" + error.message)
      call.reject("INSTALL_FAILED", error)
    }
  }

  private fun openConnection(url: String): HttpURLConnection {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = CONNECT_TIMEOUT_MS
    connection.readTimeout = READ_TIMEOUT_MS
    connection.instanceFollowRedirects = false
    connection.setRequestProperty("User-Agent", "SPlayer-CN-Android")
    connection.connect()
    return connection
  }

  private fun resolveOnMain(call: PluginCall, payload: JSObject) {
    activity?.runOnUiThread { call.resolve(payload) } ?: call.resolve(payload)
  }

  private fun rejectOnMain(call: PluginCall, code: String, error: Exception? = null) {
    val task = { if (error != null) call.reject(code, error) else call.reject(code) }
    activity?.runOnUiThread { task() } ?: task()
  }

  companion object {
    private const val TAG = "SPlayerUpdate"
    private const val UPDATES_DIR = "updates"
    private const val BUFFER_SIZE = 64 * 1024
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 30_000
  }
}
