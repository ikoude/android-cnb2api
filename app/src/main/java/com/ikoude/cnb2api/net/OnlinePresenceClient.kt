package com.ikoude.cnb2api.net

import kotlinx.coroutines.Dispatchers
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

    fun configCandidates(): List<String> = CONFIG_URLS

    fun isValidServiceUrl(url: String): Boolean {
        val u = url.trim().toHttpUrlOrNull() ?: return false
        return (u.scheme == "http" || u.scheme == "https") && u.host.isNotBlank()
    }

    /** 读仓库 online-config.json；GitHub raw 不可达时自动走国内镜像/CDN。 */
    suspend fun fetchDefaultServiceUrl(): String? = withContext(Dispatchers.IO) {
        for (u in CONFIG_URLS) {
            try {
                val req = Request.Builder().url(u).header("User-Agent", "cnb2api-android").build()
                client.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use
                    val j = JSONObject(res.body?.string().orEmpty())
                    val v = j.optString("onlineCounterUrl").ifBlank { j.optString("url") }.trim().trimEnd('/')
                    if (isValidServiceUrl(v)) return@withContext v
                }
            } catch (_: Exception) { }
        }
        null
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
            client.newCall(post).execute().use { if (!it.isSuccessful) return@withContext null }
            val get = Request.Builder().url("$base/count")
                .header("User-Agent", "cnb2api-android").build()
            client.newCall(get).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                val n = JSONObject(res.body?.string().orEmpty()).optInt("online", -1)
                n.takeIf { it >= 0 }
            }
        } catch (e: Exception) { null }
    }
}
