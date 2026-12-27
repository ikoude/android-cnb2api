package com.ikoude.cnb2api.net

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** 项目级在线设备数：匿名实例心跳 + 中心服务/默认配置的自动回退。 */
object OnlinePresenceClient {
    private const val CONFIG_PATH = "https://raw.githubusercontent.com/ikoude/android-cnb2api/main/online-config.json"
    private val CONFIG_URLS = listOf(
        CONFIG_PATH,
        "https://github.com/ikoude/android-cnb2api/raw/refs/heads/main/online-config.json",
        "https://gh-proxy.com/$CONFIG_PATH",
        "https://gh-proxy.org/$CONFIG_PATH",
        "https://v6.gh-proxy.org/$CONFIG_PATH",
        "https://cdn.jsdelivr.net/gh/ikoude/android-cnb2api@main/online-config.json",
        "https://fastly.jsdelivr.net/gh/ikoude/android-cnb2api@main/online-config.json",
    )
    private val jsonType = "application/json; charset=utf-8"
    private val client = OkHttpClient.Builder()
        .callTimeout(10, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .build()
    private val configClient = client.newBuilder()
        .callTimeout(4, TimeUnit.SECONDS)
        .connectTimeout(3, TimeUnit.SECONDS)
        .build()
    private val beatClient = client.newBuilder()
        .callTimeout(30, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .build()

    /** 按分钟给配置 URL 加 cache-buster，降低 CDN/代理命中旧缓存的概率。 */
    fun configCandidates(): List<String> {
        val t = System.currentTimeMillis() / 60_000L
        return CONFIG_URLS.map { u -> u + (if ('?' in u) '&' else '?') + "t=$t" }
    }

    fun isValidServiceUrl(url: String): Boolean {
        val u = url.trim().toHttpUrlOrNull() ?: return false
        return (u.scheme == "http" || u.scheme == "https") && u.host.isNotBlank()
    }

    /** 读仓库 online-config.json；GitHub raw 不可达时自动走国内镜像/CDN。并行比对所有源，选 updatedAt 最新的。 */
    suspend fun fetchDefaultServiceUrl(): String? = withContext(Dispatchers.IO) {
        coroutineScope {
            val results = configCandidates().map { u ->
                async {
                    try {
                        val req = Request.Builder().url(u).header("User-Agent", "cnb2api-android").build()
                        configClient.newCall(req).execute().use { res ->
                            if (!res.isSuccessful) { Log.d("OnlinePresence", "config ${res.code} $u"); return@use null }
                            val j = JSONObject(res.body?.string().orEmpty())
                            val v = j.optString("onlineCounterUrl").ifBlank { j.optString("url") }.trim().trimEnd('/')
                            if (isValidServiceUrl(v)) Pair(v, updatedAt(j)) else null
                        }
                    } catch (e: Exception) { Log.d("OnlinePresence", "config fail $u ${e.javaClass.simpleName}"); null }
                }
            }.awaitAll().filterNotNull()
            if (results.isEmpty()) null else {
                val best = results.maxByOrNull { it.second }
                Log.d("OnlinePresence", "config accepted ${best?.first}")
                best?.first
            }
        }
    }

    private fun updatedAt(j: JSONObject): Long {
        val raw = j.opt("updatedAt") ?: return 0L
        return when (raw) {
            is Number -> raw.toLong()
            is String -> raw.toLongOrNull() ?: runCatching { java.time.Instant.parse(raw).toEpochMilli() }.getOrDefault(0L)
            else -> 0L
        }
    }

    suspend fun beat(baseUrl: String, instanceId: String, version: String): Int? = withContext(Dispatchers.IO) {
        if (!isValidServiceUrl(baseUrl) || instanceId.isBlank()) return@withContext null
        val base = baseUrl.trim().trimEnd('/')
        try {
            val body = JSONObject().put("id", instanceId).put("version", version).toString()
                .toRequestBody(jsonType.toMediaType())
            val post = Request.Builder().url("$base/presence")
                .header("User-Agent", "cnb2api-android")
                .post(body).build()
            beatClient.newCall(post).execute().use { res ->
                Log.d("OnlinePresence", "presence ${res.code} $base")
                if (!res.isSuccessful) return@withContext null
            }
            val get = Request.Builder().url("$base/count")
                .header("User-Agent", "cnb2api-android").build()
            beatClient.newCall(get).execute().use { res ->
                Log.d("OnlinePresence", "count ${res.code} $base")
                if (!res.isSuccessful) return@withContext null
                val n = JSONObject(res.body?.string().orEmpty()).optInt("online", -1)
                n.takeIf { it >= 0 }
            }
        } catch (e: Exception) { Log.d("OnlinePresence", "beat fail $base ${e.javaClass.simpleName}"); null }
    }
}
