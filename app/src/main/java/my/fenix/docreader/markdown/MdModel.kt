package my.fenix.docreader.markdown

import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

/** Inline span with styles. [link] is a URL or anchor; [image] marks an inline image placeholder. */
data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    val link: String? = null,
)

sealed class MdBlock {
    data class Heading(val level: Int, val spans: List<MdSpan>) : MdBlock()
    data class Para(val spans: List<MdSpan>) : MdBlock()
    data class ListItem(
        val depth: Int,
        val marker: String,
        val checked: Boolean?,
        val blocks: List<MdBlock>,
    ) : MdBlock()
    data class Quote(val blocks: List<MdBlock>) : MdBlock()
    data class CodeBlock(val language: String, val code: String) : MdBlock()
    data class Table(val header: List<List<MdSpan>>, val rows: List<List<List<MdSpan>>>, val align: List<Int>) : MdBlock()
    data class ImageBlock(val src: String, val alt: String, val title: String?) : MdBlock()
    object Rule : MdBlock()
    data class Html(val raw: String) : MdBlock()
}

object MdModel {
    /** Every image source in the document, nested blocks included, in order. */
    fun imageSources(blocks: List<MdBlock>): List<String> {
        val out = ArrayList<String>()
        fun walk(list: List<MdBlock>) {
            for (b in list) when (b) {
                is MdBlock.ImageBlock -> out.add(b.src)
                is MdBlock.ListItem -> walk(b.blocks)
                is MdBlock.Quote -> walk(b.blocks)
                else -> Unit
            }
        }
        walk(blocks)
        return out
    }

    private val parser: Parser by lazy {
        Parser.builder()
            .extensions(
                listOf(
                    TablesExtension.create(),
                    StrikethroughExtension.create(),
                    TaskListItemsExtension.create(),
                    AutolinkExtension.create(),
                ),
            )
            .build()
    }

    fun parse(markdown: String): List<MdBlock> {
        val doc = parser.parse(markdown)
        return blocks(doc, 0)
    }

    private fun children(node: Node): List<Node> {
        val out = ArrayList<Node>()
        var c = node.firstChild
        while (c != null) {
            out.add(c)
            c = c.next
        }
        return out
    }

    private fun blocks(parent: Node, depth: Int): List<MdBlock> {
        val out = ArrayList<MdBlock>()
        for (n in children(parent)) {
            when (n) {
                is Heading -> out.add(MdBlock.Heading(n.level, inlines(n)))
                is Paragraph -> {
                    // Images become their own blocks so they can be shown at full width.
                    val spans = ArrayList<MdSpan>()
                    for (c in children(n)) {
                        if (c is Image) {
                            if (spans.any { it.text.isNotBlank() }) out.add(MdBlock.Para(spans.toList()))
                            spans.clear()
                            out.add(MdBlock.ImageBlock(c.destination.orEmpty(), plain(c), c.title))
                        } else {
                            collect(c, Style(), spans)
                        }
                    }
                    if (spans.any { it.text.isNotBlank() }) out.add(MdBlock.Para(trimSpans(spans)))
                }
                is BulletList -> children(n).forEach { item ->
                    if (item is ListItem) out.add(listItem(item, depth, "•"))
                }
                is OrderedList -> {
                    var number = n.startNumber
                    val delim = n.delimiter ?: '.'
                    children(n).forEach { item ->
                        if (item is ListItem) out.add(listItem(item, depth, "" + number++ + delim))
                    }
                }
                is BlockQuote -> out.add(MdBlock.Quote(blocks(n, depth)))
                is FencedCodeBlock -> out.add(MdBlock.CodeBlock(n.info.orEmpty().trim(), n.literal.orEmpty().removeSuffix("\n")))
                is IndentedCodeBlock -> out.add(MdBlock.CodeBlock("", n.literal.orEmpty().removeSuffix("\n")))
                is ThematicBreak -> out.add(MdBlock.Rule)
                is HtmlBlock -> out.add(MdBlock.Html(n.literal.orEmpty().trimEnd()))
                is TableBlock -> out.add(table(n))
                else -> {
                    val spans = inlines(n)
                    if (spans.isNotEmpty()) out.add(MdBlock.Para(spans))
                }
            }
        }
        return out
    }

