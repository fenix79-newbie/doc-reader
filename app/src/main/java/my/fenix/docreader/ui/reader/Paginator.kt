package my.fenix.docreader.ui.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.LruCache
import my.fenix.docreader.book.BookBlock
import my.fenix.docreader.book.BookPos
import my.fenix.docreader.book.EpubBook

/** Everything that changes how text is laid out. */
data class ReaderStyle(
    val textSizePx: Float,
    val lineSpacing: Float,
    val typeface: Typeface,
    val textColor: Int,
    val indent: Boolean,
    val paraGapPx: Float,
    /** false = faster line breaking (long txt chapters); true = optimal breaks. */
    val highQuality: Boolean = true,
)

sealed class Piece {
    abstract val block: Int
    abstract val top: Float

    /** Lines [lineStart, lineEnd) of [layout], drawn with their first line at [top]. */
    class TextPiece(override val block: Int, val layout: StaticLayout, val lineStart: Int, val lineEnd: Int, override val top: Float) : Piece() {
        val height: Float get() = (layout.getLineBottom(lineEnd - 1) - layout.getLineTop(lineStart)).toFloat()
    }

    class ImagePiece(override val block: Int, val bitmap: Bitmap?, val left: Float, override val top: Float, val width: Float, val height: Float, val alt: String) : Piece()
}

class ReaderPage(val pieces: List<Piece>, val start: BookPos)

/** Decoded pictures of an EPUB, shared by pagination and drawing. */
class ReaderImages(private val epub: EpubBook?) {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 10).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    @Synchronized
    fun bitmap(path: String, maxW: Int, maxH: Int): Bitmap? {
        val key = path + "@" + maxW
        cache.get(key)?.let { return it }
        val bytes = runCatching { epub?.image(path) }.getOrNull() ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= maxW && o.outHeight / (sample * 2) >= maxH / 2) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        cache.put(key, bmp)
        return bmp
    }

    fun clear() = cache.evictAll()
}

object Paginator {
    /**
     * The text position under a point on [page]. [x], [y] are relative to the text area
     * (inside the margins). Returns the block and the character offset, or null if the page has no text.
     */
    fun hit(page: ReaderPage, x: Float, y: Float): BookPos? {
        val texts = page.pieces.filterIsInstance<Piece.TextPiece>()
        if (texts.isEmpty()) return null
        val piece = texts.firstOrNull { y >= it.top && y < it.top + it.height }
            ?: texts.minByOrNull { if (y < it.top) it.top - y else y - (it.top + it.height) }!!
        val lt = piece.layout.getLineTop(piece.lineStart).toFloat()
        val localY = (y - piece.top + lt).coerceIn(lt, piece.layout.getLineBottom(piece.lineEnd - 1) - 1f)
        val line = piece.layout.getLineForVertical(localY.toInt()).coerceIn(piece.lineStart, piece.lineEnd - 1)
        val off = piece.layout.getOffsetForHorizontal(line, x.coerceAtLeast(0f))
        return BookPos(page.start.chapter, piece.block, off)
    }

