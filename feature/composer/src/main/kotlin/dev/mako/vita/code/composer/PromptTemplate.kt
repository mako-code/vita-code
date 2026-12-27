package dev.mako.vita.code.composer

/** Only explicit questions are fields. Leave source code and ordinary {{variables}} intact. */
internal class PromptTemplate private constructor(val source: String, val fields: List<String>) {
    fun fill(values: Map<String, String>): String = question.replace(source) { match ->
        values.getValue(match.groupValues[1].trim())
    }

    companion object {
        private val question = Regex("""\{\{\?([^{}\r\n]{1,48})\}\}""")

        fun parse(source: String): PromptTemplate? {
            if ("{{?" !in source) return null
            val fields = linkedSetOf<String>()
            for (match in question.findAll(source)) {
                val name = match.groupValues[1].trim()
                if (name.isBlank()) return null
                fields.add(name)
                // Never build an unbounded editor from pasted text.
                if (fields.size > 12) return null
            }
            return if (fields.isEmpty()) null else PromptTemplate(source, fields.toList())
        }
    }
}
