package com.boxiaolanya2008.douyin.xposed

import android.net.NetworkCapabilities
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong

/**
 * 隐藏 VPN / 代理 / 抓包状态，避免抖音检测到抓包环境后阻断网络。
 *
 * 常见检测手段及对应隐藏（全部调用方生效，不设调用栈白名单）：
 * 1. `NetworkCapabilities.hasTransport(TRANSPORT_VPN)` → false；
 * 2. `NetworkCapabilities.getTransportTypes()` 过滤掉 TRANSPORT_VPN；
 * 3. `NetworkCapabilities.getTransportInfo()` 遇到 `VpnTransportInfo` → null；
 * 4. `ConnectivityManager.getDefaultProxy()` → null；`android.net.Proxy.getDefaultHost/getDefaultPort` → null/-1；
 * 5. `java.net.NetworkInterface`：`getNetworkInterfaces()` 过滤 tun/ppp/wg/ipsec 等前缀的 VPN 网卡，
 *    `getByName(name)` 对 VPN 网卡名返回 null，绕过扫描 `tun0` / `ppp0` 的检测；
 * 6. `System.getProperty("http.proxyHost"...)` 不再篡改（会破坏 OkHttp/WebView 真实联网导致白屏）。
 *
 * 受 [HotConfig] 热加载开关 hideVpn 控制，仅影响抖音进程内视图。
 */
object VpnHideHook {
    private const val TAG = "hide_vpn"
    private const val TRANSPORT_VPN = NetworkCapabilities.TRANSPORT_VPN // 4
    private val VPN_IFACE_PREFIXES = listOf("tun", "ppp", "wg", "ipsec", "tap")

    private fun isVpnIfaceName(name: String?): Boolean {
        if (name.isNullOrEmpty()) return false
        val lower = name.lowercase()
        // tunl0 是内核默认 IPIP 隧道接口，不代表 VPN，保留避免误伤
        if (lower == "tunl0") return false
        return VPN_IFACE_PREFIXES.any { lower.startsWith(it) }
    }

    fun install(classLoader: ClassLoader) {
        hookNetworkCapabilities(classLoader)
        hookDefaultProxy(classLoader)
        hookNetworkInterfaces()
    }

    private fun hookNetworkCapabilities(classLoader: ClassLoader) {
        try {
            val nc = XposedHelpers.findClass("android.net.NetworkCapabilities", classLoader)
            val lastLog = AtomicLong(0)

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

            XposedBridge.hookAllMethods(nc, "getTransportTypes", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().hideVpn) return
                    val arr = param.result as? IntArray ?: return
                    if (arr.none { it == TRANSPORT_VPN }) return
                    param.result = arr.filter { it != TRANSPORT_VPN }.toIntArray()
                    logOnce(lastLog, "getTransportTypes filtered VPN")
                }
            })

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
        runCatching {
            val cm = XposedHelpers.findClass("android.net.ConnectivityManager", classLoader)
            XposedBridge.hookAllMethods(cm, "getDefaultProxy", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().hideVpn) return
                    param.result = null
                    logOnce(lastLog, "getDefaultProxy -> null")
                }
            })
            HookLog.i("$TAG: hook installed on ConnectivityManager.getDefaultProxy")
        }.onFailure { HookLog.e("$TAG: getDefaultProxy hook failed (non-fatal)", it) }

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

    /** 隐藏 tun0/ppp0 等 VPN 网卡，绕过网卡枚举检测。 */
    private fun hookNetworkInterfaces() {
        val lastLog = AtomicLong(0)
        runCatching {
            XposedBridge.hookAllMethods(NetworkInterface::class.java, "getNetworkInterfaces", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().hideVpn) return
                    val en = param.result as? java.util.Enumeration<*> ?: return
                    val kept = ArrayList<NetworkInterface>()
                    var removed = false
                    while (en.hasMoreElements()) {
                        val ni = en.nextElement() as? NetworkInterface ?: continue
                        val n = runCatching { ni.name }.getOrNull()
                        if (isVpnIfaceName(n)) {
                            removed = true
                        } else {
                            kept.add(ni)
                        }
                    }
                    if (removed) {
                        param.result = Collections.enumeration(kept)
                        logOnce(lastLog, "filtered VPN interfaces from getNetworkInterfaces")
                    }
                }
            })
            XposedBridge.hookAllMethods(NetworkInterface::class.java, "getByName", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().hideVpn) return
                    val name = param.args.firstOrNull() as? String ?: return
                    if (isVpnIfaceName(name)) {
                        param.result = null
                        logOnce(lastLog, "getByName($name)=null")
                    }
                }
            })
            HookLog.i("$TAG: hooks installed on NetworkInterface.{getNetworkInterfaces,getByName}")
        }.onFailure { HookLog.e("$TAG: NetworkInterface hook failed (non-fatal)", it) }
    }

    private fun logOnce(lastLog: AtomicLong, msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastLog.get() > 1500) {
            lastLog.set(now)
            HookLog.i("$TAG: $msg")
        }
    }
}
