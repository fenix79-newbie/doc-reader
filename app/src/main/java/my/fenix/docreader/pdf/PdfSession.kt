package my.fenix.docreader.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import io.legere.pdfiumandroid.PdfDocument
import io.legere.pdfiumandroid.PdfPasswordException
import io.legere.pdfiumandroid.PdfiumCore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

data class TocEntry(val title: String, val page: Int, val depth: Int)

data class PageLink(val rect: NRect, val page: Int?, val uri: String?)

data class SearchHit(val page: Int, val start: Int, val length: Int, val rects: List<NRect>, val snippet: String)

class WrongPasswordException : Exception()

/**
 * One open PDF in PDFium. All native calls go through a single thread, which keeps PDFium safe and
 * lets rendering and searching interleave page by page.
 */
class PdfSession private constructor(
    private val core: PdfiumCore,
    private val doc: PdfDocument,
    private val pfd: ParcelFileDescriptor,
    val file: File,
    /** Held only while the document is open, for saving. Never written anywhere. */
    val password: String?,
    val pageCount: Int,
    /** Width / height of each page as displayed. */
    val aspect: FloatArray,
) : Closeable {
    @Volatile
    private var closed = false

    suspend fun <T> onPdf(block: () -> T): T = withContext(pdfThread) {
        // A request that was cancelled while it waited (the user pinched or scrolled on) never runs.
        ensureActive()
        check(!closed) { "closed" }
        block()
    }

    /** Renders the whole page into a [width] x [height] bitmap. */
    suspend fun render(page: Int, width: Int, height: Int): Bitmap = onPdf {
        val bmp = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.WHITE)
        doc.openPage(page).use { p -> p.renderPageBitmap(bmp, 0, 0, width, height, true) }
        bmp
    }

    /** Renders the part [left, top, width x height] of the page scaled to [fullW] x [fullH]. */
    suspend fun renderRegion(page: Int, fullW: Int, fullH: Int, left: Int, top: Int, width: Int, height: Int): Bitmap = onPdf {
        val bmp = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        bmp.eraseColor(android.graphics.Color.WHITE)
        doc.openPage(page).use { p -> p.renderPageBitmap(bmp, -left, -top, fullW, fullH, true) }
        bmp
    }

    /** Displayed page width in points (rotation applied). */
    suspend fun pageWidthPoints(page: Int): Float = onPdf {
        doc.openPage(page).use { p -> p.getPageWidthPoint().toFloat().takeIf { it > 0f } ?: 595f }
    }

    suspend fun toc(): List<TocEntry> = onPdf {
        val out = ArrayList<TocEntry>()
        fun walk(list: List<PdfDocument.Bookmark>, depth: Int) {
            for (b in list) {
                if (out.size > 5000) return
                out.add(TocEntry(b.title?.trim().orEmpty().ifEmpty { "（无标题）" }, b.pageIdx.toInt().coerceIn(0, pageCount - 1), depth))
                if (depth < 12) walk(b.children, depth + 1)
            }
        }
        walk(doc.getTableOfContents(), 0)
        out
    }

    suspend fun links(page: Int): List<PageLink> = onPdf {
        doc.openPage(page).use { p ->
            val dims = deviceDims(page)
            p.getPageLinks().mapNotNull { l ->
                val r = toNormalized(p, dims, l.bounds) ?: return@mapNotNull null
                PageLink(r, l.destPageIdx, l.uri?.takeIf { it.isNotBlank() })
            }
        }
    }

    /** Text of a page, one char per PDFium character index. */
    suspend fun pageText(page: Int): String = onPdf {
        doc.openPage(page).use { p ->
            p.openTextPage().use { t ->
                val n = t.textPageCountChars()
                if (n <= 0) "" else t.textPageGetText(0, n).orEmpty()
            }
        }
    }

    suspend fun rangeRects(page: Int, start: Int, count: Int): List<NRect> = onPdf {
        doc.openPage(page).use { p ->
            p.openTextPage().use { t -> rectsOf(p, t, page, start, count) }
        }
    }

    private fun rectsOf(p: io.legere.pdfiumandroid.PdfPage, t: io.legere.pdfiumandroid.PdfTextPage, page: Int, start: Int, count: Int): List<NRect> {
        if (count <= 0) return emptyList()
        val dims = deviceDims(page)
        val n = t.textPageCountRects(start, count)
        val out = ArrayList<NRect>()
        for (i in 0 until n) {
            val r = t.textPageGetRect(i) ?: continue
            toNormalized(p, dims, r)?.let { out.add(it) }
        }
        return LineRects.merge(out)
    }

    /** Character index nearest to a normalized point, or -1. */
    suspend fun charIndexAt(page: Int, point: NPoint, tolerancePt: Double = 12.0): Int = onPdf {
        doc.openPage(page).use { p ->
            val dims = deviceDims(page)
            val dx = (point.x * dims.first).toInt()
            val dy = (point.y * dims.second).toInt()
            val pt = p.mapDeviceCoordsToPage(0, 0, dims.first, dims.second, 0, dx, dy)
            p.openTextPage().use { t -> t.textPageGetCharIndexAtPos(pt.x.toDouble(), pt.y.toDouble(), tolerancePt, tolerancePt) }
        }
    }

    suspend fun search(page: Int, query: String): List<SearchHit> = onPdf {
        doc.openPage(page).use { p ->
            p.openTextPage().use { t ->
                val n = t.textPageCountChars()
                if (n <= 0) return@use emptyList<SearchHit>()
                val text = t.textPageGetText(0, n).orEmpty()
                TextSearch.find(text, query, 500).map { s ->
                    SearchHit(page, s, query.length, rectsOf(p, t, page, s, query.length), TextSearch.snippet(text, s, query.length))
                }
            }
        }
    }

    /** A virtual device size for coordinate mapping, large enough for sub-pixel precision. */
    private fun deviceDims(page: Int): Pair<Int, Int> {
        val a = aspect[page].takeIf { it > 0f } ?: 0.707f
        val w = 10_000
        return w to (w / a).toInt().coerceAtLeast(1)
    }

    private fun toNormalized(p: io.legere.pdfiumandroid.PdfPage, dims: Pair<Int, Int>, r: RectF): NRect? {
        val a = p.mapPageCoordsToDevice(0, 0, dims.first, dims.second, 0, r.left.toDouble(), r.top.toDouble())
        val b = p.mapPageCoordsToDevice(0, 0, dims.first, dims.second, 0, r.right.toDouble(), r.bottom.toDouble())
        val w = dims.first.toFloat()
        val h = dims.second.toFloat()
        val rect = NRect(minOf(a.x, b.x) / w, minOf(a.y, b.y) / h, maxOf(a.x, b.x) / w, maxOf(a.y, b.y) / h)
        return rect.takeIf { it.width > 0f || it.height > 0f }
    }

    /**
     * Marks the session closed at once and closes the native document on the PDF thread, after any
     * render that is already running, so a reload never frees a document PDFium is still drawing.
     */
    override fun close() {
        if (closed) return
        closed = true
        CoroutineScope(pdfThread).launch {
            runCatching { doc.close() }
            runCatching { pfd.close() }
        }
    }

    companion object {
        @OptIn(ExperimentalCoroutinesApi::class)
        private val pdfThread: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

        @Volatile
        private var coreInstance: PdfiumCore? = null

        private fun core(context: Context): PdfiumCore =
            coreInstance ?: synchronized(this) { coreInstance ?: PdfiumCore(context.applicationContext).also { coreInstance = it } }

        /** Opens [file]. Throws [WrongPasswordException] when a password is needed or wrong. */
        suspend fun open(context: Context, file: File, password: String?): PdfSession = withContext(pdfThread) {
            val core = core(context)
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val doc = try {
                core.newDocument(pfd, password)
            } catch (e: PdfPasswordException) {
                pfd.close()
                throw WrongPasswordException()
            } catch (e: Exception) {
                pfd.close()
                if (e.message?.contains("password", ignoreCase = true) == true) throw WrongPasswordException()
                throw java.io.IOException("无法打开这个 PDF，文件可能已损坏。", e)
            }
            val count = doc.getPageCount()
            val aspect = FloatArray(count)
            for (i in 0 until count) {
                aspect[i] = try {
                    val size = core.getPageSize(doc, i)
                    if (size.height > 0) size.width.toFloat() / size.height else 0.707f
                } catch (_: Exception) {
                    0.707f
                }
            }
            PdfSession(core, doc, pfd, file, password, count, aspect)
        }
    }
}
