package my.fenix.docreader.book

/** A detected heading line in a plain-text novel. [start] is the line's offset in the text. */
data class ChapterMark(val title: String, val start: Int, val end: Int, val volume: Boolean)

/**
 * Finds chapter headings in plain-text novels: 第十二章 / 第12章 / 第一卷 / 第三回 / 第5节,
 * 序章 / 楔子 / 尾声 / 番外, Chapter 3 / CHAPTER IV / Part Two. Only whole, short lines count, so a
 * sentence that mentions "第三章" is not taken for a heading.
 */
object ChapterDetector {
    private const val NUM = "[0-9０-９零〇一二三四五六七八九十百千万两壹贰叁肆伍陆柒捌玖拾佰仟]+"
    private val chapterZh = Regex("^(?:正文\\s*)?第\\s*" + NUM + "\\s*[章节回话集幕](?:[\\s:：、.．\\-—·]+.{0,40}|[^，。,.!?！？]{0,30})?$")
    private val volumeZh = Regex("^(?:第\\s*" + NUM + "\\s*[卷部篇]|卷\\s*" + NUM + ")(?:[\\s:：、.．\\-—·]+.{0,40}|[^，。,.!?！？]{0,30})?$")
    private val specialZh = Regex("^(?:序章|序言|序幕|楔子|引子|引言|前言|尾声|后记|终章|大结局|完本感言|番外(?:篇)?)(?:[\\s:：、.．\\-—·]*.{0,30})?$")
    private val chapterEn = Regex("^(?:chapter|ch\\.)\\s+(?:[0-9]+|[ivxlcdm]+|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|[a-z]+-[a-z]+|[a-z]+teen|[a-z]+ty)\\b[\\s:.\\-—]*.{0,60}$", RegexOption.IGNORE_CASE)
    private val volumeEn = Regex("^(?:part|book|volume|vol\\.)\\s+(?:[0-9]+|[ivxlcdm]+|one|two|three|four|five|six|seven|eight|nine|ten)\\b[\\s:.\\-—]*.{0,60}$", RegexOption.IGNORE_CASE)
    private val specialEn = Regex("^(?:prologue|epilogue|preface|afterword|interlude)\\b.{0,40}$", RegexOption.IGNORE_CASE)

    fun classify(line: String): Boolean? {
        val t = line.trim { it.isWhitespace() || it == '\u3000' || it == '\uFEFF' }
        if (t.isEmpty() || t.length > 50) return null
        return when {
            volumeZh.matches(t) || volumeEn.matches(t) -> true
            chapterZh.matches(t) || specialZh.matches(t) || chapterEn.matches(t) || specialEn.matches(t) -> false
            else -> null
        }
    }

    fun detect(text: String): List<ChapterMark> {
        val out = ArrayList<ChapterMark>()
        var i = 0
        val n = text.length
        while (i < n) {
            var e = text.indexOf('\n', i)
            if (e < 0) e = n
            val line = text.substring(i, e).trimEnd('\r')
            if (line.length <= 60) {
                val vol = classify(line)
                if (vol != null) out.add(ChapterMark(clean(line), i, e, vol))
            }
            i = e + 1
        }
        // A real table of contents has at least two headings; one match is more likely a sentence.
        val chapters = out.count { !it.volume }
        if (chapters < 2 && out.size < 3) return emptyList()
        return dropTocDuplicates(out, text)
    }

    /**
     * Many txt files start with a list of chapter titles (a table of contents) and then the chapters.
     * Headings with almost no text before the next heading, whose title appears again later, belong to
     * that list and are dropped.
     */
    private fun dropTocDuplicates(marks: List<ChapterMark>, text: String): List<ChapterMark> {
        if (marks.size < 4) return marks
        val keep = ArrayList<ChapterMark>()
        for ((k, m) in marks.withIndex()) {
            val next = marks.getOrNull(k + 1)
            val gap = (next?.start ?: text.length) - m.end
            val repeated = marks.drop(k + 1).any { it.title == m.title }
            if (gap < 4 && repeated && !m.volume) continue
            keep.add(m)
        }
        return if (keep.count { !it.volume } >= 2) keep else marks
    }

    fun clean(line: String): String =
        line.trim { it.isWhitespace() || it == '\u3000' || it == '\uFEFF' }.replace(Regex("\\s+"), " ")
}

/** Builds a [Book] out of plain text: chapters, paragraphs and a table of contents. */
object TxtBook {
    /** Without chapter headings the text is cut into parts of about this many characters. */
    const val PART_CHARS = 30_000

