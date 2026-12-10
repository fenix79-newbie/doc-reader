package my.fenix.docreader.ui.pdf

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import my.fenix.docreader.pdf.MarkColors
import my.fenix.docreader.pdf.NPoint
import my.fenix.docreader.pdf.PdfMark
import my.fenix.docreader.pdf.LiveZoom
import my.fenix.docreader.pdf.PdfSession
import my.fenix.docreader.pdf.PxRect
import my.fenix.docreader.pdf.RenderPlan
import my.fenix.docreader.pdf.SearchHit

enum class Tool(val label: String) {
    NONE("浏览"),
    HIGHLIGHT("高亮"),
    UNDERLINE("下划线"),
    STRIKE("删除线"),
    INK("画笔"),
    NOTE("便签"),
    ERASER("橡皮擦"),
}

/** Everything the PDF screen keeps while a document is open. The password stays inside [session]. */
class PdfViewState(initial: PdfSession, cacheBytes: Int = RenderPlan.cacheBytes(Runtime.getRuntime().maxMemory(), false)) {
    /** Replaced after a save so the viewer shows the saved file. */
    var session by mutableStateOf(initial)

    /** Bumped whenever the document behind [session] changes; pages re-render but keep showing the old bitmap meanwhile. */
    var epoch by mutableIntStateOf(0)

    /** Pinch in progress: the page layer is only scaled/moved on the GPU until the zoom is committed. */
    var liveScale by mutableFloatStateOf(1f)
    var liveTx by mutableFloatStateOf(0f)
    var liveTy by mutableFloatStateOf(0f)

    val list = LazyListState()
    var zoom by mutableFloatStateOf(1f)
    var xOffset by mutableFloatStateOf(0f)
    var viewportW by mutableIntStateOf(1)
    var viewportH by mutableIntStateOf(1)

    val marks = mutableStateListOf<PdfMark>()
    val formValues = mutableStateMapOf<String, String>()
    var tool by mutableStateOf(Tool.NONE)
    var annotating by mutableStateOf(false)
    var selectedId by mutableStateOf<Long?>(null)
    var inkColor by mutableIntStateOf(MarkColors.INK_DEFAULT)
    var inkWidth by mutableFloatStateOf(0.004f)

    val hits = mutableStateListOf<SearchHit>()
    var hitIndex by mutableIntStateOf(-1)
    var searchQuery by mutableStateOf("")
    var searchProgress by mutableIntStateOf(-1)

    /** Where a note is about to be added. */
    var pendingNote by mutableStateOf<Pair<Int, NPoint>?>(null)
    var noteDraft by mutableStateOf("")
    var pendingRestore: Pair<Int, Float>? = null
    var noteEditId by mutableStateOf<Long?>(null)

    private var nextId = 1L
    fun newId(): Long = nextId++

    val dirty: Boolean get() = marks.isNotEmpty() || formValues.isNotEmpty()

    val pageCount: Int get() = session.pageCount

    /** Rendered base pages. Sized by bytes; about a quarter of the heap at most. */
    val cache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(cacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun pageWidthPx(): Float = viewportW * zoom

    fun pageHeightPx(page: Int): Float = pageWidthPx() / session.aspect[page].coerceAtLeast(0.05f)

    fun maxX(): Float = (pageWidthPx() - viewportW).coerceAtLeast(0f)

    fun currentPage(): Int = list.firstVisibleItemIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))

    /** The page that takes most of the screen, for placing new stamps. */
    fun mostVisiblePage(): Int {
        val info = list.layoutInfo
        val best = info.visibleItemsInfo.maxByOrNull { item ->
            val top = maxOf(item.offset, 0)
            val bottom = minOf(item.offset + item.size, info.viewportEndOffset)
            bottom - top
        }
        return best?.index ?: currentPage()
    }

    /** Center of the visible part of [page], in normalized page coordinates. */
    fun visibleCenter(page: Int): NPoint {
        val info = list.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == page } ?: return NPoint(0.5f, 0.5f)
        val top = maxOf(item.offset, 0)
        val bottom = minOf(item.offset + item.size, info.viewportEndOffset)
        val cy = ((top + bottom) / 2f - item.offset) / item.size
        val cx = (xOffset + viewportW / 2f) / pageWidthPx()
        return NPoint(cx.coerceIn(0f, 1f), cy.coerceIn(0f, 1f))
    }

    fun clearCache() = cache.evictAll()

    /** Turns the live (GPU-only) pinch into a real zoom change. One layout pass instead of one per finger move. */
    fun commitLive() {
        if (liveScale == 1f && liveTx == 0f && liveTy == 0f) return
        val c = RenderPlan.commit(zoom, LiveZoom(liveScale, liveTx, liveTy), xOffset, list.firstVisibleItemScrollOffset.toFloat(), viewportW)
        liveScale = 1f
        liveTx = 0f
        liveTy = 0f
        zoom = c.zoom
        xOffset = c.xOffset
        if (c.scrollDy != 0f) list.dispatchRawDelta(c.scrollDy)
    }

    /** The part of [page] on screen, in pixels of the page at the current zoom, rounded out to a grid. */
    fun visibleRect(page: Int): PxRect? {
        val info = list.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == page } ?: return null
        val pageW = pageWidthPx().toInt()
        val top = maxOf(0, -item.offset).toFloat()
        val bottom = minOf(item.size, viewportH - item.offset).toFloat()
        return RenderPlan.quantize(xOffset, top, xOffset + viewportW, bottom, pageW, item.size)
    }
}
