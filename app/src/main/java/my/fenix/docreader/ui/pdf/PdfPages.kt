package my.fenix.docreader.ui.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import my.fenix.docreader.data.ReadingMode
import my.fenix.docreader.pdf.LineRects
import my.fenix.docreader.pdf.MarkColors
import my.fenix.docreader.pdf.MarkEdit
import my.fenix.docreader.pdf.MarkupType
import my.fenix.docreader.pdf.NPoint
import my.fenix.docreader.pdf.NRect
import my.fenix.docreader.pdf.PageLink
import my.fenix.docreader.pdf.PdfMark
import kotlin.math.abs
import kotlin.math.roundToInt

fun readingFilter(mode: ReadingMode): ColorFilter? = when (mode) {
    ReadingMode.NIGHT -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                -0.85f, 0f, 0f, 0f, 230f,
                0f, -0.85f, 0f, 0f, 230f,
                0f, 0f, -0.85f, 0f, 230f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
    ReadingMode.SEPIA -> ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                0.75f, 0f, 0f, 0f, 52f,
                0f, 0.74f, 0f, 0f, 46f,
                0f, 0f, 0.70f, 0f, 36f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
    ReadingMode.NORMAL -> null
}

fun viewerBackground(mode: ReadingMode, dark: Boolean): Color = when (mode) {
    ReadingMode.NIGHT -> Color(0xFF000000)
    ReadingMode.SEPIA -> Color(0xFFDCCFB0)
    ReadingMode.NORMAL -> if (dark) Color(0xFF2B2B2B) else Color(0xFFDADADA)
}

/** Stamp pictures, decoded once. */
object StampImages {
    private val cache = object : android.util.LruCache<String, ImageBitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    fun get(path: String): ImageBitmap? = cache.get(path) ?: BitmapFactory.decodeFile(path)?.asImageBitmap()?.also { cache.put(path, it) }

    fun aspect(path: String): Float {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        return if (o.outHeight > 0) o.outWidth.toFloat() / o.outHeight else 2f
    }
}

@Composable
fun PdfPages(
    state: PdfViewState,
    mode: ReadingMode,
    dark: Boolean,
    onLink: (PageLink) -> Unit,
    onTextSelected: (Int, MarkupType, List<NRect>, NRect?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val filter = remember(mode) { readingFilter(mode) }
    BoxWithConstraints(Modifier.fillMaxSize().background(viewerBackground(mode, dark)).clipToBounds()) {
        val vw = constraints.maxWidth
        val vh = constraints.maxHeight
        if (state.viewportW != vw || state.viewportH != vh) {
            state.viewportW = vw
            state.viewportH = vh
        }
        val hScroll = rememberScrollableState { delta ->
            val old = state.xOffset
            state.xOffset = (state.xOffset - delta).coerceIn(0f, state.maxX())
            old - state.xOffset
        }

        fun zoomBy(factor: Float, centroid: Offset, pan: Offset) {
            val old = state.zoom
            val new = (old * factor).coerceIn(1f, 6f)
            val ratio = new / old
            val first = state.list.firstVisibleItemScrollOffset
            state.zoom = new
            state.xOffset = ((state.xOffset + centroid.x) * ratio - centroid.x - pan.x).coerceIn(0f, state.maxX())
            val dy = (first + centroid.y) * (ratio - 1f) - pan.y
            if (dy != 0f) state.list.dispatchRawDelta(dy)
        }

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    // Two fingers: zoom and pan, in every tool, before the pages see the touches.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.count { it.pressed }
                            if (pressed >= 2) {
                                val z = event.calculateZoom()
                                val pan = event.calculatePan()
                                val c = event.calculateCentroid(useCurrent = true)
                                if (z != 1f || pan != Offset.Zero) {
                                    if (z != 1f) zoomBy(z, c, Offset.Zero)
                                    if (pan != Offset.Zero) {
                                        state.xOffset = (state.xOffset - pan.x).coerceIn(0f, state.maxX())
                                        state.list.dispatchRawDelta(-pan.y)
                                    }
                                }
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { pos ->
                        if (state.tool == Tool.NONE) {
                            val target = if (state.zoom > 1.2f) 1f else 2.5f
                            zoomBy(target / state.zoom, pos, Offset.Zero)
                        }
                    })
                }
                .scrollable(hScroll, Orientation.Horizontal, enabled = state.zoom > 1.01f),
        ) {
            val pageWdp = with(density) { state.pageWidthPx().toDp() }
            LazyColumn(
                state = state.list,
                modifier = Modifier
                    .fillMaxHeight()
                    .wrapContentWidth(Alignment.Start, unbounded = true)
                    .requiredWidth(pageWdp)
                    .offset { IntOffset(-state.xOffset.roundToInt(), 0) },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.pageCount, key = { it }) { page ->
                    PageView(state, page, filter, onLink, onTextSelected)
                }
            }
        }
    }
}

