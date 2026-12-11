package my.fenix.docreader.pdf

enum class MarkupType(val label: String) { HIGHLIGHT("高亮"), UNDERLINE("下划线"), STRIKE("删除线") }

enum class StampKind { SIGNATURE, IMAGE, TEXT, DATE }

/** Annotations made in this session, kept in normalized display coordinates until saved. */
sealed class PdfMark {
    abstract val id: Long
    abstract val page: Int

    data class Markup(
        override val id: Long,
        override val page: Int,
        val type: MarkupType,
        val rects: List<NRect>,
        val color: Int,
        val text: String,
    ) : PdfMark()

    data class Ink(
        override val id: Long,
        override val page: Int,
        val strokes: List<List<NPoint>>,
        val color: Int,
        /** Stroke width as a fraction of the displayed page width. */
        val width: Float,
    ) : PdfMark()

    data class Note(
        override val id: Long,
        override val page: Int,
        val at: NPoint,
        val text: String,
    ) : PdfMark()

    /** A PNG drawn onto the page: handwritten signature, inserted picture, text box or date. */
    data class Stamp(
        override val id: Long,
        override val page: Int,
        val rect: NRect,
        val png: String,
        val kind: StampKind,
        val label: String,
    ) : PdfMark()
}

object MarkColors {
    const val HIGHLIGHT = 0xFFFFD54F.toInt()
    const val UNDERLINE = 0xFF1E88E5.toInt()
    const val STRIKE = 0xFFE53935.toInt()
    const val INK_DEFAULT = 0xFF1A237E.toInt()

    fun forType(t: MarkupType) = when (t) {
        MarkupType.HIGHLIGHT -> HIGHLIGHT
        MarkupType.UNDERLINE -> UNDERLINE
        MarkupType.STRIKE -> STRIKE
    }
}

/** Merges per-character boxes into one box per text line, which is what markups need. */
object LineRects {
    fun merge(boxes: List<NRect>, lineTolerance: Float = 0.5f): List<NRect> {
        val out = ArrayList<NRect>()
        for (b in boxes) {
            if (b.width <= 0f || b.height <= 0f) continue
            val last = out.lastOrNull()
            if (last != null) {
                val overlap = minOf(last.bottom, b.bottom) - maxOf(last.top, b.top)
                val minH = minOf(last.height, b.height)
                if (overlap > minH * lineTolerance) {
                    out[out.size - 1] = NRect(minOf(last.left, b.left), minOf(last.top, b.top), maxOf(last.right, b.right), maxOf(last.bottom, b.bottom))
                    continue
                }
            }
            out.add(b)
        }
        return out
    }
}