    fun build(text: String, title: String): Book {
        val marks = ChapterDetector.detect(text)
        val chapters = ArrayList<Chapter>()
        val toc = ArrayList<TocItem>()
        val hasVolumes = marks.any { it.volume }
        if (marks.isEmpty()) {
            val parts = splitParts(text)
            parts.forEachIndexed { k, part ->
                val name = if (parts.size == 1) title else "第 " + (k + 1) + " 部分"
                chapters.add(Chapter(name, paragraphs(part)))
                toc.add(TocItem(name, k, 0, 0))
            }
            return Book(title, null, chapters.ifEmpty { listOf(Chapter(title, emptyList())) }, toc)
        }
        val before = text.substring(0, marks.first().start)
        if (before.isNotBlank()) {
            chapters.add(Chapter("开头", paragraphs(before)))
            toc.add(TocItem("开头", 0, 0, 0))
        }
        for ((k, m) in marks.withIndex()) {
            val bodyEnd = marks.getOrNull(k + 1)?.start ?: text.length
            val body = if (m.end < bodyEnd) text.substring(m.end, bodyEnd) else ""
            val blocks = ArrayList<BookBlock>()
            blocks.add(BookBlock.Text(m.title, heading = if (m.volume) 1 else 2, align = if (m.volume) 1 else 0))
            blocks.addAll(paragraphs(body))
            // A volume heading followed straight by a chapter heading: keep the volume as its own short chapter.
            chapters.add(Chapter(m.title, blocks))
            toc.add(TocItem(m.title, chapters.size - 1, 0, if (hasVolumes && !m.volume) 1 else 0))
        }
        return Book(title, null, chapters, toc)
    }

    fun paragraphs(text: String): List<BookBlock> {
        val out = ArrayList<BookBlock>()
        for (raw in text.split('\n')) {
            val t = raw.trim { it.isWhitespace() || it == '\u3000' || it == '\uFEFF' }
            if (t.isNotEmpty()) out.add(BookBlock.Text(t))
        }
        return out
    }

    fun splitParts(text: String): List<String> {
        if (text.length <= PART_CHARS * 3 / 2) return listOf(text)
        val out = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            var e = (i + PART_CHARS).coerceAtMost(text.length)
            if (e < text.length) {
                val nl = text.indexOf('\n', e)
                e = if (nl in e until (e + 5000)) nl + 1 else e
            }
            out.add(text.substring(i, e))
            i = e
        }
        return out
    }
}

/** A piece of text to read aloud and where it sits in the chapter. */
data class Utterance(val block: Int, val start: Int, val end: Int, val text: String)

/** Splits a chapter into sentence-sized pieces for text-to-speech. */
object Sentences {
    private const val MAX = 280
    private val enders = setOf('。', '！', '？', '!', '?', '；', ';', '…', '\n')

    fun split(blocks: List<BookBlock>, from: BookPos? = null): List<Utterance> {
        val out = ArrayList<Utterance>()
        for ((bi, b) in blocks.withIndex()) {
            if (from != null && bi < from.block) continue
            val text = (b as? BookBlock.Text)?.text ?: continue
            var i = if (from != null && bi == from.block) from.offset.coerceIn(0, text.length) else 0
            while (i < text.length) {
                var e = i
                while (e < text.length && e - i < MAX) {
                    val c = text[e]
                    e++
                    if (c in enders) {
                        // keep closing quotes with the sentence
                        while (e < text.length && text[e] in "”’\"」』）)") e++
                        break
                    }
                }
                if (e - i >= MAX) {
                    // no sentence end: cut at a comma or space if there is one
                    val cut = text.lastIndexOfAny(charArrayOf('，', ',', '、', ' '), e - 1)
                    if (cut > i + MAX / 3) e = cut + 1
                }
                val piece = text.substring(i, e)
                if (piece.isNotBlank()) out.add(Utterance(bi, i, e, piece.trim()))
                i = e
            }
        }
        return out
    }
}

/** Where read-aloud starts: the sentence that contains a position. */
object ReadStart {
    private val enders = setOf('。', '！', '？', '!', '?', '；', ';', '…', '\n')

    /** Start offset of the sentence containing [offset] in [text] (offset itself if it starts a sentence). */
    fun sentenceStart(text: String, offset: Int): Int {
        var i = offset.coerceIn(0, text.length)
        // A position right after a sentence end belongs to the next sentence.
        while (i > 0 && text[i - 1].isWhitespace()) i--
        if (i > 0 && (text[i - 1] in enders || (i > 1 && text[i - 1] in "”’\"」』）)" && text[i - 2] in enders))) return offset.coerceIn(0, text.length)
        var k = i
        while (k > 0) {
            val c = text[k - 1]
            if (c in enders) break
            k--
        }
        while (k < i && (text[k].isWhitespace() || text[k] in "“‘\"「『（(")) k++
        return k
    }

    /** The sentence start for [pos], or the first text after it when [pos] is on a picture. */
    fun forPos(blocks: List<BookBlock>, pos: BookPos): BookPos {
        val b = blocks.getOrNull(pos.block)
        if (b is BookBlock.Text && b.text.isNotBlank()) return BookPos(pos.chapter, pos.block, sentenceStart(b.text, pos.offset))
        for (i in pos.block until blocks.size) {
            val t = blocks[i] as? BookBlock.Text ?: continue
            if (t.text.isNotBlank()) return BookPos(pos.chapter, i, 0)
        }
        return pos
    }

    /** Start of the paragraph [block]. */
    fun paragraph(blocks: List<BookBlock>, chapter: Int, block: Int): BookPos {
        val b = block.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
        return forPos(blocks, BookPos(chapter, b, 0))
    }
}
