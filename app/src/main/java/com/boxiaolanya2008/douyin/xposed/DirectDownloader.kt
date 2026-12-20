package com.boxiaolanya2008.douyin.xposed

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import java.io.File
import java.lang.reflect.Field
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong

/**
 * 受限作品（作者关闭下载 / 蓝V / 企业号 / 知名人士限制）的兜底下载器。
 *
 * 当 `X.0wSc.execute` 发现该作品原本被禁止下载时，不依赖抖音自己的下载通道，
 * 直接在本进程内用无水印播放地址（`Video.d/a/b` = play_addr_h264/play_addr/play_addr_265）
 * 或图文的 `watermark_free_download_url_list / url_list` 从 CDN 拉取文件，
 * 通过 MediaStore 写入相册（Movies/hkDouyin、Pictures/hkDouyin），并 Toast 提示。
 */
object DirectDownloader {
    private const val TAG = "direct_download"
    private const val UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000

    /** 在后台线程发起下载；成功接管返回 true。 */
    fun start(context: Context, aweme: Any): Boolean {
        val videos = videoUrls(aweme)
        val images = if (videos.isEmpty()) imageUrls(aweme) else emptyList()
        if (videos.isEmpty() && images.isEmpty()) return false
        val appCtx = context.applicationContext ?: context
        val main = Handler(Looper.getMainLooper())

        Thread {
            try {
                if (videos.isNotEmpty()) {
                    val ok = downloadVideo(appCtx, videos)
                    toast(main, appCtx, if (ok) "已保存到相册（无水印）" else "保存失败：下载出错")
                    HookLog.i("$TAG: video result=$ok urls=${videos.size}")
                } else {
                    val saved = downloadImages(appCtx, images)
                    toast(
                        main, appCtx,
                        if (saved > 0) "已保存 $saved 张图片到相册（无水印）" else "保存失败：下载出错"
                    )
                    HookLog.i("$TAG: image result=$saved/${images.size}")
                }
            } catch (t: Throwable) {
                HookLog.e("$TAG: direct download failed", t)
                toast(main, appCtx, "保存失败：${t.javaClass.simpleName}")
            }
        }.start()
        return true
    }

    private fun toast(main: Handler, ctx: Context, text: String) {
        main.post {
            try {
                Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()
            } catch (_: Throwable) {
            }
        }
    }

    private fun downloadVideo(ctx: Context, urls: List<String>): Boolean {
        val resolver = ctx.contentResolver
        val collection = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val name = "douyin_${System.currentTimeMillis()}.mp4"
        for (url in urls) {
            var uri: android.net.Uri? = null
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/hkDouyin")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                uri = resolver.insert(collection, values) ?: continue
                val conn = open(url)
                conn.inputStream.use { input ->
                    resolver.openOutputStream(uri!!).use { output ->
                        if (output == null) throw IllegalStateException("openOutputStream null")
                        input.copyTo(output, DEFAULT_BUFFER_SIZE * 4)
                        output.flush()
                    }
                }
                conn.disconnect()
                val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                resolver.update(uri!!, done, null, null)
                HookLog.i("$TAG: saved video to MediaStore: $url".take(180))
                return true
            } catch (t: Throwable) {
                HookLog.e("$TAG: url failed: ${url.take(90)}", t)
                runCatching { if (uri != null) resolver.delete(uri!!, null, null) }
            }
        }
        return false
    }

    private fun downloadImages(ctx: Context, urls: List<String>): Int {
        val resolver = ctx.contentResolver
        val collection = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        var saved = 0
        for ((index, url) in urls.withIndex()) {
            var uri: android.net.Uri? = null
            try {
                val mime = if (url.contains(".png", ignoreCase = true)) "image/png" else "image/jpeg"
                val ext = if (mime == "image/png") "png" else "jpg"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "douyin_${System.currentTimeMillis()}_$index.$ext")
                    put(MediaStore.Images.Media.MIME_TYPE, mime)
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/hkDouyin")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                uri = resolver.insert(collection, values) ?: continue
                val conn = open(url)
                conn.inputStream.use { input ->
                    resolver.openOutputStream(uri!!).use { output ->
                        if (output == null) throw IllegalStateException("openOutputStream null")
                        input.copyTo(output, DEFAULT_BUFFER_SIZE * 4)
                        output.flush()
                    }
                }
                conn.disconnect()
                resolver.update(uri!!, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                saved++
            } catch (t: Throwable) {
                HookLog.e("$TAG: image url failed: ${url.take(90)}", t)
                runCatching { if (uri != null) resolver.delete(uri!!, null, null) }
            }
        }
        return saved
    }

    private fun open(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = READ_TIMEOUT_MS
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept", "*/*")
        conn.connect()
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw IllegalStateException("HTTP $code")
        }
        return conn
    }

    /** 播放地址（无水印）：Video.d (h264) → Video.a (play_addr) → Video.b (265)。 */
    private fun videoUrls(aweme: Any): List<String> {
        val video = readField(aweme, "video") ?: return emptyList()
        val result = LinkedHashSet<String>()
        for (name in listOf("d", "a", "b")) {
            val addr = readField(video, name) ?: continue
            val list = readField(addr, "urlList") as? List<*> ?: continue
            for (u in list) if (u is String && u.startsWith("http")) result.add(u)
        }
        return result.toList()
    }

    /** 图文地址（无水印）：watermarkFreeDownloadUrlList 优先，其次 urlList。 */
    private fun imageUrls(aweme: Any): List<String> {
        val images = readField(aweme, "images") as? List<*> ?: return emptyList()
        val result = ArrayList<String>()
        for (img in images) {
            if (img == null) continue
            val free = (readField(img, "watermarkFreeDownloadUrlList") as? List<*>)
                ?.filterIsInstance<String>()?.filter { it.startsWith("http") }.orEmpty()
            val list = if (free.isNotEmpty()) {
                free
            } else {
                (readField(img, "urlList") as? List<*>)?.filterIsInstance<String>()
                    ?.filter { it.startsWith("http") }.orEmpty()
            }
            if (list.isNotEmpty()) result.add(list.first())
        }
        return result.take(30)
    }

    private fun findField(target: Any, name: String): Field? {
        var c: Class<*>? = target.javaClass
        while (c != null) {
            try {
                val f = c.getDeclaredField(name)
                f.isAccessible = true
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
}