@Composable
private fun PageView(
    state: PdfViewState,
    page: Int,
    filter: ColorFilter?,
    onLink: (PageLink) -> Unit,
    onTextSelected: (Int, MarkupType, List<NRect>, NRect?) -> Unit,
) {
    val density = LocalDensity.current
    val session = state.session
    val wPx = state.pageWidthPx()
    val hPx = state.pageHeightPx(page)
    val baseW = state.viewportW.coerceIn(200, 1600)
    val baseH = (baseW / session.aspect[page].coerceAtLeast(0.05f)).roundToInt().coerceIn(1, 8000)
    val key = "$page@$baseW"
    val base by produceState<Bitmap?>(state.cache.get(key), key) {
        if (value == null) {
            value = runCatching { session.render(page, baseW, baseH) }.getOrNull()?.also { state.cache.put(key, it) }
        }
    }
    // Sharp tile for the visible part when zoomed in.
    var visible by remember { mutableStateOf<Rect?>(null) }
    var tile by remember { mutableStateOf<Pair<Rect, Bitmap>?>(null) }
    val zoom = state.zoom
    LaunchedEffect(zoom, visible?.let { (it.left / 32).roundToInt() * 1000 + (it.top / 32).roundToInt() }) {
        val v = visible
        if (zoom <= 1.05f || v == null || v.width < 2f || v.height < 2f) {
            tile = null
            return@LaunchedEffect
        }
        if (tile?.first?.let { abs(it.width - v.width) < 1 && it.left == v.left && it.top == v.top } == true) return@LaunchedEffect
        delay(160)
        val left = v.left.roundToInt().coerceAtLeast(0)
        val top = v.top.roundToInt().coerceAtLeast(0)
        val w = v.width.roundToInt().coerceAtMost(wPx.roundToInt() - left).coerceAtLeast(1)
        val h = v.height.roundToInt().coerceAtMost(hPx.roundToInt() - top).coerceAtLeast(1)
        if (w.toLong() * h > 12_000_000L) return@LaunchedEffect
        val bmp = runCatching { session.renderRegion(page, wPx.roundToInt(), hPx.roundToInt(), left, top, w, h) }.getOrNull()
        if (bmp != null && state.zoom == zoom) tile = Rect(left.toFloat(), top.toFloat(), (left + w).toFloat(), (top + h).toFloat()) to bmp
    }
    val links by produceState<List<PageLink>>(emptyList(), page) {
        value = runCatching { session.links(page) }.getOrDefault(emptyList())
    }

    val wDp = with(density) { wPx.toDp() }
    val hDp = with(density) { hPx.toDp() }
    Box(
        Modifier
            .size(wDp, hDp)
            .background(Color.White)
            .onGloballyPositioned { c ->
                val bounds = c.boundsInRoot()
                val pos = c.positionInRoot()
                val r = Rect(bounds.left - pos.x, bounds.top - pos.y, bounds.right - pos.x, bounds.bottom - pos.y)
                if (r != visible) visible = r
            },
    ) {
        base?.let { Image(it.asImageBitmap(), contentDescription = "第 " + (page + 1) + " 页", contentScale = ContentScale.FillBounds, colorFilter = filter, modifier = Modifier.fillMaxSize()) }
        tile?.let { (r, bmp) ->
            if (zoom > 1.05f) {
                Image(
                    bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    colorFilter = filter,
                    modifier = Modifier
                        .offset { IntOffset(r.left.roundToInt(), r.top.roundToInt()) }
                        .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() }),
                )
            }
        }
        PageOverlay(state, page, Size(wPx, hPx), links, onLink, onTextSelected)
    }
}

