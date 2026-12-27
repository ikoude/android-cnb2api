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
    /** 实际取到该信息的源：GitHub 或镜像站名。 */
    val source: String = "GitHub",
)

/** 从 GitHub Releases 检查 Android 客户端新版本，并下载 release APK；GitHub 不可达时自动切换国内镜像。 */
object UpdateChecker {
    private const val LATEST_URL = "https://api.github.com/repos/ikoude/android-cnb2api/releases/latest"

    /** 源前缀（空串=GitHub 官方），顺序即回退顺序。 */
    private val SOURCES = listOf(
        "GitHub" to "",
        "gh-proxy" to "https://gh-proxy.com/",
        "gh-proxy.org" to "https://gh-proxy.org/",
        "v6.gh-proxy.org" to "https://v6.gh-proxy.org/",
    )

    private val client = OkHttpClient.Builder()
        .callTimeout(8, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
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

    /** 下载候选地址：原链接优先，其次国内镜像（供测试与排查用）。 */
    fun downloadCandidates(apkUrl: String): List<String> = SOURCES.map { (_, prefix) ->
        if (prefix.isEmpty()) apkUrl else prefix + apkUrl
    }

    private fun apiCandidates(): List<Pair<String, String>> = SOURCES.map { (name, prefix) ->
        name to (if (prefix.isEmpty()) LATEST_URL else prefix + LATEST_URL)
    }

    suspend fun fetchLatest(): UpdateInfo = withContext(Dispatchers.IO) {
        var last: Exception? = null
        for ((source, url) in apiCandidates()) {
            try {
                val req = Request.Builder().url(url)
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
                    return@withContext UpdateInfo(
                        version = normalize(j.optString("tag_name")),
                        title = j.optString("name"),
                        htmlUrl = j.optString("html_url"),
                        apkUrl = apkUrl,
                        apkSize = apkSize,
                        notes = j.optString("body", "").take(600),
                        source = source,
                    )
                }
            } catch (e: Exception) { last = e }
        }
        throw last ?: IllegalStateException("检查更新失败")
    }

    /** 下载 APK；GitHub 原地址失败时依次尝试国内镜像，返回成功来源名。 */
    suspend fun download(apkUrl: String, dest: File, onProgress: (Int) -> Unit = {}): String =
        withContext(Dispatchers.IO) {
            var last: Exception? = null
            val candidates = downloadCandidates(apkUrl)
            for (i in candidates.indices) {
                val candidate = candidates[i]
                val source = SOURCES[i].first
                try {
                    val req = Request.Builder().url(candidate)
                        .header("User-Agent", "cnb2api-android").build()
                    client.newBuilder().callTimeout(60, TimeUnit.SECONDS).build().newCall(req).execute().use { res ->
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
                        if (!tmp.renameTo(dest)) throw IllegalStateException("下载文件写入失败")
                        return@withContext source
                    }
                } catch (e: Exception) { last = e }
            }
            throw last ?: IllegalStateException("下载失败")
        }
}
