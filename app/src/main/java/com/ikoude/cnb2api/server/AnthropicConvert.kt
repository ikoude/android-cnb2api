package com.ikoude.cnb2api.server

import org.json.JSONArray
import org.json.JSONObject

/**
 * Anthropic Messages API ↔ OpenAI Chat Completions 的纯数据转换。
 * 单独抽出来便于单元测试，不依赖 Android / NanoHTTPD。
 */
internal object AnthropicConvert {

    /** Anthropic 请求 JSON → OpenAI Chat Completions 请求 JSON。 */
    fun toOpenAI(req: JSONObject, fallbackModel: String): JSONObject {
        val requested = req.optString("model", "")
        // Claude 系列模型名上游不认识，映射为设置页配置的模型；其它名字原样透传。
        val model = if (requested.startsWith("claude-", true) || requested.isBlank()) fallbackModel else requested
        val openai = JSONObject().put("model", model)

        val messages = JSONArray()
        val system = systemText(req.opt("system"))
        if (system.isNotBlank()) messages.put(JSONObject().put("role", "system").put("content", system))
        req.optJSONArray("messages")?.let { arr ->
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val role = m.optString("role").ifBlank { "user" }
                messages.put(JSONObject().put("role", role).put("content", contentToOpenAI(m.opt("content"))))
            }
        }
        openai.put("messages", messages)
        req.optInt("max_tokens", 0).takeIf { it > 0 }?.let { openai.put("max_tokens", it) }
        if (req.has("temperature")) openai.put("temperature", req.optDouble("temperature"))
        if (req.has("top_p")) openai.put("top_p", req.optDouble("top_p"))
        req.optJSONArray("stop_sequences")?.let { if (it.length() > 0) openai.put("stop", it) }
        if (req.optBoolean("stream", false)) openai.put("stream", true)
        return openai
    }

    /** system 字段可以是字符串，也可以是文本块数组。 */
    fun systemText(value: Any?): String = when (value) {
        is String -> value
        is JSONArray -> buildString {
            for (i in 0 until value.length()) {
                val o = value.optJSONObject(i) ?: continue
                val t = o.optString("text")
                if (t.isNotBlank()) {
                    if (isNotEmpty()) append('\n')
                    append(t)
                }
            }
        }
        else -> ""
    }

    /** Anthropic content（字符串或 block 数组）→ OpenAI content（字符串或 part 数组）。 */
    fun contentToOpenAI(value: Any?): Any {
        if (value is String) return value
        if (value !is JSONArray) return ""
        val parts = JSONArray()
        val texts = StringBuilder()
        for (i in 0 until value.length()) {
            val block = value.optJSONObject(i) ?: continue
            when (block.optString("type")) {
                "text" -> {
                    val t = block.optString("text")
                    if (t.isNotBlank()) {
                        if (texts.isNotEmpty()) texts.append('\n')
                        texts.append(t)
                    }
                }
                "image" -> {
                    val src = block.optJSONObject("source")
                    val url = when (src?.optString("type")) {
                        "base64" -> "data:${src.optString("media_type", "image/png")};base64,${src.optString("data", "")}"
                        "url" -> src.optString("url", "")
                        else -> ""
                    }
                    if (url.isNotBlank()) {
                        parts.put(JSONObject().put("type", "image_url")
                            .put("image_url", JSONObject().put("url", url)))
                    }
                }
                "tool_use" -> {
                    if (texts.isNotEmpty()) texts.append('\n')
                    texts.append("[tool_use ${block.optString("name")}]")
                }
                "tool_result" -> {
                    if (texts.isNotEmpty()) texts.append('\n')
                    texts.append("[tool_result]")
                }
            }
        }
        if (texts.isNotEmpty()) parts.put(JSONObject().put("type", "text").put("text", texts.toString()))
        if (parts.length() == 1 && parts.optJSONObject(0)?.optString("type") == "text") {
            return parts.optJSONObject(0)?.optString("text") ?: ""
        }
        return parts
    }

    /** OpenAI ChatCompletion JSON → Anthropic Message JSON。 */
    fun toAnthropic(text: String, model: String): JSONObject {
        val o = runCatching { JSONObject(text) }.getOrNull()
        val choice = o?.optJSONArray("choices")?.optJSONObject(0)
        val content = when (val c = choice?.optJSONObject("message")?.opt("content")) {
            is String -> c
            is JSONArray -> buildString {
                for (i in 0 until c.length()) {
                    val part = c.optJSONObject(i) ?: continue
                    val t = part.optString("text")
                    if (t.isNotBlank()) append(t)
                }
            }
            else -> ""
        }
        val usage = o?.optJSONObject("usage")
        val inputTokens = usage?.optInt("prompt_tokens", 0) ?: 0
        val outputTokens = usage?.optInt("completion_tokens", 0) ?: 0
        val finish = choice?.optString("finish_reason").orEmpty()
        val stopReason = if (finish == "length") "max_tokens" else if (finish.isBlank()) null else "end_turn"
        return JSONObject()
            .put("id", "msg_" + (o?.optString("id", "").orEmpty()))
            .put("type", "message")
            .put("role", "assistant")
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", content)))
            .put("model", model)
            .put("stop_reason", stopReason ?: JSONObject.NULL)
            .put("stop_sequence", JSONObject.NULL)
            .put("usage", JSONObject().put("input_tokens", inputTokens).put("output_tokens", outputTokens))
    }
}
