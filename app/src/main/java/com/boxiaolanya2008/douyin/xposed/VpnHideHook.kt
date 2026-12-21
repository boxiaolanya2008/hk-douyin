package com.boxiaolanya2008.douyin.xposed

import android.net.NetworkCapabilities
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.util.concurrent.atomic.AtomicLong

/**
 * 隐藏 VPN / 代理状态，避免抖音检测到 VPN 或抓包代理后阻断网络请求。
 *
 * 第一版直接改 `getTransportInfo() -> null`、`System.getProperty(proxy...)`、`getDefaultProxy() -> null`，
 * 导致找回账号等页面白屏：抖音自己的网络栈（TTNet/Cronet/WebView/OkHttp）内部也会调用这些 API，
 * 返回 null 破坏了它们的网络初始化/代理逻辑。
 *
 * 修复后的策略：
 * 1. `NetworkCapabilities.hasTransport(TRANSPORT_VPN)` → false（不影响其它 transport）；
 * 2. `NetworkCapabilities.getTransportTypes()` 过滤掉 VPN 值；
 * 3. `NetworkCapabilities.getTransportInfo()`：仅当调用方不是网络栈内部类（Chromium/Cronet/TTNet/OkHttp/
 *    WebView/系统网络框架）时才把 VpnTransportInfo 伪装成 null，网络栈内部原样返回，避免 NPE/白屏；
 * 4. 代理检测：只 hook `ConnectivityManager.getDefaultProxy()` 和废弃的 `android.net.Proxy.getDefaultHost/
 *    getDefaultPort()`（正常无代理时本来就返回 null/-1，对网络栈安全）；不再篡改 `System.getProperty`，
 *    因为 OkHttp/WebView 的 ProxySelector 依赖它会破坏真实网络连接。
 *
 * 受 [HotConfig] 热加载开关 hideVpn 控制，只影响抖音进程内视图。
 */
object VpnHideHook {
    private const val TAG = "hide_vpn"
    private const val TRANSPORT_VPN = NetworkCapabilities.TRANSPORT_VPN // 4

    /** 这些包名属于网络栈内部，给它们返回伪造值可能破坏连接/导致白屏，直接放行原始结果。 */
    private val NETWORK_STACK_PACKAGES = listOf(
        "org.chromium",
        "com.ttnet",
        "com.ttnet.org.chromium",
        "okhttp3",
        "com.android.okhttp",
        "com.android.org.conscrypt",
        "com.android.internal",
        "android.net.",
        "android.webkit",
        "com.bytedance.frameworks.baselib.network",
        "com.bytedance.frameworks.baselib.netx",
        "com.bytedance.retrofit2",
    )

    private fun isNetworkStackCaller(): Boolean {
        val stack = runCatching { Thread.currentThread().stackTrace }.getOrNull() ?: return false
        // 跳过前几帧（栈顶是 Xposed 与当前方法），只看调用链前 16 帧
        val limit = minOf(stack.size, 18)
        for (i in 0 until limit) {
            val cn = stack[i].className ?: continue
            for (pkg in NETWORK_STACK_PACKAGES) {
                if (cn.startsWith(pkg)) return true
            }
        }
        return false
    }

    fun install(classLoader: ClassLoader) {
        hookNetworkCapabilities(classLoader)
        hookDefaultProxy(classLoader)
    }

    private fun hookNetworkCapabilities(classLoader: ClassLoader) {
        try {
            val nc = XposedHelpers.findClass("android.net.NetworkCapabilities", classLoader)
            val lastLog = AtomicLong(0)

            // hasTransport(int)：VPN transport 一律返回 false（仅在非网络栈内部调用时）
            XposedBridge.hookAllMethods(nc, "hasTransport", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().hideVpn) return
                    val t = param.args.firstOrNull() as? Int ?: return
                    if (t != TRANSPORT_VPN) return
                    if (isNetworkStackCaller()) return
                    param.result = false
                    logOnce(lastLog, "hasTransport(VPN)=false")
                }
            })

            // getTransportTypes()：过滤掉 TRANSPORT_VPN
            XposedBridge.hookAllMethods(nc, "getTransportTypes", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().hideVpn) return
                    val arr = param.result as? IntArray ?: return
                    if (arr.none { it == TRANSPORT_VPN }) return
                    param.result = arr.filter { it != TRANSPORT_VPN }.toIntArray()
                    logOnce(lastLog, "getTransportTypes filtered VPN")
                }
            })

            // getTransportInfo()：仅对非网络栈调用方隐藏 VpnTransportInfo，网络栈内部保留原值防止 NPE
            XposedBridge.hookAllMethods(nc, "getTransportInfo", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().hideVpn) return
                    val info = param.result ?: return
                    val name = info.javaClass.name
                    if (!name.contains("Vpn", ignoreCase = true)) return
                    if (isNetworkStackCaller()) return
                    param.result = null
                    logOnce(lastLog, "getTransportInfo hid $name")
                }
            })

            HookLog.i("$TAG: hooks installed on NetworkCapabilities.{hasTransport,getTransportTypes,getTransportInfo}")
        } catch (t: Throwable) {
            HookLog.e("$TAG: NetworkCapabilities hook failed", t)
        }
    }

    private fun hookDefaultProxy(classLoader: ClassLoader) {
        val lastLog = AtomicLong(0)
        // ConnectivityManager.getDefaultProxy()
        runCatching {
            val cm = XposedHelpers.findClass("android.net.ConnectivityManager", classLoader)
            XposedBridge.hookAllMethods(cm, "getDefaultProxy", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().hideVpn) return
                    if (isNetworkStackCaller()) return
                    if (param.result != null) {
                        logOnce(lastLog, "getDefaultProxy -> null")
                    }
                    param.result = null
                }
            })
            HookLog.i("$TAG: hook installed on ConnectivityManager.getDefaultProxy")
        }.onFailure { HookLog.e("$TAG: getDefaultProxy hook failed (non-fatal)", it) }

        // android.net.Proxy.getDefaultHost() / getDefaultPort()
        runCatching {
            val proxy = XposedHelpers.findClassIfExists("android.net.Proxy", classLoader)
            if (proxy != null) {
                XposedBridge.hookAllMethods(proxy, "getDefaultHost", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().hideVpn) return
                        if (isNetworkStackCaller()) return
                        param.result = null
                    }
                })
                XposedBridge.hookAllMethods(proxy, "getDefaultPort", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().hideVpn) return
                        if (isNetworkStackCaller()) return
                        param.result = -1
                    }
                })
                HookLog.i("$TAG: hook installed on android.net.Proxy.{getDefaultHost,getDefaultPort}")
            }
        }.onFailure { HookLog.e("$TAG: android.net.Proxy hook failed (non-fatal)", it) }
    }

    private fun logOnce(lastLog: AtomicLong, msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastLog.get() > 1500) {
            lastLog.set(now)
            HookLog.i("$TAG: $msg")
        }
    }
}
