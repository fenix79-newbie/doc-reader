package my.fenix.docreader.office

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File

data class RunStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val sizePt: Float? = null,
    val color: Int? = null,
    val superscript: Boolean = false,
    val subscript: Boolean = false,
    val code: Boolean = false,
)

data class TextRun(val text: String, val style: RunStyle = RunStyle(), val link: String? = null)

sealed class DocBlock {
    data class Paragraph(
        val runs: List<TextRun>,
        val heading: Int = 0,
        val listLabel: String? = null,
        val indent: Int = 0,
        val align: Align = Align.START,
    ) : DocBlock() {
        val text: String get() = runs.joinToString("") { it.text }
    }

    data class Table(val rows: List<List<TableCell>>) : DocBlock()
    data class Image(val part: String, val widthEmu: Long, val heightEmu: Long) : DocBlock()
    object PageBreak : DocBlock()
}

enum class Align { START, CENTER, END }

data class TableCell(val blocks: List<DocBlock>, val colSpan: Int = 1, val mergedAbove: Boolean = false) {
    val text: String get() = blocks.filterIsInstance<DocBlock.Paragraph>().joinToString("\n") { it.text }
}

data class DocxDocument(val blocks: List<DocBlock>, val truncated: Boolean)

private data class Level(val fmt: String, val text: String, val start: Int)

/** Parses word/document.xml into simple blocks. Layout is approximate by design. */
object DocxParser {
    const val MAX_BLOCKS = 200_000
    const val MAX_CHARS = 20_000_000

    fun parse(file: File): DocxDocument = OoxmlPackage(file).use { parse(it) }

    fun parse(pkg: OoxmlPackage): DocxDocument {
        val main = mainPart(pkg)
        val rels = pkg.rels(main)
        val headings = parseStyles(pkg, rels.values.firstOrNull { it.type.endsWith("/styles") }?.target ?: "word/styles.xml")
        val numbering = parseNumbering(pkg, rels.values.firstOrNull { it.type.endsWith("/numbering") }?.target ?: "word/numbering.xml")
        val input = pkg.stream(main) ?: throw OfficeFormatException("找不到文档正文（word/document.xml）。")
        val handler = BodyHandler(rels, headings, numbering)
        input.use { Sax.parse(it, handler) }
        return DocxDocument(handler.result(), handler.truncated)
    }

    private fun mainPart(pkg: OoxmlPackage): String {
        val root = pkg.rels("")
        val office = root.values.firstOrNull { it.type.endsWith("/officeDocument") && !it.external }?.target
        if (office != null && pkg.has(office)) return office
        if (pkg.has("word/document.xml")) return "word/document.xml"
        throw OfficeFormatException("这不是 Word 文档（缺少 word/document.xml）。")
    }

