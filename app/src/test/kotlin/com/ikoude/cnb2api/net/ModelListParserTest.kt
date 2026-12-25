package com.ikoude.cnb2api.net

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelListParserTest {
    @Test
    fun parsesOpenAiStyleDataAndDedupes() {
        val text = """{"object":"list","data":[{"id":"m1"},{"id":" m2 "},{"id":""},{"id":"m1"},{"name":"by-name"}]}"""
        assertEquals(listOf("m1", "m2", "by-name"), ModelListParser.parse(text))
    }

    @Test
    fun acceptsTopLevelArrayOfStrings() {
        assertEquals(listOf("a", "b"), ModelListParser.parse("""["a"," b ","a"]"""))
    }

    @Test
    fun emptyDataGivesEmptyList() {
        assertEquals(emptyList<String>(), ModelListParser.parse("""{"object":"list","data":[]}"""))
        assertEquals(emptyList<String>(), ModelListParser.parse("""{"object":"list"}"""))
    }
}