@Composable
private fun PageOverlay(
    state: PdfViewState,
    page: Int,
    size: Size,
    links: List<PageLink>,
    onLink: (PageLink) -> Unit,
    onTextSelected: (Int, MarkupType, List<NRect>, NRect?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val touchSlop = LocalViewConfiguration.current.touchSlop
    var liveStroke by remember { mutableStateOf<List<NPoint>?>(null) }
    var selStart by remember { mutableStateOf<NPoint?>(null) }
    var selEnd by remember { mutableStateOf<NPoint?>(null) }
    var selRects by remember { mutableStateOf<List<NRect>>(emptyList()) }
    val aspect = state.session.aspect[page]
    val tool = state.tool
    val annotating = state.annotating

    // Text selection for markups: map both ends to characters and ask PDFium for the line boxes.
    LaunchedEffect(selStart, selEnd) {
        val a = selStart ?: return@LaunchedEffect
        val b = selEnd ?: return@LaunchedEffect
        val i = runCatching { state.session.charIndexAt(page, a) }.getOrDefault(-1)
        val j = runCatching { state.session.charIndexAt(page, b) }.getOrDefault(-1)
        selRects = if (i >= 0 && j >= 0) {
            val s = minOf(i, j)
            val e = maxOf(i, j)
            runCatching { state.session.rangeRects(page, s, e - s + 1) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
    }

    fun norm(o: Offset) = NPoint((o.x / size.width).coerceIn(0f, 1f), (o.y / size.height).coerceIn(0f, 1f))

    val hits = state.hits.filter { it.page == page }
    val current = state.hits.getOrNull(state.hitIndex)

    Canvas(
        Modifier
            .fillMaxSize()
            .pointerInput(tool, annotating, page, size) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    val start = norm(down.position)
                    // 1) Stamps can be moved, resized or deleted whenever the annotation bar is open.
                    if (annotating) {
                        val selected = state.marks.firstOrNull { it.id == state.selectedId } as? PdfMark.Stamp
                        if (selected != null && selected.page == page) {
                            val r = selected.rect
                            val corner = Offset(r.right * size.width, r.bottom * size.height)
                            val close = Offset(r.right * size.width, r.top * size.height)
                            val handle = 28.dp.toPx()
                            if ((down.position - close).getDistance() < handle) {
                                down.consume()
                                state.marks.removeAll { it.id == selected.id }
                                state.selectedId = null
                                return@awaitEachGesture
                            }
                            if ((down.position - corner).getDistance() < handle) {
                                down.consume()
                                val imgAspect = StampImages.aspect(selected.png)
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed || ch.isConsumed) break
                                    ch.consume()
                                    val idx = state.marks.indexOfFirst { it.id == selected.id }
                                    if (idx < 0) break
                                    val cur = state.marks[idx] as PdfMark.Stamp
                                    state.marks[idx] = cur.copy(rect = MarkEdit.resize(cur.rect, norm(ch.position), imgAspect, aspect))
                                }
                                return@awaitEachGesture
                            }
                        }
                        val hit = state.marks.lastOrNull { it.page == page && it is PdfMark.Stamp && it.rect.contains(start, 0.01f) } as? PdfMark.Stamp
                        if (hit != null && tool != Tool.ERASER) {
                            down.consume()
                            state.selectedId = hit.id
                            var last = down.position
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed || ch.isConsumed) break
                                ch.consume()
                                val d = ch.position - last
                                last = ch.position
                                val idx = state.marks.indexOfFirst { it.id == hit.id }
                                if (idx < 0) break
                                val cur = state.marks[idx] as PdfMark.Stamp
                                state.marks[idx] = cur.copy(rect = MarkEdit.move(cur.rect, d.x / size.width, d.y / size.height))
                            }
                            return@awaitEachGesture
                        }
                    }
                    when {
                        annotating && (tool == Tool.HIGHLIGHT || tool == Tool.UNDERLINE || tool == Tool.STRIKE) -> {
                            down.consume()
                            state.selectedId = null
                            selStart = start
                            selEnd = start
                            var cancelled = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (ch.isConsumed) { cancelled = true; break }
                                if (!ch.pressed) break
                                ch.consume()
                                selEnd = norm(ch.position)
                            }
                            val a = selStart
                            val b = selEnd
                            selStart = null
                            selEnd = null
                            if (!cancelled && a != null && b != null) {
                                val type = when (tool) {
                                    Tool.UNDERLINE -> MarkupType.UNDERLINE
                                    Tool.STRIKE -> MarkupType.STRIKE
                                    else -> MarkupType.HIGHLIGHT
                                }
                                val box = NRect.of(a, b)
                                onTextSelected(page, type, selRects, if (box.width > 0.01f || box.height > 0.005f) box else null)
                            }
                            selRects = emptyList()
                        }
                        annotating && tool == Tool.INK -> {
                            down.consume()
                            state.selectedId = null
                            val pts = ArrayList<NPoint>()
                            pts.add(start)
                            liveStroke = pts.toList()
                            var cancelled = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (ch.isConsumed) { cancelled = true; break }
                                if (!ch.pressed) break
                                ch.consume()
                                val p = norm(ch.position)
                                val lastP = pts.last()
                                if (abs(p.x - lastP.x) * size.width + abs(p.y - lastP.y) * size.height >= 2f) {
                                    pts.add(p)
                                    liveStroke = pts.toList()
                                }
                            }
                            liveStroke = null
                            if (!cancelled && pts.size >= 2) {
                                state.marks.add(PdfMark.Ink(state.newId(), page, listOf(pts.toList()), state.inkColor, state.inkWidth))
                            }
                        }
                        else -> {
                            // Taps: notes, eraser, links, deselect. Movement means the user is scrolling.
                            var moved = false
                            var up = false
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (ch.isConsumed) { moved = true; break }
                                if ((ch.position - down.position).getDistance() > touchSlop) { moved = true; break }
                                if (!ch.pressed) { up = true; break }
                            }
                            if (!up || moved) return@awaitEachGesture
                            when {
                                annotating && tool == Tool.NOTE -> state.pendingNote = page to start
                                annotating && tool == Tool.ERASER -> {
                                    MarkEdit.hitTest(state.marks, page, start, aspect)?.let { m -> state.marks.removeAll { it.id == m.id } }
                                }
                                annotating && state.selectedId != null -> state.selectedId = null
                                else -> {
                                    val note = state.marks.lastOrNull { it.page == page && it is PdfMark.Note && MarkEdit.hitTest(listOf(it), page, start, aspect) != null } as? PdfMark.Note
                                    if (note != null) {
                                        state.noteDraft = note.text
                                        state.noteEditId = note.id
                                        state.pendingNote = page to note.at
                                    } else {
                                        links.lastOrNull { it.rect.contains(start, 0.005f) }?.let(onLink)
                                    }
                                }
                            }
                        }
                    }
                }
            },
    ) {
        // Search hits
        for (h in hits) {
            val isCurrent = current != null && current.page == h.page && current.start == h.start
            for (r in h.rects) drawRect(if (isCurrent) Color(0x88FF6D00) else Color(0x66FFEB3B), Offset(r.left * size.width, r.top * size.height), Size(r.width * size.width, r.height * size.height))
        }
        // Marks made in this session
        for (m in state.marks) {
            if (m.page != page) continue
            drawMark(m, size, m.id == state.selectedId && annotating)
        }
        // Live selection and stroke
        val selColor = when (tool) {
            Tool.UNDERLINE -> MarkColors.UNDERLINE
            Tool.STRIKE -> MarkColors.STRIKE
            else -> MarkColors.HIGHLIGHT
        }
        if (selStart != null) {
            val rects = selRects.ifEmpty { listOfNotNull(selStart?.let { a -> selEnd?.let { b -> NRect.of(a, b) } }) }
            for (r in rects) drawRect(Color(selColor).copy(alpha = 0.35f), Offset(r.left * size.width, r.top * size.height), Size(r.width * size.width, r.height * size.height))
        }
        liveStroke?.let { drawStroke(it, size, Color(state.inkColor), state.inkWidth * size.width) }
    }
}

