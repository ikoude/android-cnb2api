package com.ikoude.cnb2api.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val version: String,
    val title: String,
    val htmlUrl: String,
    val apkUrl: String?,
    val apkSize: Long = 0L,
    val notes: String = "",
)

/** 从 GitHub Releases 检查 Android 客户端新版本，并下载 release APK。 */
object UpdateChecker {
    private const val LATEST_URL = "https://api.github.com/repos/ikoude/android-cnb2api/releases/latest"
    private val client = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .build()

    fun normalize(v: String): String = v.trim().trimStart('v', 'V').substringBefore('-')

    fun isNewer(latest: String, current: String): Boolean {
        val a = normalize(latest).split('.').map { it.toIntOrNull() ?: 0 }
        val b = normalize(current).split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    suspend fun fetchLatest(): UpdateInfo = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(LATEST_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "cnb2api-android")
            .build()
        client.newCall(req).execute().use { res ->
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw IllegalStateException("HTTP ${res.code}")
            val j = JSONObject(text)
            var apkUrl: String? = null
            var apkSize = 0L
            val assets = j.optJSONArray("assets") ?: org.json.JSONArray()
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = asset.optString("browser_download_url").ifBlank { null }
                    apkSize = asset.optLong("size", 0L)
                    break
                }
            }
            UpdateInfo(
                version = normalize(j.optString("tag_name")),
                title = j.optString("name"),
                htmlUrl = j.optString("html_url"),
                apkUrl = apkUrl,
                apkSize = apkSize,
                notes = j.optString("body", "").take(600),
            )
        }
    }

    suspend fun download(apkUrl: String, dest: File, onProgress: (Int) -> Unit = {}) =
        withContext(Dispatchers.IO) {
            val req = Request.Builder().url(apkUrl).header("User-Agent", "cnb2api-android").build()
            client.newCall(req).execute().use { res ->
                val body = res.body ?: throw IllegalStateException("空响应")
                if (!res.isSuccessful) throw IllegalStateException("HTTP ${res.code}")
                dest.parentFile?.mkdirs()
                val tmp = File(dest.parentFile, dest.name + ".part")
                val total = body.contentLength().takeIf { it > 0 } ?: -1L
                body.byteStream().use { input ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var sum = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); sum += n
                            if (total > 0) onProgress((sum * 100 / total).toInt().coerceIn(0, 100))
                        }
                    }
                }
                tmp.renameTo(dest)
            }
        }
}
