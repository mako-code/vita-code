package dev.mako.vita.code.composer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PromptTemplateTest {
    @Test fun `only intentional fields are expanded and substitutions are literal`() {
        val template = checkNotNull(PromptTemplate.parse("{{topic}} {{? file }} {{?file}} {{?主题}}"))
        assertEquals(listOf("file", "主题"), template.fields)
        assertEquals("{{topic}} {{?主题}} {{?主题}} $1", template.fill(mapOf("file" to "{{?主题}}", "主题" to "$1")))
    }

    @Test fun `the pattern is one that the regex engine of Android takes too`() {
        // Java reads a bare closing brace as itself. ICU, which Android uses, refuses the whole pattern.
        val pattern = PromptTemplate::class.java.getDeclaredField("question").apply { isAccessible = true }.get(null).toString()
        val outside = pattern.replace(Regex("""\\."""), "").replace(Regex("""\[[^\]]*\]"""), "").replace(Regex("""\{\d+(,\d*)?\}"""), "")
        assertEquals("only escaped braces in $pattern", -1, outside.indexOfAny(charArrayOf('{', '}')))
    }

    @Test fun `ordinary code and malformed or unbounded forms stay literal`() {
        assertNull(PromptTemplate.parse("{{name}}"))
        assertNull(PromptTemplate.parse("{{?  }}"))
        assertNull(PromptTemplate.parse((1..13).joinToString { "{{?$it}}" }))
    }
}
