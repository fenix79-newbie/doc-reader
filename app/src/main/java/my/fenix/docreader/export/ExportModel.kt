package my.fenix.docreader.export

import my.fenix.docreader.book.BookBlock
import my.fenix.docreader.book.StyleSpan
import my.fenix.docreader.book.TxtBook
import my.fenix.docreader.markdown.MdBlock
import my.fenix.docreader.markdown.MdSpan
import my.fenix.docreader.office.Align
import my.fenix.docreader.office.DocBlock

/** Inline style range for export. */
data class ExSpan(val start: Int, val end: Int, val bold: Boolean = false, val italic: Boolean = false, val mono: Boolean = false, val strike: Boolean = false, val underline: Boolean = false)

/** Document content in a form the PDF exporter can lay out. */
sealed class ExBlock {
    data class Para(
        val text: String,
        val spans: List<ExSpan> = emptyList(),
        val heading: Int = 0,
        /** Left indent in steps of about 1.5 em (lists, nesting). */
        val indent: Int = 0,
        val align: Int = 0,
        val quote: Boolean = false,
        val code: Boolean = false,
    ) : ExBlock()

    /** [key] is passed to the image loader (md: source path, docx: part name, epub: zip path). */
    data class Image(val key: String, val caption: String = "") : ExBlock()
    data class Table(val rows: List<List<String>>, val header: Boolean) : ExBlock()
    object Rule : ExBlock()
    object PageBreak : ExBlock()
}

/** Turns txt / Markdown / docx content into [ExBlock]s. Pure, so it is unit tested. */
object ExportModel {
    fun fromText(text: String, title: String): List<ExBlock> {
        val book = TxtBook.build(text, title)
        val out = ArrayList<ExBlock>()
        for ((ci, ch) in book.chapters.withIndex()) {
            val headed = ch.blocks.firstOrNull().let { it is BookBlock.Text && it.heading > 0 }
            if (ci > 0 && headed) out.add(ExBlock.PageBreak)
            for (b in ch.blocks) if (b is BookBlock.Text) out.add(ExBlock.Para(b.text, heading = b.heading, align = b.align))
        }
        return out
    }

    fun fromBook(blocks: List<BookBlock>): List<ExBlock> = blocks.map { b ->
        when (b) {
            is BookBlock.Text -> ExBlock.Para(b.text, b.spans.map { ExSpan(it.start, it.end, it.bold, it.italic) }, b.heading, align = b.align, code = b.pre)
            is BookBlock.Image -> ExBlock.Image(b.path, b.alt)
        }
    }

    private fun spans(md: List<MdSpan>): Pair<String, List<ExSpan>> {
        val sb = StringBuilder()
        val out = ArrayList<ExSpan>()
        for (s in md) {
            val a = sb.length
            sb.append(s.text)
            if (s.bold || s.italic || s.code || s.strike || s.link != null) {
                out.add(ExSpan(a, sb.length, s.bold, s.italic, s.code, s.strike, s.link != null))
            }
        }
        return sb.toString() to out
    }

