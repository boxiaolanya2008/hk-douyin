package com.boxiaolanya2008.douyin.xposed

import android.net.NetworkCapabilities
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.util.concurrent.atomic.AtomicLong

/**
 * 隐藏 VPN / 代理状态，避免抖音检测到 VPN 或抓包代理后阻断网络请求。
 *
 * 抖音（及其统计/风控 SDK）常见的 VPN 检测手段：
 * - `NetworkCapabilities.hasTransport(TRANSPORT_VPN)` / `getTransportTypes()` 包含 `TRANSPORT_VPN(4)`；
 * - `NetworkCapabilities.getTransportInfo()` 返回 `VpnTransportInfo`；
 * - `ConnectivityManager.getDefaultProxy()` / 已废弃的 `android.net.Proxy.getDefaultHost()` 获取 HTTP 代理；
 * - `System.getProperty("http.proxyHost")` 等代理系统属性。
 *
 * 本 hook 在开关开启时让上述 API 在抖音进程内表现为“没有 VPN、没有代理”，受 [HotConfig] 热加载控制。
 * 只影响抖音进程自身的视图，不修改系统网络/VPN 服务，也不影响其它 App。
 */
object VpnHideHook {
    private const val TAG = "hide_vpn"
    private const val TRANSPORT_VPN = NetworkCapabilities.TRANSPORT_VPN // 4

    fun install(classLoader: ClassLoader) {
        hookNetworkCapabilities(classLoader)
        hookDefaultProxy(classLoader)
        hookSystemProxyProperties()
    }

    private fun hookNetworkCapabilities(classLoader: ClassLoader) {
        try {
            val nc = XposedHelpers.findClass("android.net.NetworkCapabilities", classLoader)
            val lastLog = AtomicLong(0)

            // hasTransport(int)：VPN transport 一律返回 false
            XposedBridge.hookAllMethods(nc, "hasTransport", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().hideVpn) return
                    val t = param.args.firstOrNull() as? Int ?: return
                    if (t == TRANSPORT_VPN) {
                        param.result = false
                        logOnce(lastLog, "hasTransport(VPN)=false")
                    }
                }
            })

            // hasCapability(int)：部分版本用 NET_CAPABILITY_NOT_VPN 判断，保持原样；
            // 这里不处理其它 capability，避免误伤。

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

            // getTransportInfo()：隐藏 VpnTransportInfo
            XposedBridge.hookAllMethods(nc, "getTransportInfo", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().hideVpn) return
                    val info = param.result ?: return
                    val name = info.javaClass.name
                    if (name.contains("Vpn", ignoreCase = true)) {
                        param.result = null
                        logOnce(lastLog, "getTransportInfo hid $name")
                    }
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
                        if (HotConfig.current().hideVpn) param.result = null
                    }
                })
                XposedBridge.hookAllMethods(proxy, "getDefaultPort", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (HotConfig.current().hideVpn) param.result = -1
                    }
                })
                HookLog.i("$TAG: hook installed on android.net.Proxy.{getDefaultHost,getDefaultPort}")
            }
        }.onFailure { HookLog.e("$TAG: android.net.Proxy hook failed (non-fatal)", it) }
    }

    private val PROXY_PROPS = setOf(
        "http.proxyHost", "http.proxyPort", "https.proxyHost", "https.proxyPort",
        "http.nonProxyHosts", "socksProxyHost", "socksProxyPort",
    )

    private fun hookSystemProxyProperties() {
        runCatching {
            XposedBridge.hookAllMethods(System::class.java, "getProperty", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().hideVpn) return
                    val key = param.args.firstOrNull() as? String ?: return
                    if (key in PROXY_PROPS) param.result = null
                }
            })
            HookLog.i("$TAG: hook installed on System.getProperty (proxy props)")
        }.onFailure { HookLog.e("$TAG: System.getProperty hook failed (non-fatal)", it) }
    }

    private fun logOnce(lastLog: AtomicLong, msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastLog.get() > 1500) {
            lastLog.set(now)
            HookLog.i("$TAG: $msg")
        }
    }
}
