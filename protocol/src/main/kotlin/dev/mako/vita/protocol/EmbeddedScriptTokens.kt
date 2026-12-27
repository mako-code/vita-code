package dev.mako.vita.protocol

/** A run of highlighted text. [offset] is where it starts in the highlighted code. */
data class SyntaxToken(
    val content: String,
    val offset: Int,
    val color: String? = null,
    val fontStyle: Int? = null,
)

/** A highlighted line with the line break the highlighter dropped. */
data class SyntaxLine(val key: String, val tokens: List<SyntaxToken>, val ending: String)

/** Restores line endings from [code]; the highlighter strips both forms. */
fun keyedLines(code: String, lines: List<List<SyntaxToken>>): List<SyntaxLine> {
    var newline = code.indexOf('\n')
    var lineStart = 0
    return lines.map { tokens ->
        val text = tokens.joinToString("") { it.content }
        val ending = when {
            newline < 0 -> ""
            newline > 0 && code[newline - 1] == '\r' -> "\r\n"
            else -> "\n"
        }
        if (newline >= 0) newline = code.indexOf('\n', newline + 1)
        SyntaxLine("$lineStart:$text", tokens, ending).also { lineStart += text.length + ending.length }
    }
}

/** A piece of a highlighted line: the space between words, or a word. */
sealed interface SyntaxPart {
    data class Space(val text: String) : SyntaxPart
    data class Word(val key: String, val pieces: List<Piece>) : SyntaxPart
    data class Piece(val key: String, val text: String, val token: SyntaxToken)
}

/** Groups a line's tokens into words, each piece keeping its own token. */
fun wordsOf(tokens: List<SyntaxToken>): List<SyntaxPart> {
    val parts = ArrayList<SyntaxPart>()
    var word = ArrayList<SyntaxPart.Piece>()
    fun endWord() {
        if (word.isNotEmpty()) parts += SyntaxPart.Word(word[0].key, word)
        word = ArrayList()
    }
    for (token in tokens) {
        val content = token.content
        var at = 0
        while (at < content.length) {
            val from = at
            val isSpace = content[at].isCommandSpace()
            while (at < content.length && content[at].isCommandSpace() == isSpace) at++
            val text = content.substring(from, at)
            if (isSpace) {
                endWord()
                parts += SyntaxPart.Space(text)
            } else {
                word += SyntaxPart.Piece((token.offset + from).toString(), text, token)
            }
        }
    }
    endWord()
    return parts
}
