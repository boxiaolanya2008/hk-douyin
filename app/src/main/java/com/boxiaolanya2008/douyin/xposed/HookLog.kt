package com.boxiaolanya2008.douyin.xposed

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import com.boxiaolanya2008.douyin.config.ConfigProvider
import com.boxiaolanya2008.douyin.config.ModuleConfig
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.util.concurrent.Executors

/**
 * 统一日志出口：
 * 1. 写入 logcat（TAG=HkDouyin）与 LSPosed 日志（XposedBridge.log）；
 * 2. 在抖音进程内时，异步把日志推送到模块 App 的 [ConfigProvider]（`pushLog`），
 *    由 LogStore 缓存并在“日志”界面实时展示。
 *
 * 推送使用独立后台线程 + 丢弃式队列，失败静默，绝不影响抖音主线程。
 */
object HookLog {
    const val TAG = "HkDouyin"
    private const val PREFIX = "[HkDouyin] "
    private const val TARGET_PACKAGE = "com.ss.android.ugc.aweme"

    private val pushExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "hk-log-push").apply { isDaemon = true }
    }

    @Volatile
    private var cachedContext: Context? = null

    fun i(msg: String) {
        Log.i(TAG, msg)
        XposedBridge.log(PREFIX + msg)
        pushToUi("I", msg)
    }

    fun e(msg: String, t: Throwable? = null) {
        Log.e(TAG, msg, t)
        XposedBridge.log(PREFIX + msg + (t?.let { " : " + Log.getStackTraceString(it) } ?: ""))
        pushToUi("E", msg + (t?.let { " : " + it.javaClass.simpleName + ": " + it.message } ?: ""))
    }

    private fun pushToUi(level: String, msg: String) {
        val line = "[$level] $msg"
        pushExecutor.execute {
            try {
                var ctx = cachedContext
                if (ctx == null) {
                    ctx = runCatching {
                        XposedHelpers.callStaticMethod(
                            XposedHelpers.findClass("android.app.ActivityThread", null),
                            "currentApplication"
                        ) as? Context
                    }.getOrNull()
                    if (ctx != null && ctx.packageName == TARGET_PACKAGE) {
                        cachedContext = ctx
                    } else {
                        ctx = null
                    }
                }
                val app = ctx ?: return@execute
                val extras = Bundle().apply { putString(ConfigProvider.EXTRA_LOG_LINE, line) }
                app.contentResolver.call(
                    Uri.parse("content://${ModuleConfig.AUTHORITY}"),
                    ConfigProvider.METHOD_PUSH_LOG,
                    null,
                    extras,
                )
            } catch (_: Throwable) {
                // 模块未安装 / Provider 不可用时静默忽略
            }
        }
    }
}
