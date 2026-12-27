package com.ikoude.cnb2api.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** 项目级在线设备数：匿名实例心跳 + 读取中心服务返回的 5 分钟窗口去重数。 */
object OnlinePresenceClient {
    private val jsonType = "application/json; charset=utf-8"
    private val client = OkHttpClient.Builder()
        .callTimeout(10, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .build()

    suspend fun beat(baseUrl: String, instanceId: String, version: String): Int? = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || instanceId.isBlank()) return@withContext null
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

