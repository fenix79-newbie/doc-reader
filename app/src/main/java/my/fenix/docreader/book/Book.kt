package my.fenix.docreader.book

/** Bold / italic range inside a text block, in characters of [BookBlock.Text.text]. */
data class StyleSpan(val start: Int, val end: Int, val bold: Boolean = false, val italic: Boolean = false)

/** One block of a book: a paragraph (or heading) of text, or a picture. Shared by txt novels and EPUB. */
sealed class BookBlock {
    abstract val anchors: List<String>

    data class Text(
        val text: String,
        val spans: List<StyleSpan> = emptyList(),
        /** 0 = body text, 1..6 = heading level. */
        val heading: Int = 0,
        /** 0 = start, 1 = centre, 2 = end. */
        val align: Int = 0,
        override val anchors: List<String> = emptyList(),
        /** Preformatted: keep line breaks and spaces, no first-line indent. */
        val pre: Boolean = false,
    ) : BookBlock()

    /** [path] is the picture's path inside the book (EPUB zip entry). */
    data class Image(val path: String, val alt: String, override val anchors: List<String> = emptyList()) : BookBlock()
}

data class Chapter(val title: String, val blocks: List<BookBlock>, val href: String = "")

/** Table of contents entry: points at a chapter and a block in it. */
data class TocItem(val title: String, val chapter: Int, val block: Int, val depth: Int)

data class Book(val title: String, val author: String?, val chapters: List<Chapter>, val toc: List<TocItem>) {
    val totalChars: Long by lazy { chapters.sumOf { c -> c.blocks.sumOf { (it as? BookBlock.Text)?.text?.length?.toLong() ?: 1L } } }

    private fun len(b: BookBlock): Long = (b as? BookBlock.Text)?.text?.length?.toLong() ?: 1L

    /** chars before each chapter, and chars before each block inside its chapter (built once). */
    private val chapterStart: LongArray by lazy {
        val a = LongArray(chapters.size + 1)
        for (i in chapters.indices) a[i + 1] = a[i] + chapters[i].blocks.sumOf { len(it) }
        a
    }
    private val blockStart: Array<LongArray> by lazy {
        Array(chapters.size) { ci ->
            val bl = chapters[ci].blocks
            val a = LongArray(bl.size + 1)
            for (i in bl.indices) a[i + 1] = a[i] + len(bl[i])
            a
        }
    }

    /** 0..1 progress of a position, by characters. O(1): it runs on every page draw. */
    fun progress(pos: BookPos): Float {
        if (totalChars <= 0) return 0f
        val ch = chapters.getOrNull(pos.chapter) ?: return 1f
        val b = pos.block.coerceIn(0, ch.blocks.size)
        val n = chapterStart[pos.chapter] + blockStart[pos.chapter][b] + pos.offset
        return (n.toDouble() / totalChars).toFloat().coerceIn(0f, 1f)
    }

    /** Keeps a stored position inside the book (it may have changed since). */
    fun clamp(pos: BookPos): BookPos {
        if (chapters.isEmpty()) return BookPos(0, 0, 0)
        val c = pos.chapter.coerceIn(0, chapters.size - 1)
        val blocks = chapters[c].blocks
        if (blocks.isEmpty()) return BookPos(c, 0, 0)
        val b = pos.block.coerceIn(0, blocks.size - 1)
        val len = (blocks[b] as? BookBlock.Text)?.text?.length ?: 0
        return BookPos(c, b, pos.offset.coerceIn(0, len))
    }

    /** The TOC entry the position is in (last entry at or before it). */
    fun tocIndexAt(pos: BookPos): Int {
        var best = -1
        for ((i, t) in toc.withIndex()) {
            if (t.chapter < pos.chapter || (t.chapter == pos.chapter && t.block <= pos.block)) best = i
        }
        return best
    }
}

/** A reading position: chapter, block in the chapter, character offset in the block. */
data class BookPos(val chapter: Int, val block: Int, val offset: Int) : Comparable<BookPos> {
    fun encode(): String = "b:$chapter:$block:$offset"

    override fun compareTo(other: BookPos): Int =
        compareValuesBy(this, other, { it.chapter }, { it.block }, { it.offset })

    companion object {
        fun decode(s: String?): BookPos? {
            val p = s?.takeIf { it.startsWith("b:") }?.removePrefix("b:")?.split(':') ?: return null
            if (p.size != 3) return null
            val n = p.map { it.toIntOrNull() ?: return null }
            if (n.any { it < 0 }) return null
            return BookPos(n[0], n[1], n[2])
        }
    }
}