    private fun listItem(item: ListItem, depth: Int, marker: String): MdBlock.ListItem {
        var checked: Boolean? = null
        val first = item.firstChild
        val marker2 = children(item).firstOrNull { it is TaskListItemMarker } as? TaskListItemMarker
        if (marker2 != null) checked = marker2.isChecked
        if (first is Paragraph) {
            val m = children(first).firstOrNull() as? TaskListItemMarker
            if (m != null) checked = m.isChecked
        }
        return MdBlock.ListItem(depth, marker, checked, blocks(item, depth + 1))
    }

    private fun table(t: TableBlock): MdBlock.Table {
        val header = ArrayList<List<MdSpan>>()
        val rows = ArrayList<List<List<MdSpan>>>()
        val align = ArrayList<Int>()
        for (section in children(t)) {
            for (row in children(section)) {
                if (row !is TableRow) continue
                val cells = children(row).filterIsInstance<TableCell>()
                if (section is TableHead) {
                    cells.forEach { c ->
                        header.add(inlines(c))
                        align.add(
                            when (c.alignment) {
                                TableCell.Alignment.CENTER -> 1
                                TableCell.Alignment.RIGHT -> 2
                                else -> 0
                            },
                        )
                    }
                } else if (section is TableBody) {
                    rows.add(cells.map { inlines(it) })
                }
            }
        }
        return MdBlock.Table(header, rows, align)
    }

    private data class Style(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val strike: Boolean = false,
        val link: String? = null,
    )

    private fun inlines(node: Node): List<MdSpan> {
        val out = ArrayList<MdSpan>()
        children(node).forEach { collect(it, Style(), out) }
        return trimSpans(out)
    }

    private fun collect(n: Node, s: Style, out: MutableList<MdSpan>) {
        when (n) {
            is Text -> out.add(MdSpan(n.literal, s.bold, s.italic, false, s.strike, s.link))
            is Code -> out.add(MdSpan(n.literal, s.bold, s.italic, true, s.strike, s.link))
            is SoftLineBreak -> out.add(MdSpan(" ", link = s.link))
            is HardLineBreak -> out.add(MdSpan("\n"))
            is Emphasis -> children(n).forEach { collect(it, s.copy(italic = true), out) }
            is StrongEmphasis -> children(n).forEach { collect(it, s.copy(bold = true), out) }
            is Strikethrough -> children(n).forEach { collect(it, s.copy(strike = true), out) }
            is Link -> children(n).forEach { collect(it, s.copy(link = n.destination), out) }
            is Image -> out.add(MdSpan("[图片：" + plain(n).ifBlank { n.destination.orEmpty() } + "]", italic = true))
            is HtmlInline -> out.add(MdSpan(n.literal, code = false))
            is TaskListItemMarker -> Unit
            else -> children(n).forEach { collect(it, s, out) }
        }
    }

    private fun plain(n: Node): String {
        val sb = StringBuilder()
        fun walk(x: Node) {
            if (x is Text) sb.append(x.literal)
            if (x is Code) sb.append(x.literal)
            children(x).forEach { walk(it) }
        }
        walk(n)
        return sb.toString()
    }

    private fun trimSpans(spans: List<MdSpan>): List<MdSpan> {
        val list = spans.toMutableList()
        while (list.isNotEmpty() && list.first().text.isBlank() && list.first().text != "\n") list.removeAt(0)
        while (list.isNotEmpty() && list.last().text.isBlank()) list.removeAt(list.size - 1)
        return list
    }

    /** Whether an image source can be read locally. Remote images are never fetched (no network use). */
    fun isRemote(src: String): Boolean = src.startsWith("http://", true) || src.startsWith("https://", true) || src.startsWith("//")

    fun isDataUri(src: String): Boolean = src.startsWith("data:image/", true) && src.contains(";base64,")

    /** Normalizes a relative image path against the document's folder: "./img/a.png" -> ["img", "a.png"]. */
    fun relativeSegments(src: String): List<String>? {
        if (isRemote(src) || isDataUri(src) || src.contains("://")) return null
        val clean = src.substringBefore('#').substringBefore('?').replace('\\', '/')
        if (clean.startsWith("/")) return null
        val parts = ArrayList<String>()
        for (p in clean.split('/')) {
            when (p) {
                "", "." -> Unit
                ".." -> return null
                else -> parts.add(java.net.URLDecoder.decode(p.replace("+", "%2B"), "UTF-8"))
            }
        }
        return parts.takeIf { it.isNotEmpty() }
    }
}
