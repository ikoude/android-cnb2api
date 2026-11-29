package com.ikoude.cnb2api.server

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnthropicConvertTest {

    @Test
    fun mapsRequestSystemMessagesAndModel() {
        val req = JSONObject(
            """
            {
              "model": "claude-3-5-sonnet",
              "max_tokens": 64,
              "temperature": 0.5,
              "stream": true,
              "system": [{"type":"text","text":"be nice"}],
              "messages": [{"role":"user","content":[{"type":"text","text":"hi"},{"type":"text","text":"there"}]}]
            }
            """.trimIndent(),
        )
        val o = AnthropicConvert.toOpenAI(req, "deepseek-v4.1-flash")
        assertEquals("deepseek-v4.1-flash", o.getString("model"))
        assertEquals(64, o.getInt("max_tokens"))
        assertEquals(0.5, o.getDouble("temperature"), 0.0001)
        assertTrue(o.getBoolean("stream"))
        val msgs = o.getJSONArray("messages")
        assertEquals("system", msgs.getJSONObject(0).getString("role"))
        assertEquals("be nice", msgs.getJSONObject(0).getString("content"))
        assertEquals("user", msgs.getJSONObject(1).getString("role"))
        assertEquals("hi\nthere", msgs.getJSONObject(1).getString("content"))
    }

    @Test
    fun mapsImageBlockToImageUrl() {
        val req = JSONObject(
            """
            {
              "model": "claude-x",
              "messages": [{"role":"user","content":[
                {"type":"image","source":{"type":"base64","media_type":"image/png","data":"AAAA"}},
                {"type":"text","text":"describe"}
              ]}]
            }
            """.trimIndent(),
        )
        val o = AnthropicConvert.toOpenAI(req, "m")
        val content = o.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        var hasImage = false
        var hasText = false
        for (i in 0 until content.length()) {
            val p = content.getJSONObject(i)
            if (p.getString("type") == "image_url") {
                hasImage = true
                assertEquals("data:image/png;base64,AAAA", p.getJSONObject("image_url").getString("url"))
            }
            if (p.getString("type") == "text") {
                hasText = true
                assertEquals("describe", p.getString("text"))
            }
        }
        assertTrue(hasImage)
        assertTrue(hasText)
    }

    @Test
    fun mapsOpenAiResponseToAnthropicMessage() {
        val openai = """
            {"id":"chatcmpl-1","choices":[{"message":{"role":"assistant","content":"hello"},"finish_reason":"length"}],
             "usage":{"prompt_tokens":3,"completion_tokens":5}}
        """.trimIndent()
        val a = AnthropicConvert.toAnthropic(openai, "claude-3")
        assertEquals("message", a.getString("type"))
        assertEquals("assistant", a.getString("role"))
        assertEquals("msg_chatcmpl-1", a.getString("id"))
        assertEquals("hello", a.getJSONArray("content").getJSONObject(0).getString("text"))
        assertEquals("max_tokens", a.getString("stop_reason"))
        assertEquals(3, a.getJSONObject("usage").getInt("input_tokens"))
        assertEquals(5, a.getJSONObject("usage").getInt("output_tokens"))
    }
}
