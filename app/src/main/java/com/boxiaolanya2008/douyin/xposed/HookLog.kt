package com.boxiaolanya2008.douyin.xposed

import android.util.Log
import de.robv.android.xposed.XposedBridge

/**
 * 统一日志出口：同时写入 LSPosed 日志（XposedBridge.log）与 logcat（TAG=HkDouyin），
 * 方便在设备上用 `adb logcat -s HkDouyin` 验证 hook 是否生效。
 */
object HookLog {
    const val TAG = "HkDouyin"
    private const val PREFIX = "[HkDouyin] "

    fun i(msg: String) {
        Log.i(TAG, msg)
        XposedBridge.log(PREFIX + msg)
    }

    fun e(msg: String, t: Throwable? = null) {
        Log.e(TAG, msg, t)
        XposedBridge.log(PREFIX + msg + (t?.let { " : " + Log.getStackTraceString(it) } ?: ""))
    }
}