    fun fromMarkdown(blocks: List<MdBlock>, indent: Int = 0, quote: Boolean = false): List<ExBlock> {
        val out = ArrayList<ExBlock>()
        for (b in blocks) {
            when (b) {
                is MdBlock.Heading -> spans(b.spans).let { (t, s) -> out.add(ExBlock.Para(t, s, heading = b.level.coerceIn(1, 6), indent = indent, quote = quote)) }
                is MdBlock.Para -> spans(b.spans).let { (t, s) -> out.add(ExBlock.Para(t, s, indent = indent, quote = quote)) }
                is MdBlock.ListItem -> {
                    val marker = when (b.checked) { true -> "☑ "; false -> "☐ "; null -> b.marker + " " }
                    val inner = fromMarkdown(b.blocks, indent + b.depth + 1, quote)
                    val first = inner.firstOrNull()
                    if (first is ExBlock.Para) {
                        out.add(first.copy(text = marker + first.text, spans = first.spans.map { it.copy(start = it.start + marker.length, end = it.end + marker.length) }))
                        out.addAll(inner.drop(1))
                    } else {
                        out.add(ExBlock.Para(marker.trim(), indent = indent + b.depth + 1, quote = quote))
                        out.addAll(inner)
                    }
                }
                is MdBlock.Quote -> out.addAll(fromMarkdown(b.blocks, indent, true))
                is MdBlock.CodeBlock -> out.add(ExBlock.Para(b.code.trimEnd('\n'), indent = indent, quote = quote, code = true))
                is MdBlock.Table -> {
                    val rows = ArrayList<List<String>>()
                    rows.add(b.header.map { cell -> cell.joinToString("") { it.text } })
                    b.rows.forEach { r -> rows.add(r.map { cell -> cell.joinToString("") { it.text } }) }
                    out.add(ExBlock.Table(rows, header = true))
                }
                is MdBlock.ImageBlock -> out.add(ExBlock.Image(b.src, b.alt))
                MdBlock.Rule -> out.add(ExBlock.Rule)
                is MdBlock.Html -> {
                    val t = b.raw.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
                    if (t.isNotEmpty()) out.add(ExBlock.Para(t, indent = indent, quote = quote))
                }
            }
        }
        return out
    }

    fun fromDocx(blocks: List<DocBlock>): List<ExBlock> {
        val out = ArrayList<ExBlock>()
        for (b in blocks) {
            when (b) {
                is DocBlock.Paragraph -> {
                    val sb = StringBuilder()
                    val sp = ArrayList<ExSpan>()
                    b.listLabel?.let { sb.append(it).append(' ') }
                    for (r in b.runs) {
                        val a = sb.length
                        sb.append(r.text)
                        val s = r.style
                        if (s.bold || s.italic || s.code || s.strike || s.underline || r.link != null) {
                            sp.add(ExSpan(a, sb.length, s.bold, s.italic, s.code, s.strike, s.underline || r.link != null))
                        }
                    }
                    val align = when (b.align) { Align.START -> 0; Align.CENTER -> 1; Align.END -> 2 }
                    out.add(ExBlock.Para(sb.toString(), sp, b.heading, indent = b.indent + if (b.listLabel != null) 1 else 0, align = align))
                }
                is DocBlock.Table -> {
                    val rows = b.rows.map { r -> r.filter { !it.mergedAbove || true }.map { c -> if (c.mergedAbove) "" else c.text } }
                    // Pictures inside cells are exported after the table.
                    out.add(ExBlock.Table(rows, header = false))
                    b.rows.flatten().flatMap { it.blocks }.filterIsInstance<DocBlock.Image>().forEach { out.add(ExBlock.Image(it.part)) }
                }
                is DocBlock.Image -> out.add(ExBlock.Image(b.part))
                DocBlock.PageBreak -> out.add(ExBlock.PageBreak)
            }
        }
        return out
    }
}

/** Splits a run of line heights into pages. Pure helper used by the exporter and its tests. */
object PageFlow {
    /**
     * Given the bottoms of each line (relative to the block top) and the space left on the current
     * page, returns how many lines fit (at least one when [mustTakeOne]).
     */
    fun linesThatFit(lineBottoms: FloatArray, from: Int, topOfFrom: Float, space: Float, mustTakeOne: Boolean): Int {
        var n = 0
        for (i in from until lineBottoms.size) {
            if (lineBottoms[i] - topOfFrom <= space) n++ else break
        }
        return if (n == 0 && mustTakeOne && from < lineBottoms.size) 1 else n
    }

    /** Scale so a w×h picture fits in maxW×maxH without enlarging beyond [maxScale]. */
    fun fit(w: Float, h: Float, maxW: Float, maxH: Float, maxScale: Float = 1f): Float =
        minOf(maxW / w.coerceAtLeast(1f), maxH / h.coerceAtLeast(1f), maxScale)
}
