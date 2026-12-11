package my.fenix.docreader.pdf

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** An integer pixel rectangle in page space at some zoom. */
data class PxRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val area: Long get() = width.toLong().coerceAtLeast(0) * height.toLong().coerceAtLeast(0)
    fun contains(o: PxRect): Boolean = o.left >= left && o.top >= top && o.right <= right && o.bottom <= bottom
}

/** A sharp render of part of a page: where it sits (in pixels of a page [pageW] wide) and how wide that page was. */
data class TileSpec(val rect: PxRect, val pageW: Int)

/** Result of ending (part of) a pinch: new committed zoom and how to move the view so the pinch centre stays put. */
data class ZoomCommit(val zoom: Float, val xOffset: Float, val scrollDy: Float)

/** The live, not-yet-committed pinch: the picture is scaled by [scale] then moved by ([tx], [ty]), around the top-left corner. */
data class LiveZoom(val scale: Float, val tx: Float, val ty: Float)

/**
 * The numbers behind smooth zoom. While fingers are down the page bitmaps are only scaled on the GPU
 * ([LiveZoom]); when the gesture ends (or the scale gets far from 1) the zoom is committed once and
 * sharp tiles are rendered afterwards. Kept free of Android types so it can be unit tested.
 */
object RenderPlan {
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 6f

    fun clampZoom(z: Float): Float = z.coerceIn(MIN_ZOOM, MAX_ZOOM)

    /** Keeps zoom * live inside the allowed zoom range. */
    fun clampLive(zoom: Float, live: Float): Float = live.coerceIn(MIN_ZOOM / zoom, MAX_ZOOM / zoom)

    /** Far from 1 the GPU-scaled picture runs out of content (zoom out) or gets too blurry (zoom in): commit now. */
    fun shouldCommitMidGesture(live: Float): Boolean = live < 0.7f || live > 1.6f

    /**
     * One pinch step. [z] is this step's scale factor, [prev] and [cur] the finger centroid before and
     * after the step. The point under the fingers stays under the fingers.
     */
    fun updateLive(zoom: Float, live: LiveZoom, z: Float, prevX: Float, prevY: Float, curX: Float, curY: Float): LiveZoom {
        val newScale = clampLive(zoom, live.scale * z)
        val f = newScale / live.scale
        return LiveZoom(
            scale = newScale,
            tx = f * (live.tx - prevX) + curX,
            ty = f * (live.ty - prevY) + curY,
        )
    }

    /**
     * Applies the live zoom to the real layout. [firstItemOffset] is how far the first visible page is
     * scrolled off the top of the list, [xOffset] the horizontal scroll, both before the commit.
     */
    fun commit(zoom: Float, live: LiveZoom, xOffset: Float, firstItemOffset: Float, viewportW: Int): ZoomCommit {
        val newZoom = clampZoom(zoom * clampLive(zoom, live.scale))
        val r = newZoom / zoom
        val maxX = max(0f, viewportW * newZoom - viewportW)
        val x = (r * xOffset - live.tx).coerceIn(0f, maxX)
        val dy = (r - 1f) * firstItemOffset - live.ty
        return ZoomCommit(newZoom, x, dy)
    }

    /** Ratio for double-tap: out to fit width when zoomed in, otherwise to 2.5x. */
    fun doubleTapTarget(zoom: Float): Float = if (zoom > 1.2f) 1f else 2.5f

    /** Width of the page bitmap rendered at zoom 1. */
    fun baseWidth(viewportW: Int): Int = viewportW.coerceIn(200, 1600)

    /** Page-bitmap cache size: a fifth of the heap (an eighth on low-RAM devices), between 24 and 192 MB. */
    fun cacheBytes(maxHeapBytes: Long, lowRam: Boolean): Int {
        val share = if (lowRam) maxHeapBytes / 8 else maxHeapBytes / 5
        return share.coerceIn(24L * 1024 * 1024, 192L * 1024 * 1024).toInt()
    }

    /** The visible part of a page rounded outwards to a [step] grid, so tiny scrolls do not look like new requests. */
    fun quantize(left: Float, top: Float, right: Float, bottom: Float, pageW: Int, pageH: Int, step: Int = 16): PxRect? {
        val l = (floor(left / step) * step).toInt().coerceIn(0, pageW)
        val t = (floor(top / step) * step).toInt().coerceIn(0, pageH)
        val r = (ceil(right / step) * step).toInt().coerceIn(0, pageW)
        val b = (ceil(bottom / step) * step).toInt().coerceIn(0, pageH)
        return if (r - l < 2 || b - t < 2) null else PxRect(l, t, r, b)
    }

    /**
     * The area to render sharply: the visible part plus a margin (so short scrolls stay sharp), cut to
     * the page and shrunk to fit [maxPixels].
     */
    fun tileRect(visible: PxRect, pageW: Int, pageH: Int, marginX: Float = 0.15f, marginY: Float = 0.5f, maxPixels: Long = 6_000_000L): PxRect {
        var k = 1f
        repeat(6) {
            val dx = (visible.width * marginX * k).toInt()
            val dy = (visible.height * marginY * k).toInt()
            val r = PxRect(max(0, visible.left - dx), max(0, visible.top - dy), min(pageW, visible.right + dx), min(pageH, visible.bottom + dy))
            if (r.area <= maxPixels) return r
            k *= 0.5f
        }
        return visible
    }

    /** True when the page needs a (new) sharp tile: none yet, rendered at another zoom, or not covering what is visible. */
    fun needsNewTile(tile: TileSpec?, visible: PxRect, pageW: Int): Boolean {
        if (tile == null) return true
        if (abs(tile.pageW - pageW) > 1) return true
        return !tile.rect.contains(visible)
    }
}
