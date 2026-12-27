package dev.mako.vita.protocol

/** Blocks as short lines, so that a test reads like the page it expects. */
internal fun sketch(blocks: List<MdBlock>): String = blocks.joinToString("\n") { block ->
    val place = block.place.containers.joinToString("") { container ->
        when (container) {
            is MdContainer.Quote -> container.alert?.let { "$it> " } ?: "> "
            is MdContainer.Item -> when (val marker = container.marker) {
                null -> ". "
                is MdMarker.Bullet -> "- "
                is MdMarker.Number -> marker.text + " "
                is MdMarker.Task -> if (marker.checked) "[x] " else "[ ] "
            }
            is MdContainer.Footnote -> container.label?.let { "^$it " } ?: "^ "
            is MdContainer.Fold -> "| "
        }
    }
    place + when (block) {
        is MdBlock.Heading -> "h${block.level} ${sketchSpans(block.text)}"
        is MdBlock.Paragraph -> "p ${sketchSpans(block.text)}".trim()
        is MdBlock.AlertTitle -> "alert ${block.alert}"
        is MdBlock.Fold -> "fold ${block.summary}" + if (block.fold.openAtFirst) " open" else ""
        is MdBlock.Code -> "code ${block.language ?: "-"} ${block.firstLine}${if (block.last) " last" else ""}${if (block.closed) "" else " open"}: ${block.code.replace("\n", "⏎")}"
        is MdBlock.Diagram -> "diagram${if (block.closed) "" else " open"}: ${block.code.replace("\n", "⏎")}"
        is MdBlock.Math -> "math${if (block.closed) "" else " open"}: ${block.tex.replace("\n", "⏎")}"
        is MdBlock.Table -> "table ${block.columns.joinToString("") { it.align?.name?.take(1) ?: "." }} " +
            (listOf(block.header).filter { it.isNotEmpty() } + block.rows).joinToString(" / ") { row -> row.joinToString(" | ") { sketchSpans(it) } }
        is MdBlock.Media -> "${block.kind.name.lowercase()} ${block.url} (${block.alt})" + (block.link?.let { " -> $it" } ?: "")
        is MdBlock.Rule -> "rule"
    }
}

internal fun sketchSpans(spans: List<MdSpan>): String = spans.joinToString("") { span ->
    var text = span.text.replace("\n", "⏎")
    if (span.code) text = "`$text`"
    if (span.math) text = if (span.display) "$$$text$$" else "$$text$"
    if (span.note) text = "[^$text]"
    if (span.image != null) text = "!($text ${span.image})"
    if (span.strike) text = "~$text~"
    if (span.italic) text = "/$text/"
    if (span.bold) text = "*$text*"
    if (span.link != null) text = "{$text ${span.link}}"
    text
}