    fun layout(b: BookBlock.Text, style: ReaderStyle, width: Int): StaticLayout {
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            textSize = style.textSizePx
            color = style.textColor
            typeface = style.typeface
        }
        val s = SpannableString(b.text)
        for (sp in b.spans) {
            val a = sp.start.coerceIn(0, b.text.length)
            val e = sp.end.coerceIn(a, b.text.length)
            val f = (if (sp.bold) Typeface.BOLD else 0) or (if (sp.italic) Typeface.ITALIC else 0)
            if (e > a && f != 0) s.setSpan(StyleSpan(f), a, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (b.heading > 0) {
            val k = when (b.heading) { 1 -> 1.45f; 2 -> 1.3f; 3 -> 1.18f; else -> 1.08f }
            s.setSpan(RelativeSizeSpan(k), 0, s.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
            s.setSpan(StyleSpan(Typeface.BOLD), 0, s.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        } else if (style.indent && !b.pre && b.align == 0) {
            s.setSpan(LeadingMarginSpan.Standard((style.textSizePx * 2).toInt(), 0), 0, s.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        }
        val align = when (b.align) { 1 -> Layout.Alignment.ALIGN_CENTER; 2 -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL }
        return StaticLayout.Builder.obtain(s, 0, s.length, paint, width.coerceAtLeast(20))
            .setAlignment(align)
            .setLineSpacing(0f, style.lineSpacing)
            .setIncludePad(false)
            .setBreakStrategy(if (style.highQuality) Layout.BREAK_STRATEGY_HIGH_QUALITY else Layout.BREAK_STRATEGY_SIMPLE)
            .build()
    }

    /** Cuts one chapter into pages of [width]×[height] pixels. */
    fun paginate(chapter: Int, blocks: List<BookBlock>, width: Int, height: Int, style: ReaderStyle, images: ReaderImages): List<ReaderPage> {
        val pages = ArrayList<ReaderPage>()
        var pieces = ArrayList<Piece>()
        var start: BookPos? = null
        var y = 0f
        fun flush() {
            if (pieces.isNotEmpty()) pages.add(ReaderPage(pieces, start ?: BookPos(chapter, 0, 0)))
            pieces = ArrayList()
            start = null
            y = 0f
        }
        for ((bi, b) in blocks.withIndex()) {
            when (b) {
                is BookBlock.Text -> {
                    val l = layout(b, style, width)
                    val gapBefore = if (b.heading > 0 && y > 0f) style.paraGapPx * 2 else 0f
                    if (b.heading > 0 && y > 0f && y + gapBefore + l.getLineBottom(0) > height) flush() else y += gapBefore
                    var line = 0
                    while (line < l.lineCount) {
                        val top = l.getLineTop(line).toFloat()
                        var n = 0
                        while (line + n < l.lineCount && l.getLineBottom(line + n) - top <= height - y) n++
                        if (n == 0) {
                            if (y > 0f) { flush(); continue }
                            n = 1
                        }
                        if (start == null) start = BookPos(chapter, bi, l.getLineStart(line))
                        val piece = Piece.TextPiece(bi, l, line, line + n, y)
                        pieces.add(piece)
                        y += piece.height
                        line += n
                        if (line < l.lineCount) flush()
                    }
                    y += if (b.heading > 0) style.paraGapPx * 1.5f else style.paraGapPx
                }
                is BookBlock.Image -> {
                    val bmp = images.bitmap(b.path, width, height)
                    val w0 = bmp?.width?.toFloat() ?: width.toFloat()
                    val h0 = bmp?.height?.toFloat() ?: (style.textSizePx * 3)
                    val k = minOf(width / w0, height / h0, 2.5f)
                    val w = w0 * k
                    val h = h0 * k
                    if (y > 0f && y + h > height) flush()
                    if (start == null) start = BookPos(chapter, bi, 0)
                    pieces.add(Piece.ImagePiece(bi, bmp, (width - w) / 2f, y, w, h, b.alt))
                    y += h + style.paraGapPx
                }
            }
        }
        flush()
        if (pages.isEmpty()) pages.add(ReaderPage(emptyList(), BookPos(chapter, 0, 0)))
        return pages
    }

    /** The page showing [pos]: the last page that starts at or before it (binary search). */
    fun pageOf(pages: List<ReaderPage>, pos: BookPos): Int {
        var lo = 0
        var hi = pages.size - 1
        var k = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (pages[mid].start <= pos) { k = mid; lo = mid + 1 } else hi = mid - 1
        }
        return k
    }
}

/**
 * Paginated chapters kept in memory (least recently used). Page breaks are computed once per chapter
 * for one style and size; neighbours are computed ahead so turning back or across a chapter is a lookup.
 */
class PageCache(private val maxChapters: Int = 6, private val compute: (Int) -> List<ReaderPage>) {
    private val map = object : LinkedHashMap<Int, List<ReaderPage>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, List<ReaderPage>>?) = size > maxChapters
    }

    @get:Synchronized var computeCount = 0
        private set

    @Synchronized fun peek(chapter: Int): List<ReaderPage>? = map[chapter]

    /** Cached pages, or computes them on the calling thread (call from a background thread). */
    fun get(chapter: Int): List<ReaderPage> {
        peek(chapter)?.let { return it }
        val pages = compute(chapter)
        synchronized(this) { map[chapter] = pages; computeCount++ }
        return pages
    }

    /** Fills the cache around [chapter]: next, previous, then one more ahead. */
    fun prefetch(chapter: Int, lastChapter: Int) {
        for (c in intArrayOf(chapter + 1, chapter - 1, chapter + 2)) if (c in 0..lastChapter) get(c)
    }
}