fun DrawScope.drawStroke(points: List<NPoint>, size: Size, color: Color, width: Float) {
    if (points.size < 2) return
    val path = Path()
    path.moveTo(points[0].x * size.width, points[0].y * size.height)
    for (i in 1 until points.size) path.lineTo(points[i].x * size.width, points[i].y * size.height)
    drawPath(path, color, style = Stroke(width = width.coerceAtLeast(1f), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.drawMark(m: PdfMark, size: Size, selected: Boolean) {
    fun o(x: Float, y: Float) = Offset(x * size.width, y * size.height)
    when (m) {
        is PdfMark.Markup -> for (r in m.rects) {
            when (m.type) {
                MarkupType.HIGHLIGHT -> drawRect(Color(m.color).copy(alpha = 0.4f), o(r.left, r.top), Size(r.width * size.width, r.height * size.height))
                MarkupType.UNDERLINE -> drawLine(Color(m.color), o(r.left, r.bottom), o(r.right, r.bottom), strokeWidth = (r.height * size.height * 0.08f).coerceAtLeast(2f))
                MarkupType.STRIKE -> {
                    val y = (r.top + r.bottom) / 2
                    drawLine(Color(m.color), o(r.left, y), o(r.right, y), strokeWidth = (r.height * size.height * 0.08f).coerceAtLeast(2f))
                }
            }
        }
        is PdfMark.Ink -> m.strokes.forEach { drawStroke(it, size, Color(m.color), m.width * size.width) }
        is PdfMark.Note -> {
            val s = 0.05f * size.width
            drawRect(Color(0xFFFFC107), o(m.at.x, m.at.y), Size(s, s))
            drawRect(Color(0xFF8D6E00), o(m.at.x, m.at.y), Size(s, s), style = Stroke(2f))
            drawLine(Color(0xFF8D6E00), Offset(m.at.x * size.width + s * 0.2f, m.at.y * size.height + s * 0.35f), Offset(m.at.x * size.width + s * 0.8f, m.at.y * size.height + s * 0.35f), 2f)
            drawLine(Color(0xFF8D6E00), Offset(m.at.x * size.width + s * 0.2f, m.at.y * size.height + s * 0.6f), Offset(m.at.x * size.width + s * 0.7f, m.at.y * size.height + s * 0.6f), 2f)
        }
        is PdfMark.Stamp -> {
            val img = StampImages.get(m.png)
            val tl = o(m.rect.left, m.rect.top)
            val sz = Size(m.rect.width * size.width, m.rect.height * size.height)
            if (img != null) {
                drawImage(
                    img,
                    dstOffset = androidx.compose.ui.unit.IntOffset(tl.x.roundToInt(), tl.y.roundToInt()),
                    dstSize = androidx.compose.ui.unit.IntSize(sz.width.roundToInt().coerceAtLeast(1), sz.height.roundToInt().coerceAtLeast(1)),
                )
            }
            if (selected) {
                drawRect(Color(0xFF1E88E5), tl, sz, style = Stroke(3f))
                val handle = 12.dp.toPx()
                drawCircle(Color(0xFF1E88E5), handle, Offset(tl.x + sz.width, tl.y + sz.height))
                drawCircle(Color(0xFFE53935), handle, Offset(tl.x + sz.width, tl.y))
                drawLine(Color.White, Offset(tl.x + sz.width - handle / 2, tl.y - handle / 2), Offset(tl.x + sz.width + handle / 2, tl.y + handle / 2), 3f)
                drawLine(Color.White, Offset(tl.x + sz.width + handle / 2, tl.y - handle / 2), Offset(tl.x + sz.width - handle / 2, tl.y + handle / 2), 3f)
            }
        }
    }
}

/** Builds a markup from selected text lines, or from the dragged box when the page has no text (scans). */
fun markupFrom(state: PdfViewState, page: Int, type: MarkupType, rects: List<NRect>, box: NRect?): PdfMark.Markup? {
    val use = when {
        rects.isNotEmpty() -> LineRects.merge(rects)
        box != null -> listOf(
            if (type == MarkupType.HIGHLIGHT) box else NRect(box.left, box.top, box.right, maxOf(box.bottom, box.top + 0.01f)),
        )
        else -> return null
    }
    return PdfMark.Markup(state.newId(), page, type, use, MarkColors.forType(type), "")
}
