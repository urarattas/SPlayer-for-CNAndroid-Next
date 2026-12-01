package top.imsyy.splayer_next.android.display

import android.os.Build
import android.view.WindowManager
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin

/**
 * 显示形态插件
 *
 * 负责「全面屏 / 挖孔屏」适配：控制窗口是否延伸到刘海（display cutout）区域。
 * default：系统默认（竖屏时可能留黑边）；shortEdges：延伸到短边（真正全面屏）；never：永不延伸。
 */
@CapacitorPlugin(name = "AppDisplay")
class AppDisplayPlugin : Plugin() {
  /** 设置挖孔（cutout）模式 */
  @PluginMethod
  fun setCutoutMode(call: PluginCall) {
    val mode = call.getString("mode", "default") ?: "default"
    val activity = activity
    if (activity == null) {
      call.reject("ACTIVITY_UNAVAILABLE")
      return
    }
    activity.runOnUiThread {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val value =
          when (mode) {
            "shortEdges" -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            "never" -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            "always" -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
          }
        val attributes = activity.window.attributes
        attributes.layoutInDisplayCutoutMode = value
        activity.window.attributes = attributes
        currentMode = mode
      }
      call.resolve()
    }
  }

  /** 读取当前挖孔模式（诊断/回显用） */
  @PluginMethod
  fun getCutoutMode(call: PluginCall) {
    val result = JSObject()
    result.put("mode", currentMode)
    result.put("supported", Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
    call.resolve(result)
  }

  companion object {
    /** 最近一次设置的模式，仅用于回显 */
    @Volatile
    private var currentMode: String = "default"
  }
}
