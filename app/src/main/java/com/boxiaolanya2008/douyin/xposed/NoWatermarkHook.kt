package com.boxiaolanya2008.douyin.xposed

import android.content.Context
import android.os.Bundle
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Field
import java.util.concurrent.atomic.AtomicLong

/**
 * 无水印保存（视频 + 图文）。
 *
 * 视频：抖音 40.7.0 在“保存到相册”时由 `X/0wW4.LJIILLIIL(Aweme, Context, Bundle, Bundle)`
 * 把视频信息塞进 Bundle，其中 `video_play_list` 取自 `Video.v`（download_addr，带水印）。
 * 这里在方法执行后把它替换为播放地址（`Video.d/a/b` = play_addr_h264 / play_addr / play_addr_265，无水印）。
 *
 * 图片：图文作品的图片模型 `com.ss.ugc.aweme.ImageUrlStruct` 同时带有
 * `downloadUrlList`（download_url_list，带水印）与 `watermarkFreeDownloadUrlList`
 * （watermark_free_download_url_list，无水印）。在模型构造完成后用无水印列表覆盖
 * `downloadUrlList`，任何读取下载地址的保存/分享流程都会自动拿到无水印图片。
 *
 * 两个 hook 均通过 [HotConfig] 实时判断开关，支持热加载。
 */
object NoWatermarkHook {
    private const val HELPER_CLASS = "X.0wW4"
    private const val METHOD = "LJIILLIIL"
    private const val BUNDLE_KEY = "video_play_list"
    private const val IMAGE_STRUCT = "com.ss.ugc.aweme.ImageUrlStruct"
    private const val TAG_DONE = "no_watermark"

    fun install(classLoader: ClassLoader) {
        installVideoHook(classLoader)
        installImageHook(classLoader)
        installShareCopyHook(classLoader)
    }