    /** styleId -> heading level (1-6), from the style name or its outline level. */
    private fun parseStyles(pkg: OoxmlPackage, path: String): Map<String, Int> {
        val input = pkg.stream(path) ?: return emptyMap()
        val out = HashMap<String, Int>()
        val basedOn = HashMap<String, String>()
        input.use {
            Sax.parse(it, object : DefaultHandler() {
                var id: String? = null
                override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
                    when (Sax.name(localName, qName)) {
                        "style" -> id = Sax.attr(a, "styleId")
                        "name" -> {
                            val sid = id ?: return
                            val name = Sax.attr(a, "val").orEmpty().lowercase()
                            val m = Regex("""^(heading|标题)\s*(\d)$""").find(name)
                            if (m != null) out[sid] = m.groupValues[2].toInt().coerceIn(1, 6)
                            if (name == "title") out[sid] = 1
                            if (name == "subtitle") out[sid] = 2
                        }
                        "outlineLvl" -> {
                            val sid = id ?: return
                            val lvl = Sax.attr(a, "val")?.toIntOrNull() ?: return
                            if (lvl in 0..5 && sid !in out) out[sid] = lvl + 1
                        }
                        "basedOn" -> id?.let { sid -> Sax.attr(a, "val")?.let { basedOn[sid] = it } }
                    }
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    if (Sax.name(localName, qName) == "style") id = null
                }
            })
        }
        // A style based on a heading style without its own level inherits it.
        for ((sid, parent) in basedOn) if (sid !in out) out[parent]?.let { out[sid] = it }
        return out
    }

    /** numId -> level -> format. */
    private fun parseNumbering(pkg: OoxmlPackage, path: String): Map<String, Map<Int, Level>> {
        val input = pkg.stream(path) ?: return emptyMap()
        val abstract = HashMap<String, HashMap<Int, Level>>()
        val nums = HashMap<String, String>()
        input.use {
            Sax.parse(it, object : DefaultHandler() {
                var absId: String? = null
                var numId: String? = null
                var ilvl = -1
                var fmt = "decimal"
                var text = "%1."
                var start = 1
                override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
                    when (Sax.name(localName, qName)) {
                        "abstractNum" -> absId = Sax.attr(a, "abstractNumId")
                        "lvl" -> {
                            ilvl = Sax.attr(a, "ilvl")?.toIntOrNull() ?: 0
                            fmt = "decimal"
                            text = "%" + (ilvl + 1) + "."
                            start = 1
                        }
                        "numFmt" -> if (ilvl >= 0) fmt = Sax.attr(a, "val") ?: fmt
                        "lvlText" -> if (ilvl >= 0) text = Sax.attr(a, "val") ?: text
                        "start" -> if (ilvl >= 0) start = Sax.attr(a, "val")?.toIntOrNull() ?: 1
                        "num" -> numId = Sax.attr(a, "numId")
                        "abstractNumId" -> numId?.let { n -> Sax.attr(a, "val")?.let { nums[n] = it } }
                    }
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    when (Sax.name(localName, qName)) {
                        "lvl" -> {
                            val id = absId
                            if (id != null && ilvl >= 0) abstract.getOrPut(id) { HashMap() }[ilvl] = Level(fmt, text, start)
                            ilvl = -1
                        }
                        "abstractNum" -> absId = null
                        "num" -> numId = null
                    }
                }
            })
        }
        return nums.mapValues { (_, abs) -> abstract[abs].orEmpty() }
    }

    fun formatNumber(n: Int, fmt: String): String = when (fmt) {
        "lowerLetter" -> letters(n).lowercase()
        "upperLetter" -> letters(n)
        "lowerRoman" -> roman(n).lowercase()
        "upperRoman" -> roman(n)
        "chineseCounting", "chineseCountingThousand", "ideographTraditional", "taiwaneseCountingThousand", "chineseLegalSimplified" -> chinese(n)
        "decimalZero" -> if (n < 10) "0$n" else n.toString()
        else -> n.toString()
    }

    private fun letters(n: Int): String {
        var x = n
        val sb = StringBuilder()
        while (x > 0) {
            val r = (x - 1) % 26
            sb.insert(0, ('A' + r))
            x = (x - 1) / 26
        }
        return sb.toString()
    }

    private fun roman(n: Int): String {
        if (n <= 0 || n >= 4000) return n.toString()
        val v = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1)
        val s = arrayOf("M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I")
        var x = n
        val sb = StringBuilder()
        for (i in v.indices) while (x >= v[i]) {
            sb.append(s[i])
            x -= v[i]
        }
        return sb.toString()
    }

    private fun chinese(n: Int): String {
        val d = "零一二三四五六七八九"
        if (n in 0..9) return d[n].toString()
        if (n in 10..99) {
            val t = n / 10
            val o = n % 10
            return (if (t == 1) "" else d[t].toString()) + "十" + (if (o == 0) "" else d[o].toString())
        }
        return n.toString()
    }

    private class ParaBuilder {
        val runs = ArrayList<TextRun>()
        var styleId: String? = null
        var outline: Int? = null
        var numId: String? = null
        var ilvl = 0
        var indentTwips = 0
        var align = Align.START
        val images = ArrayList<DocBlock.Image>()
        var pageBreak = false
    }

    private class TableBuilder {
        val rows = ArrayList<List<TableCell>>()
        var row: ArrayList<TableCell>? = null
    }

    private class CellBuilder {
        val blocks = ArrayList<DocBlock>()
        var span = 1
        var mergedAbove = false
    }

    private class BodyHandler(
        private val rels: Map<String, Rel>,
        private val headings: Map<String, Int>,
        private val numbering: Map<String, Map<Int, Level>>,
    ) : DefaultHandler() {
        private val top = ArrayList<DocBlock>()
        private val paras = ArrayList<ParaBuilder>()
        private val tables = ArrayList<TableBuilder>()
        private val cells = ArrayList<CellBuilder>()
        private val counters = HashMap<String, IntArray>()
        var truncated = false
        private var blockCount = 0
        private var charCount = 0

        // Run state
        private var inRunProps = false
        private var inParaProps = false
        private var bold = false
        private var italic = false
        private var underline = false
        private var strike = false
        private var size: Float? = null
        private var color: Int? = null
        private var sup = false
        private var sub = false
        private var inText = false
        private var skipText = 0
        private val text = StringBuilder()
        private var link: String? = null
        private var drawingW = 0L
        private var drawingH = 0L

        fun result(): List<DocBlock> = top

        private fun sink(): MutableList<DocBlock> = cells.lastOrNull()?.blocks ?: top

        private fun add(block: DocBlock) {
            if (++blockCount > MAX_BLOCKS) {
                truncated = true
                throw StopParsing()
            }
            sink().add(block)
        }

        private fun resetRun() {
            bold = false; italic = false; underline = false; strike = false
            size = null; color = null; sup = false; sub = false
        }

        private fun flushText() {
            if (text.isEmpty()) return
            val p = paras.lastOrNull() ?: run { text.setLength(0); return }
            charCount += text.length
            if (charCount > MAX_CHARS) {
                truncated = true
                throw StopParsing()
            }
            p.runs.add(TextRun(text.toString(), RunStyle(bold, italic, underline, strike, size, color, sup, sub), link))
            text.setLength(0)
        }

        override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
            when (Sax.name(localName, qName)) {
                "p" -> paras.add(ParaBuilder())
                "pPr" -> inParaProps = true
                "pStyle" -> if (inParaProps) paras.lastOrNull()?.styleId = Sax.attr(a, "val")
                "outlineLvl" -> if (inParaProps) paras.lastOrNull()?.outline = Sax.attr(a, "val")?.toIntOrNull()
                "numId" -> if (inParaProps) paras.lastOrNull()?.numId = Sax.attr(a, "val")
                "ilvl" -> if (inParaProps) paras.lastOrNull()?.ilvl = Sax.attr(a, "val")?.toIntOrNull() ?: 0
                "ind" -> if (inParaProps) {
                    val left = (Sax.attr(a, "left") ?: Sax.attr(a, "start"))?.toIntOrNull()
                    if (left != null) paras.lastOrNull()?.indentTwips = left
                }
                "jc" -> if (inParaProps) paras.lastOrNull()?.align = when (Sax.attr(a, "val")) {
                    "center" -> Align.CENTER
                    "right", "end" -> Align.END
                    else -> Align.START
                }
                "r" -> resetRun()
                "rPr" -> if (!inParaProps) inRunProps = true
                "b" -> if (inRunProps) bold = Sax.isOn(a)
                "i" -> if (inRunProps) italic = Sax.isOn(a)
                "u" -> if (inRunProps) underline = Sax.isOn(a)
                "strike", "dstrike" -> if (inRunProps) strike = Sax.isOn(a)
                "sz" -> if (inRunProps) size = Sax.attr(a, "val")?.toFloatOrNull()?.div(2f)
                "color" -> if (inRunProps) color = parseColor(Sax.attr(a, "val"))
                "vertAlign" -> if (inRunProps) {
                    val v = Sax.attr(a, "val")
                    sup = v == "superscript"
                    sub = v == "subscript"
                }
                "t" -> if (paras.isNotEmpty() && skipText == 0) inText = true
                "delText", "instrText", "rPh" -> skipText++
                "tab" -> if (!inParaProps && paras.isNotEmpty()) text.append('\t')
                "br", "cr" -> if (paras.isNotEmpty()) {
                    if (Sax.attr(a, "type") == "page") {
                        flushText()
                        paras.last().pageBreak = true
                    } else {
                        text.append('\n')
                    }
                }
                "noBreakHyphen" -> text.append('-')
                "hyperlink" -> {
                    flushText()
                    val id = Sax.relAttr(a, "id")
                    link = id?.let { rels[it]?.target } ?: Sax.attr(a, "anchor")?.let { "#$it" }
                }
                "extent" -> {
                    drawingW = Sax.attr(a, "cx")?.toLongOrNull() ?: 0L
                    drawingH = Sax.attr(a, "cy")?.toLongOrNull() ?: 0L
                }
                "blip" -> {
                    val id = Sax.relAttr(a, "embed") ?: return
                    val target = rels[id]?.takeIf { !it.external }?.target ?: return
                    paras.lastOrNull()?.images?.add(DocBlock.Image(target, drawingW, drawingH))
                }
                "imagedata" -> {
                    val id = Sax.relAttr(a, "id") ?: return
                    val target = rels[id]?.takeIf { !it.external }?.target ?: return
                    paras.lastOrNull()?.images?.add(DocBlock.Image(target, 0, 0))
                }
                "tbl" -> {
                    flushText()
                    tables.add(TableBuilder())
                }
                "tr" -> tables.lastOrNull()?.row = ArrayList()
                "tc" -> cells.add(CellBuilder())
                "gridSpan" -> cells.lastOrNull()?.span = Sax.attr(a, "val")?.toIntOrNull()?.coerceIn(1, 64) ?: 1
                "vMerge" -> {
                    val v = Sax.attr(a, "val")
                    if (v == null || v == "continue") cells.lastOrNull()?.mergedAbove = true
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inText && skipText == 0) text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            when (Sax.name(localName, qName)) {
                "t" -> inText = false
                "delText", "instrText", "rPh" -> skipText = (skipText - 1).coerceAtLeast(0)
                "pPr" -> inParaProps = false
                "rPr" -> inRunProps = false
                "r" -> flushText()
                "hyperlink" -> {
                    flushText()
                    link = null
                }
                "p" -> {
                    flushText()
                    val p = paras.removeLastOrNull() ?: return
                    finishParagraph(p)
                }
                "tc" -> {
                    flushText()
                    val c = cells.removeLastOrNull() ?: return
                    tables.lastOrNull()?.row?.add(TableCell(c.blocks.toList(), c.span, c.mergedAbove))
                }
                "tr" -> {
                    val t = tables.lastOrNull() ?: return
                    t.row?.let { t.rows.add(it) }
                    t.row = null
                }
                "tbl" -> {
                    val t = tables.removeLastOrNull() ?: return
                    if (t.rows.isNotEmpty()) add(DocBlock.Table(t.rows))
                }
            }
        }

        private fun finishParagraph(p: ParaBuilder) {
            val heading = p.styleId?.let { headings[it] } ?: p.outline?.takeIf { it in 0..5 }?.plus(1) ?: 0
            val label = p.numId?.takeIf { it != "0" }?.let { listLabel(it, p.ilvl) }
            val indent = maxOf(p.ilvl.takeIf { p.numId != null } ?: 0, (p.indentTwips / 720).coerceIn(0, 8))
            val merged = mergeRuns(p.runs)
            // A text box inside this paragraph ends up as its own paragraph first; that is fine.
            if (merged.isNotEmpty() || label != null || p.images.isEmpty()) {
                add(DocBlock.Paragraph(merged, heading, label, indent, p.align))
            }
            p.images.forEach { add(it) }
            if (p.pageBreak) add(DocBlock.PageBreak)
        }

        private fun listLabel(numId: String, ilvl: Int): String {
            val levels = numbering[numId] ?: return "•"
            val level = levels[ilvl] ?: return "•"
            val counts = counters.getOrPut(numId) { IntArray(9) { -1 } }
            val lvl = ilvl.coerceIn(0, 8)
            counts[lvl] = if (counts[lvl] < 0) level.start else counts[lvl] + 1
            for (k in lvl + 1 until 9) counts[k] = -1
            if (level.fmt == "bullet") return bulletFor(level.text)
            if (level.fmt == "none") return ""
            var label = level.text
            for (k in 0..lvl) {
                val f = levels[k]?.fmt ?: "decimal"
                val c = if (counts[k] < 0) (levels[k]?.start ?: 1) else counts[k]
                label = label.replace("%" + (k + 1), formatNumber(c, f))
            }
            return label
        }

        private fun bulletFor(text: String): String {
            val c = text.firstOrNull() ?: return "•"
            // Symbol-font bullets come through as private-use characters.
            return if (c in '\uE000'..'\uF8FF' || c.code < 0x20) "•" else c.toString()
        }

        private fun mergeRuns(runs: List<TextRun>): List<TextRun> {
            val out = ArrayList<TextRun>()
            for (r in runs) {
                val last = out.lastOrNull()
                if (last != null && last.style == r.style && last.link == r.link) {
                    out[out.size - 1] = last.copy(text = last.text + r.text)
                } else if (r.text.isNotEmpty()) {
                    out.add(r)
                }
            }
            return out
        }
    }

    fun parseColor(v: String?): Int? {
        if (v == null || v.equals("auto", true) || v.length != 6) return null
        val rgb = v.toIntOrNull(16) ?: return null
        // Black text is the default; leave it to the theme so it stays readable in night mode.
        if (rgb == 0) return null
        return (0xFF000000.toInt()) or rgb
    }
}
