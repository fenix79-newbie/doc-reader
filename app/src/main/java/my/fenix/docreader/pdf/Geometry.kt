package my.fenix.docreader.pdf

/** A point in normalized display coordinates: 0..1 across and down the page as it is shown. */
data class NPoint(val x: Float, val y: Float)

/** A rectangle in normalized display coordinates (top < bottom). */
data class NRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    fun contains(p: NPoint, slop: Float = 0f): Boolean =
        p.x >= left - slop && p.x <= right + slop && p.y >= top - slop && p.y <= bottom + slop

    fun offset(dx: Float, dy: Float) = NRect(left + dx, top + dy, right + dx, bottom + dy)

    companion object {
        fun of(a: NPoint, b: NPoint) = NRect(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))
    }
}

/** A point in PDF user space (points, origin bottom-left of the unrotated page). */
data class UPoint(val x: Float, val y: Float)

/** The visible page box (CropBox) and its /Rotate value. */
data class PageBox(val llx: Float, val lly: Float, val urx: Float, val ury: Float, val rotation: Int) {
    val width: Float get() = urx - llx
    val height: Float get() = ury - lly
    val rot: Int get() = ((rotation % 360) + 360) % 360 / 90 * 90

    /** Size of the page as it is displayed, in points. */
    val displayWidth: Float get() = if (rot == 90 || rot == 270) height else width
    val displayHeight: Float get() = if (rot == 90 || rot == 270) width else height
}

/**
 * Maps between normalized display coordinates and PDF user space for any /Rotate.
 * A viewer turns the page clockwise by /Rotate before showing it.
 */
object PageGeometry {
    fun toUser(box: PageBox, p: NPoint): UPoint {
        val u = p.x
        val v = p.y
        val w = box.width
        val h = box.height
        return when (box.rot) {
            90 -> UPoint(box.llx + v * w, box.lly + u * h)
            180 -> UPoint(box.llx + (1 - u) * w, box.lly + v * h)
            270 -> UPoint(box.llx + (1 - v) * w, box.lly + (1 - u) * h)
            else -> UPoint(box.llx + u * w, box.lly + (1 - v) * h)
        }
    }

    fun toDisplay(box: PageBox, p: UPoint): NPoint {
        val a = (p.x - box.llx) / box.width
        val b = (p.y - box.lly) / box.height
        return when (box.rot) {
            90 -> NPoint(b, a)
            180 -> NPoint(1 - a, b)
            270 -> NPoint(1 - b, 1 - a)
            else -> NPoint(a, 1 - b)
        }
    }

    /**
     * QuadPoints for a text markup, in the order readers expect: top-left, top-right,
     * bottom-left, bottom-right of the text as displayed.
     */
    fun quad(box: PageBox, r: NRect): FloatArray {
        val tl = toUser(box, NPoint(r.left, r.top))
        val tr = toUser(box, NPoint(r.right, r.top))
        val bl = toUser(box, NPoint(r.left, r.bottom))
        val br = toUser(box, NPoint(r.right, r.bottom))
        return floatArrayOf(tl.x, tl.y, tr.x, tr.y, bl.x, bl.y, br.x, br.y)
    }

    /** Bounding box in user space: [llx, lly, urx, ury]. */
    fun userBounds(box: PageBox, r: NRect): FloatArray {
        val pts = listOf(
            toUser(box, NPoint(r.left, r.top)),
            toUser(box, NPoint(r.right, r.top)),
            toUser(box, NPoint(r.left, r.bottom)),
            toUser(box, NPoint(r.right, r.bottom)),
        )
        return floatArrayOf(pts.minOf { it.x }, pts.minOf { it.y }, pts.maxOf { it.x }, pts.maxOf { it.y })
    }

    /**
     * Affine matrix (a b c d e f) that draws a unit image so it appears upright inside [r] on the
     * displayed page, whatever the page rotation.
     */
    fun imageMatrix(box: PageBox, r: NRect): FloatArray {
        val bl = toUser(box, NPoint(r.left, r.bottom))
        val br = toUser(box, NPoint(r.right, r.bottom))
        val tl = toUser(box, NPoint(r.left, r.top))
        return floatArrayOf(br.x - bl.x, br.y - bl.y, tl.x - bl.x, tl.y - bl.y, bl.x, bl.y)
    }

    /** Converts a length given as a fraction of the displayed page width into points. */
    fun widthToPoints(box: PageBox, fraction: Float): Float = fraction * box.displayWidth
}

/** Finds case-insensitive occurrences of [query] in [text]. Returns start indexes. */
object TextSearch {
    fun find(text: String, query: String, limit: Int = 10_000): List<Int> {
        if (query.isEmpty() || text.length < query.length) return emptyList()
        val out = ArrayList<Int>()
        var i = 0
        val q = query
        while (i <= text.length - q.length && out.size < limit) {
            if (text.regionMatches(i, q, 0, q.length, ignoreCase = true)) {
                out.add(i)
                i += q.length
            } else {
                i++
            }
        }
        return out
    }

    /** A short excerpt around a match for the results list. */
    fun snippet(text: String, start: Int, length: Int, radius: Int = 18): String {
        val a = (start - radius).coerceAtLeast(0)
        val b = (start + length + radius).coerceAtMost(text.length)
        val core = text.substring(a, b).replace('\n', ' ').replace('\r', ' ')
        return (if (a > 0) "…" else "") + core + (if (b < text.length) "…" else "")
    }
}