    /**
     * 在 `ShareDependService.LJJLIIIIJ(Aweme)Aweme`（保存流程开始处获取用于下载的 Aweme 副本）返回后，
     * 直接把副本 Video 的下载地址字段（download_addr / new_download_addr / 各种带水印地址）
     * 覆盖为无水印播放地址。这样任何后续读取 download_addr 的保存/下载实现都会拿到干净地址。
     */
    private fun installShareCopyHook(classLoader: ClassLoader) {
        val impls = listOf(
            "com.ss.android.ugc.aweme.share.ShareDependServiceImpl",
            "com.ss.android.ugc.aweme.share.ShareDependServiceDMTImpl",
        )
        for (name in impls) {
            try {
                val clazz = XposedHelpers.findClass(name, classLoader)
                XposedHelpers.findAndHookMethod(
                    clazz,
                    "LJJLIIIIJ",
                    "com.ss.android.ugc.aweme.feed.model.Aweme",
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            if (!HotConfig.current().noWatermark) return
                            try {
                                val aweme = param.result ?: return
                                if (replaceDownloadFields(aweme)) {
                                    HookLog.i("$TAG_DONE: patched download fields on share copy ($name)")
                                }
                            } catch (t: Throwable) {
                                HookLog.e("$TAG_DONE: patch share copy failed", t)
                            }
                        }
                    }
                )
                HookLog.i("$TAG_DONE: share copy hook installed on $name.LJJLIIIIJ")
            } catch (t: Throwable) {
                HookLog.e("$TAG_DONE: share copy hook failed for $name (non-fatal)", t)
            }
        }
    }

    /** 选出第一个带有效 urlList 的播放地址（h264 → play_addr → 265）。 */
    private fun pickPlayAddr(video: Any): Any? {
        for (name in listOf("d", "a", "b")) {
            val addr = readField(video, name) ?: continue
            val list = readField(addr, "urlList") as? List<*> ?: continue
            if (list.any { it is String && it.startsWith("http") }) return addr
        }
        return null
    }

    /** 用无水印播放地址覆盖 Video 的下载地址字段；返回是否发生替换。 */
    private fun replaceDownloadFields(aweme: Any): Boolean {
        val video = readField(aweme, "video") ?: return false
        val play = pickPlayAddr(video) ?: return false
        var changed = false
        for (name in listOf("v", "z", "A", "B", "D")) {
            changed = writeField(video, name, play) || changed
        }
        writeField(video, "w", false) // has_watermark = false
        return changed
    }

    private fun installVideoHook(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClass(HELPER_CLASS, classLoader)
            XposedHelpers.findAndHookMethod(
                clazz,
                METHOD,
                "com.ss.android.ugc.aweme.feed.model.Aweme",
                Context::class.java,
                Bundle::class.java,
                Bundle::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!HotConfig.current().noWatermark) return
                        try {
                            val aweme = param.args[0] ?: return
                            val outBundle = param.args[2] as? Bundle ?: return
                            val original = outBundle.getStringArrayList(BUNDLE_KEY)
                            val clean = extractPlayUrls(aweme)
                            if (clean.isEmpty()) {
                                HookLog.i("$TAG_DONE: no play url found, keep original=${original?.size ?: 0}")
                                return
                            }
                            outBundle.putStringArrayList(BUNDLE_KEY, ArrayList(clean))
                            outBundle.remove("has_watermark")
                            replaceDownloadFields(aweme)
                            HookLog.i(
                                "$TAG_DONE: replaced $BUNDLE_KEY original=${original?.size ?: 0} -> clean=${clean.size} " +
                                    "first=${clean.first().take(90)}"
                            )
                        } catch (t: Throwable) {
                            HookLog.e("$TAG_DONE: video hook failed", t)
                        }
                    }
                }
            )
            HookLog.i("$TAG_DONE: video hook installed on $HELPER_CLASS.$METHOD")
        } catch (t: Throwable) {
            HookLog.e("$TAG_DONE: video hook install failed", t)
        }
    }

    private fun installImageHook(classLoader: ClassLoader) {
        try {
            val clazz = XposedHelpers.findClass(IMAGE_STRUCT, classLoader)
            val lastLog = AtomicLong(0)
            XposedBridge.hookAllConstructors(clazz, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!HotConfig.current().noWatermark) return
                    try {
                        val obj = param.thisObject ?: return
                        val free = (readField(obj, "watermarkFreeDownloadUrlList") as? List<*>)
                            ?.filterIsInstance<String>()
                            ?.filter { it.startsWith("http") }
                            ?: return
                        if (free.isEmpty()) return
                        val old = readField(obj, "downloadUrlList") as? List<*>
                        if (writeField(obj, "downloadUrlList", ArrayList(free))) {
                            val now = System.currentTimeMillis()
                            if (now - lastLog.get() > 1000) {
                                lastLog.set(now)
                                HookLog.i(
                                    "$TAG_DONE: image downloadUrlList replaced old=${old?.size ?: 0} -> free=${free.size}"
                                )
                            }
                        }
                    } catch (_: Throwable) {
                        // 构造阶段字段可能尚未赋值，忽略即可。
                    }
                }
            })
            HookLog.i("$TAG_DONE: image hook installed on $IMAGE_STRUCT.<init>")
        } catch (t: Throwable) {
            HookLog.e("$TAG_DONE: image hook install failed", t)
        }
    }

    /**
     * 从 Aweme.video 提取播放地址列表（无水印）。
     *
     * Video 字段（40.7.0，混淆后单字母，原始 JSON 字段见 SerializedName）：
     * - d = play_addr_h264（兼容性最好，优先）
     * - a = play_addr
     * - b = play_addr_265（部分设备/下载器不支持 H.265，放最后）
     */
    private fun extractPlayUrls(aweme: Any): List<String> {
        val video = readField(aweme, "video") ?: return emptyList()
        val result = LinkedHashSet<String>()
        for (name in listOf("d", "a", "b")) {
            val addr = readField(video, name) ?: continue
            val list = readField(addr, "urlList") as? List<*> ?: continue
            for (u in list) {
                if (u is String && u.startsWith("http")) result.add(u)
            }
        }
        return result.toList()
    }

    private val fieldCache = java.util.concurrent.ConcurrentHashMap<String, Field>()

    /** 沿类继承链查找字段（混淆后字段名在不同版本可能落在子类或父类上），结果缓存避免热路径反复反射查找。 */
    private fun findField(target: Any, name: String): Field? {
        val cls = target.javaClass
        val key = cls.name + "#" + name
        fieldCache[key]?.let { return it }
        var c: Class<*>? = cls
        while (c != null) {
            try {
                val f = c.getDeclaredField(name)
                f.isAccessible = true
                if (fieldCache.size < 256) fieldCache[key] = f
                return f
            } catch (_: NoSuchFieldException) {
                c = c.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun readField(target: Any, name: String): Any? = try {
        findField(target, name)?.get(target)
    } catch (_: Throwable) {
        null
    }

    private fun writeField(target: Any, name: String, value: Any): Boolean = try {
        val f = findField(target, name) ?: return false
        f.set(target, value)
        true
    } catch (_: Throwable) {
        false
    }
}
