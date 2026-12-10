package my.fenix.docreader.office

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

data class SlideParagraph(val runs: List<TextRun>, val level: Int, val bullet: String?) {
    val text: String get() = runs.joinToString("") { it.text }
}

sealed class SlideItem {
    abstract val y: Long
    abstract val x: Long

    data class TextBox(val paragraphs: List<SlideParagraph>, val isTitle: Boolean, override val x: Long, override val y: Long) : SlideItem()
    data class Picture(val part: String, val widthEmu: Long, val heightEmu: Long, override val x: Long, override val y: Long) : SlideItem()
    data class Table(val rows: List<List<String>>, override val x: Long, override val y: Long) : SlideItem()
}

data class Slide(val index: Int, val items: List<SlideItem>, val notes: List<String>) {
    val title: String? get() = items.filterIsInstance<SlideItem.TextBox>().firstOrNull { it.isTitle }
        ?.paragraphs?.joinToString(" ") { it.text }?.takeIf { it.isNotBlank() }
}

data class Presentation(val slides: List<Slide>, val widthEmu: Long, val heightEmu: Long, val truncated: Boolean)

/** Reads slides in presentation order. Text, pictures and tables; positions only decide reading order. */
object PptxParser {
    const val MAX_SLIDES = 2000

    fun parse(pkg: OoxmlPackage): Presentation {
        val root = pkg.rels("")
        val presPath = root.values.firstOrNull { it.type.endsWith("/officeDocument") && !it.external }?.target
            ?.takeIf { pkg.has(it) } ?: "ppt/presentation.xml"
        if (!pkg.has(presPath)) throw OfficeFormatException("这不是 PowerPoint 演示文稿（缺少 ppt/presentation.xml）。")
        val rels = pkg.rels(presPath)
        val ids = ArrayList<String>()
        var cx = 9_144_000L
        var cy = 6_858_000L
        pkg.stream(presPath)!!.use {
            Sax.parse(it, object : DefaultHandler() {
                override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
                    when (Sax.name(localName, qName)) {
                        "sldId" -> Sax.relAttr(a, "id")?.let { id -> ids.add(id) }
                        "sldSz" -> {
                            cx = Sax.attr(a, "cx")?.toLongOrNull() ?: cx
                            cy = Sax.attr(a, "cy")?.toLongOrNull() ?: cy
                        }
                    }
                }
            })
        }
        val slides = ArrayList<Slide>()
        var truncated = false
        for ((i, id) in ids.withIndex()) {
            if (i >= MAX_SLIDES) {
                truncated = true
                break
            }
            val part = rels[id]?.takeIf { !it.external }?.target ?: continue
            slides.add(parseSlide(pkg, part, i))
        }
        return Presentation(slides, cx, cy, truncated)
    }

    fun parseSlide(pkg: OoxmlPackage, part: String, index: Int): Slide {
        val rels = pkg.rels(part)
        val items = pkg.stream(part)?.use { parseShapes(it, rels, notesMode = false) }.orEmpty()
        val notesPart = rels.values.firstOrNull { it.type.endsWith("/notesSlide") && !it.external }?.target
        val notes = notesPart?.let { np ->
            pkg.stream(np)?.use { parseShapes(it, pkg.rels(np), notesMode = true) }
                ?.filterIsInstance<SlideItem.TextBox>()
                ?.flatMap { box -> box.paragraphs.map { p -> p.text } }
                ?.filter { it.isNotBlank() }
        }.orEmpty()
        // Title first, then top-to-bottom, left-to-right. Shapes without a position keep their order after the title.
        val sorted = items.withIndex().sortedWith(
            compareBy<IndexedValue<SlideItem>>(
                { if ((it.value as? SlideItem.TextBox)?.isTitle == true) 0 else 1 },
                { if (it.value.y == Long.MAX_VALUE) Long.MAX_VALUE else it.value.y / 100_000 },
                { if (it.value.x == Long.MAX_VALUE) 0 else it.value.x },
                { it.index },
            ),
        ).map { it.value }
        return Slide(index, sorted, notes)
    }

    private fun parseShapes(input: java.io.InputStream, rels: Map<String, Rel>, notesMode: Boolean): List<SlideItem> {
        val items = ArrayList<SlideItem>()
        Sax.parse(input, object : DefaultHandler() {
            var depthSp = 0
            var isTitle = false
            var skipShape = false
            var x = Long.MAX_VALUE
            var y = Long.MAX_VALUE
            var cx = 0L
            var cy = 0L
            val paragraphs = ArrayList<SlideParagraph>()
            val runs = ArrayList<TextRun>()
            var level = 0
            var bullet: String? = null
            var autoNum = false
            var autoCounter = 0
            var inT = false
            val text = StringBuilder()
            var bold = false
            var italic = false
            var underline = false
            var strike = false
            var size: Float? = null
            var inRPr = false
            var inTable = false
            val tableRows = ArrayList<List<String>>()
            var tableRow: ArrayList<String>? = null
            val cellText = StringBuilder()
            var inCell = false
            var inPic = false
            var picEmbed: String? = null
            var inXfrm = false

            override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
                when (Sax.name(localName, qName)) {
                    "sp" -> {
                        depthSp++
                        isTitle = false
                        skipShape = false
                        x = Long.MAX_VALUE; y = Long.MAX_VALUE
                        paragraphs.clear()
                        autoCounter = 0
                    }
                    "ph" -> {
                        val t = Sax.attr(a, "type")
                        if (t == "title" || t == "ctrTitle") isTitle = true
                        if (t == "sldNum" || t == "dt" || t == "ftr" || t == "sldImg" || t == "hdr") skipShape = true
                    }
                    "pic" -> {
                        inPic = true
                        picEmbed = null
                        x = Long.MAX_VALUE; y = Long.MAX_VALUE; cx = 0; cy = 0
                    }
                    "graphicFrame" -> {
                        x = Long.MAX_VALUE; y = Long.MAX_VALUE
                    }
                    "xfrm" -> inXfrm = true
                    "off" -> if (inXfrm && x == Long.MAX_VALUE) {
                        x = Sax.attr(a, "x")?.toLongOrNull() ?: Long.MAX_VALUE
                        y = Sax.attr(a, "y")?.toLongOrNull() ?: Long.MAX_VALUE
                    }
                    "ext" -> if (inXfrm && cx == 0L) {
                        cx = Sax.attr(a, "cx")?.toLongOrNull() ?: 0L
                        cy = Sax.attr(a, "cy")?.toLongOrNull() ?: 0L
                    }
                    "blip" -> if (inPic) picEmbed = Sax.relAttr(a, "embed")
                    "tbl" -> {
                        inTable = true
                        tableRows.clear()
                    }
                    "tr" -> if (inTable) tableRow = ArrayList()
                    "tc" -> if (inTable) {
                        inCell = true
                        cellText.setLength(0)
                    }
                    "p" -> {
                        runs.clear()
                        level = 0
                        bullet = null
                        autoNum = false
                    }
                    "pPr" -> {
                        level = Sax.attr(a, "lvl")?.toIntOrNull() ?: 0
                    }
                    "buChar" -> bullet = Sax.attr(a, "char")?.takeIf { c -> c.isNotEmpty() && c[0] !in '\uE000'..'\uF8FF' } ?: "•"
                    "buAutoNum" -> autoNum = true
                    "buNone" -> bullet = ""
                    "r", "fld" -> {
                        bold = false; italic = false; underline = false; strike = false; size = null
                    }
                    "rPr" -> {
                        inRPr = true
                        bold = Sax.attr(a, "b") == "1"
                        italic = Sax.attr(a, "i") == "1"
                        underline = Sax.attr(a, "u")?.let { u -> u != "none" } ?: false
                        strike = Sax.attr(a, "strike")?.let { s -> s != "noStrike" } ?: false
                        size = Sax.attr(a, "sz")?.toFloatOrNull()?.div(100f)
                    }
                    "t" -> {
                        inT = true
                        text.setLength(0)
                    }
                    "br" -> runs.add(TextRun("\n"))
                }
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inT) text.append(ch, start, length)
            }

            override fun endElement(uri: String?, localName: String?, qName: String?) {
                when (Sax.name(localName, qName)) {
                    "t" -> {
                        inT = false
                        val s = text.toString()
                        if (inCell) cellText.append(s)
                        runs.add(TextRun(s, RunStyle(bold, italic, underline, strike, size)))
                    }
                    "rPr" -> inRPr = false
                    "xfrm" -> inXfrm = false
                    "p" -> {
                        if (inCell) {
                            cellText.append('\n')
                        } else {
                            val label = when {
                                bullet == "" -> null
                                autoNum -> (++autoCounter).toString() + "."
                                else -> bullet
                            }
                            val joined = runs.toList()
                            if (joined.any { it.text.isNotBlank() }) paragraphs.add(SlideParagraph(joined, level, label))
                        }
                        runs.clear()
                    }
                    "tc" -> if (inTable) {
                        inCell = false
                        tableRow?.add(cellText.toString().trim())
                    }
                    "tr" -> if (inTable) {
                        tableRow?.let { tableRows.add(it) }
                        tableRow = null
                    }
                    "tbl" -> {
                        inTable = false
                        if (tableRows.isNotEmpty() && !notesMode) items.add(SlideItem.Table(tableRows.toList(), x, y))
                    }
                    "pic" -> {
                        inPic = false
                        val target = picEmbed?.let { rels[it] }?.takeIf { !it.external }?.target
                        if (target != null && !notesMode) items.add(SlideItem.Picture(target, cx, cy, x, y))
                        cx = 0; cy = 0
                    }
                    "sp" -> {
                        depthSp--
                        if (!skipShape && paragraphs.isNotEmpty()) {
                            // In notes, only the body placeholder carries the speaker's text.
                            items.add(SlideItem.TextBox(paragraphs.toList(), isTitle && !notesMode, x, y))
                        }
                        paragraphs.clear()
                        cx = 0; cy = 0
                    }
                }
            }
        })
        return items
    }
}
