package my.fenix.docreader.ui.reader

import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderColors
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.filled.Lock
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.mutableIntStateOf
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.fenix.docreader.appGraph
import my.fenix.docreader.book.Book
import my.fenix.docreader.book.BookBlock
import my.fenix.docreader.book.BookPos
import my.fenix.docreader.book.EpubBook
import my.fenix.docreader.book.EpubDrmException
import my.fenix.docreader.book.EpubException
import my.fenix.docreader.book.EpubParser
import my.fenix.docreader.book.TxtBook
import my.fenix.docreader.data.DocRef
import my.fenix.docreader.data.ReaderFont
import my.fenix.docreader.data.ReaderTheme
import my.fenix.docreader.data.TooLargeException
import my.fenix.docreader.domain.FileKind
import my.fenix.docreader.domain.TextCodec
import my.fenix.docreader.export.ExBlock
import my.fenix.docreader.export.ExportModel
import my.fenix.docreader.tts.ReadAloud
import my.fenix.docreader.ui.ErrorView
import my.fenix.docreader.ui.Loading
import my.fenix.docreader.ui.export.rememberPdfExport

private const val MAX_BOOK_BYTES = 64L shl 20

/** Loads a txt novel or an EPUB into a [Book]. */
private class Loaded(val book: Book, val epub: EpubBook?)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReaderScreen(ref: DocRef, onClose: () -> Unit, onEditText: (() -> Unit)?) {
    val context = LocalContext.current
    val graph = remember { context.appGraph() }
    val prefs = graph.reader
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val density = LocalDensity.current

    var loaded by remember { mutableStateOf<Loaded?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var errorDrm by remember { mutableStateOf(false) }
    LaunchedEffect(ref.uri) {
        val r = withContext(Dispatchers.IO) {
            runCatching {
                if (ref.kind == FileKind.EPUB) {
                    val f = graph.files.copyToCache(ref.uri, "epub")
                    val e = EpubParser.open(f)
                    Loaded(e.book, e)
                } else {
                    val bytes = graph.files.readAll(ref.uri, MAX_BOOK_BYTES)
                    val d = TextCodec.decode(bytes, null)
                    Loaded(TxtBook.build(d.text, ref.name.substringBeforeLast('.')), null)
                }
            }
        }
        r.fold(
            onSuccess = { loaded = it },
            onFailure = { e ->
                errorDrm = e is EpubDrmException
                error = when (e) {
                    is EpubException -> e.message
                    is TooLargeException -> "文件超过 64 MB，太大了。"
                    is SecurityException -> "没有权限读取这个文件。请从首页「打开文件」重新选择它。"
                    is OutOfMemoryError -> "文件太大，内存不够。"
                    else -> "无法打开：" + (e.message ?: e.javaClass.simpleName)
                }
            },
        )
    }
    DisposableEffect(Unit) { onDispose { loaded?.epub?.close() } }

    val l = loaded
    if (error != null) { BackHandler { onClose() }; ReaderError(error!!, errorDrm, onClose); return }
    if (l == null) { BackHandler { onClose() }; Loading(); return }
    val book = l.book
    val images = remember(l) { ReaderImages(l.epub) }

    // All settings in one value; every change replaces only its own field (a theme change only changes colours).
    var settings by remember { mutableStateOf(prefs.load()) }
    val textSize = settings.textSize
    val spacing = settings.lineSpacing
    val marginDp = settings.marginDp
    val theme = settings.theme
    val font = settings.font
    val paged = settings.paged
    val indent = settings.indent
    val rate = settings.ttsRate
    val pitch = settings.ttsPitch

    val posKey = remember(ref.uri) { Uri.parse("reader:" + ref.uri) }
    var pos by remember { mutableStateOf(book.clamp(BookPos.decode(graph.recents.position(posKey)) ?: BookPos(0, 0, 0))) }
    var goLastPage by remember { mutableStateOf(false) }
    var chrome by remember { mutableStateOf(false) }
    var showToc by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        snapshotFlow { pos }.debounce(600).collect { graph.recents.savePosition(posKey, it.encode()) }
    }

    val bookKey = ref.uri.toString()
    val aloud by ReadAloud.state.collectAsState()
    val reading = aloud.active && aloud.bookKey == bookKey
    // Follow the sentence being read.
    LaunchedEffect(aloud.chapter, aloud.block, aloud.start, reading) {
        if (reading) pos = BookPos(aloud.chapter, aloud.block, aloud.start)
    }
    LaunchedEffect(aloud.message) { aloud.message?.let { snackbar.showSnackbar(it) } }

    // Where the next read-aloud starts (chosen by the 朗读 button or a long press).
    var pendingFrom by remember { mutableStateOf<BookPos?>(null) }
    // Set by the paged view: the first text position visible on the current page.
    val visibleStart = remember { mutableStateOf<(() -> BookPos)?>(null) }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        ReadAloud.rate = rate; ReadAloud.pitch = pitch
        ReadAloud.start(context, book, bookKey, book.title, pendingFrom ?: pos)
    }
    fun startReadingFrom(from: BookPos) {
        val blocks = book.chapters.getOrNull(from.chapter)?.blocks.orEmpty()
        val start = my.fenix.docreader.book.ReadStart.forPos(blocks, book.clamp(from))
        pendingFrom = start
        ReadAloud.rate = rate
        ReadAloud.pitch = pitch
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            ReadAloud.start(context, book, bookKey, book.title, start)
        }
    }
    fun startReading() {
        // Paged: first visible text on this page. Scroll: the first visible paragraph.
        startReadingFrom(if (paged) (visibleStart.value?.invoke() ?: pos) else pos)
    }
    var readMenu by remember { mutableStateOf<BookPos?>(null) }

    val export = rememberPdfExport(
        suggestedName = book.title + ".pdf",
        blocks = { book.chapters.flatMapIndexed { i, c -> (if (i > 0) listOf(ExBlock.PageBreak) else emptyList()) + ExportModel.fromBook(c.blocks) } },
        imageLoader = { key -> images.bitmap(key, 1200, 1600) },
        snackbar = snackbar,
    )

    val colors = remember(theme) { ReaderColors(Color(theme.background), Color(theme.text), Color(theme.muted)) }
    // Bars and sheets follow the reader theme (opaque, so page text never shows through them).
    val barBg = remember(theme) { androidx.compose.ui.graphics.lerp(colors.background, colors.text, 0.08f) }
    val barFg = colors.text
    val accent = if (colors.background.luminance() > 0.5f) Color(0xFF1A5FB4) else Color(0xFF8AB4F8)
    val sliderColors = SliderDefaults.colors(thumbColor = barFg, activeTrackColor = barFg, inactiveTrackColor = barFg.copy(alpha = 0.25f))
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(theme) {
        val window = (view.context as? android.app.Activity)?.window
        val ctl = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val old = ctl?.isAppearanceLightStatusBars
        val light = colors.background.luminance() > 0.5f
        ctl?.isAppearanceLightStatusBars = light
        ctl?.isAppearanceLightNavigationBars = light
        onDispose { if (old != null) ctl.isAppearanceLightStatusBars = old }
    }
    var hint by remember { mutableStateOf(!prefs.menuHintShown) }
    LaunchedEffect(hint) {
        if (hint) { prefs.menuHintShown = true; kotlinx.coroutines.delay(10_000); hint = false }
    }
    val typeface = remember(font) {
        when (font) {
            ReaderFont.SYSTEM -> Typeface.DEFAULT
            ReaderFont.SERIF -> Typeface.SERIF
            ReaderFont.SANS -> Typeface.SANS_SERIF
            ReaderFont.MONO -> Typeface.MONOSPACE
            ReaderFont.NOTO -> runCatching { Typeface.createFromAsset(context.assets, "fonts/NotoSansSC-Subset.ttf") }.getOrDefault(Typeface.DEFAULT)
        }
    }
    val fontFamily = remember(font) {
        when (font) {
            ReaderFont.SYSTEM -> FontFamily.Default
            ReaderFont.SERIF -> FontFamily.Serif
            ReaderFont.SANS -> FontFamily.SansSerif
            ReaderFont.MONO -> FontFamily.Monospace
            ReaderFont.NOTO -> FontFamily(Font("fonts/NotoSansSC-Subset.ttf", context.assets))
        }
    }

    BackHandler {
        when {
            showToc -> showToc = false
            showSettings -> showSettings = false
            chrome -> chrome = false
            else -> onClose()
        }
    }

    val chapter = book.chapters.getOrNull(pos.chapter)
    fun goChapter(c: Int) {
        if (c in book.chapters.indices) { pos = BookPos(c, 0, 0); goLastPage = false }
    }

    Box(Modifier.fillMaxSize().background(colors.background)) {
        if (paged) {
            BoxWithConstraints(
                Modifier.fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .windowInsetsPadding(WindowInsets.navigationBars),
            ) {
                val marginPx = with(density) { marginDp.dp.toPx() }
                val topPx = with(density) { 14.dp.toPx() }
                val footPx = with(density) { 26.dp.toPx() }
                val w = (constraints.maxWidth - 2 * marginPx).toInt()
                val h = (constraints.maxHeight - topPx - footPx).toInt()
                val style = ReaderStyle(
                    textSizePx = with(density) { textSize.sp.toPx() },
                    lineSpacing = spacing,
                    typeface = typeface,
                    textColor = colors.text.toArgb(),
                    indent = indent,
                    paraGapPx = with(density) { (textSize * 0.55f).sp.toPx() },
                    highQuality = ref.kind == FileKind.EPUB,
                )
                // Page breaks are computed once per chapter and kept; neighbours are prepared ahead of time.
                val cache = remember(book, style, w, h, images) {
                    PageCache { c -> Paginator.paginate(c, book.chapters.getOrNull(c)?.blocks.orEmpty(), w, h, style, images) }
                }
                var tick by remember(cache) { mutableIntStateOf(0) }
                LaunchedEffect(cache, pos.chapter) {
                    withContext(Dispatchers.Default) { cache.get(pos.chapter) }
                    tick++
                    withContext(Dispatchers.Default) { cache.prefetch(pos.chapter, book.chapters.size - 1) }
                }
                val ps = remember(cache, pos.chapter, tick) { cache.peek(pos.chapter) }
                val footPaint = remember(colors) { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.muted.toArgb(); this.textSize = with(density) { 11.sp.toPx() } } }
                val hiPaint = remember { Paint().apply { color = 0x553D8BFD } }
                val imgPaint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
                val phPaint = remember(colors) { Paint().apply { color = colors.muted.copy(alpha = 0.2f).toArgb() } }
                if (ps == null) {
                    Text("排版中…", color = colors.muted, modifier = Modifier.align(Alignment.Center))
                } else {
                    LaunchedEffect(ps, goLastPage) {
                        if (goLastPage) { pos = ps.last().start; goLastPage = false }
                    }
                    val index = Paginator.pageOf(ps, pos)
                    val page = ps.getOrNull(index)
                    SideEffect {
                        visibleStart.value = {
                            val pg = page
                            val first = pg?.pieces?.firstOrNull { it is Piece.TextPiece } as? Piece.TextPiece
                            if (pg == null || first == null) pos
                            else BookPos(pos.chapter, first.block, first.layout.getLineStart(first.lineStart))
                        }
                    }
                    fun next() {
                        if (index < ps.size - 1) pos = ps[index + 1].start
                        else if (pos.chapter < book.chapters.size - 1) goChapter(pos.chapter + 1)
                        else scope.launch { snackbar.showSnackbar("已经是最后一页") }
                    }
                    fun prev() {
                        if (index > 0) pos = ps[index - 1].start
                        else if (pos.chapter > 0) {
                            val before = cache.peek(pos.chapter - 1)
                            // Prepared ahead: jump straight to the last page of the previous chapter.
                            if (before != null) pos = before.last().start
                            else { pos = BookPos(pos.chapter - 1, 0, 0); goLastPage = true }
                        }
                    }
                    var drag by remember { mutableStateOf(0f) }
                    val highlight = if (reading && aloud.chapter == pos.chapter) aloud else null
                    Canvas(
                        Modifier.fillMaxSize()
                            .pointerInput(ps, index) {
                                detectTapGestures(onLongPress = { o ->
                                    val hit = page?.let { Paginator.hit(it, o.x - marginPx, o.y - topPx) }
                                    if (hit != null) readMenu = hit
                                }) { o ->
                                    when {
                                        chrome -> chrome = false
                                        o.x < size.width * 0.3f -> prev()
                                        o.x > size.width * 0.7f -> next()
                                        else -> chrome = true
                                    }
                                }
                            }
                            .pointerInput(ps, index) {
                                detectHorizontalDragGestures(
                                    onDragStart = { drag = 0f },
                                    onHorizontalDrag = { _, d -> drag += d },
                                    onDragEnd = {
                                        if (drag < -60f) next() else if (drag > 60f) prev()
                                        drag = 0f
                                    },
                                )
                            },
                    ) {
                        drawIntoCanvas { c ->
                            val nc = c.nativeCanvas
                            nc.save()
                            nc.translate(marginPx, topPx)
                            page?.pieces?.forEach { piece ->
                                when (piece) {
                                    is Piece.TextPiece -> {
                                        val lt = piece.layout.getLineTop(piece.lineStart).toFloat()
                                        val lb = piece.layout.getLineBottom(piece.lineEnd - 1).toFloat()
                                        nc.save()
                                        nc.translate(0f, piece.top - lt)
                                        nc.clipRect(-marginPx, lt, piece.layout.width.toFloat() + marginPx, lb)
                                        if (highlight != null && highlight.block == piece.block && highlight.end > highlight.start) {
                                            val path = Path()
                                            piece.layout.getSelectionPath(highlight.start, highlight.end, path)
                                            nc.drawPath(path, hiPaint)
                                        }
                                        piece.layout.draw(nc)
                                        nc.restore()
                                    }
                                    is Piece.ImagePiece -> {
                                        val b = piece.bitmap
                                        val r = RectF(piece.left, piece.top, piece.left + piece.width, piece.top + piece.height)
                                        if (b != null && !b.isRecycled) nc.drawBitmap(b, null, r, imgPaint)
                                        else nc.drawRect(r, phPaint)
                                    }
                                }
                            }
                            nc.restore()
                            // Footer: chapter, page and overall progress.
                            val fp = footPaint
                            val y = size.height - with(density) { 9.dp.toPx() }
                            val title = (chapter?.title ?: "").let { if (it.length > 18) it.take(17) + "…" else it }
                            nc.drawText(title, marginPx, y, fp)
                            val right = (index + 1).toString() + "/" + ps.size + "  " + String.format(java.util.Locale.ROOT, "%.1f%%", book.progress(pos) * 100)
                            nc.drawText(right, size.width - marginPx - fp.measureText(right), y, fp)
                        }
                    }
                }
            }
        } else {
            ScrollReader(book, pos, colors, fontFamily, textSize, spacing, marginDp, indent, images, reading, aloud,
                onPos = { pos = it }, onTap = { chrome = !chrome }, onChapter = { goChapter(it) },
                onLongPress = { bi -> readMenu = my.fenix.docreader.book.ReadStart.paragraph(chapter?.blocks.orEmpty(), pos.chapter, bi) })
        }

        if (chrome) {
            Surface(color = barBg, contentColor = barFg, shadowElevation = 6.dp, modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
                Row(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = barFg) }
                    Column(Modifier.weight(1f)) {
                        Text(book.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, color = barFg)
                        Text(chapter?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = barFg.copy(alpha = 0.75f))
                    }
                    TextButton(onClick = { showSettings = true; chrome = false }, colors = ButtonDefaults.textButtonColors(contentColor = barFg)) {
                        Icon(Icons.Filled.TextFields, null, tint = barFg)
                        Text(" 字体/主题", color = barFg, style = MaterialTheme.typography.labelLarge)
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "更多", tint = barFg) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = barBg) {
                            if (onEditText != null) DropdownMenuItem(text = { Text("用文本编辑器打开", color = barFg) }, onClick = { menu = false; onEditText() })
                            DropdownMenuItem(text = { Text("导出为 PDF…", color = barFg) }, onClick = { menu = false; export() })
                        }
                    }
                }
            }
            Surface(color = barBg, contentColor = barFg, shadowElevation = 8.dp, modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter)) {
                Column(Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 12.dp, vertical = 6.dp)) {
                    val tb = ButtonDefaults.textButtonColors(contentColor = barFg, disabledContentColor = barFg.copy(alpha = 0.35f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { goChapter(pos.chapter - 1) }, enabled = pos.chapter > 0, colors = tb) { Text("上一章", style = MaterialTheme.typography.labelLarge) }
                        Slider(
                            value = pos.chapter.toFloat(),
                            onValueChange = { goChapter(it.toInt()) },
                            valueRange = 0f..(book.chapters.size - 1).coerceAtLeast(1).toFloat(),
                            colors = sliderColors,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { goChapter(pos.chapter + 1) }, enabled = pos.chapter < book.chapters.size - 1, colors = tb) { Text("下一章", style = MaterialTheme.typography.labelLarge) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        ChromeButton(Icons.AutoMirrored.Filled.List, "目录", barFg) { showToc = true; chrome = false }
                        if (reading) {
                            ChromeButton(if (aloud.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (aloud.playing) "暂停" else "继续", barFg) {
                                if (aloud.playing) ReadAloud.pause(context) else ReadAloud.resume(context)
                            }
                            ChromeButton(Icons.Filled.Stop, "停止", barFg) { ReadAloud.stop(context) }
                        } else {
                            ChromeButton(Icons.Filled.RecordVoiceOver, "朗读", barFg) { startReading(); chrome = false }
                        }
                        ChromeButton(Icons.Filled.TextFields, "字体/主题", barFg, highlight = true) { showSettings = true; chrome = false }
                    }
                }
            }
        }
        if (hint && !chrome) {
            Surface(
                color = barFg.copy(alpha = 0.92f),
                contentColor = colors.background,
                shape = RoundedCornerShape(16.dp),
                shadowElevation = 8.dp,
                modifier = Modifier.align(Alignment.Center).padding(32.dp).clickable { hint = false },
            ) {
                Column(Modifier.padding(horizontal = 24.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("点击屏幕中间显示菜单", style = MaterialTheme.typography.titleMedium, color = colors.background)
                    Text("菜单里可以改字体、主题、字号，也能查看目录和朗读。左右两侧点一下翻页。", style = MaterialTheme.typography.bodySmall, color = colors.background, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text("知道了", style = MaterialTheme.typography.labelLarge, color = colors.background, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        // A small floating control while reading aloud and the bars are hidden.
        if (reading && !chrome) {
            Row(
                Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(end = 12.dp, bottom = 34.dp)
                    .background(barBg, RoundedCornerShape(24.dp)).border(1.dp, barFg.copy(alpha = 0.3f), RoundedCornerShape(24.dp)),
            ) {
                IconButton(onClick = { if (aloud.playing) ReadAloud.pause(context) else ReadAloud.resume(context) }) {
                    Icon(if (aloud.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (aloud.playing) "暂停朗读" else "继续朗读", tint = barFg)
                }
                IconButton(onClick = { ReadAloud.stop(context) }) { Icon(Icons.Filled.Stop, "停止朗读", tint = barFg) }
            }
        }
        readMenu?.let { target ->
            AlertDialog(
                onDismissRequest = { readMenu = null },
                containerColor = barBg,
                titleContentColor = barFg,
                textContentColor = barFg,
                title = { Text("朗读") },
                text = {
                    val blocks = book.chapters.getOrNull(target.chapter)?.blocks.orEmpty()
                    val t = (blocks.getOrNull(target.block) as? my.fenix.docreader.book.BookBlock.Text)?.text.orEmpty()
                    val st = my.fenix.docreader.book.ReadStart.sentenceStart(t, target.offset)
                    Text("「" + t.substring(st, minOf(t.length, st + 40)).trim() + (if (t.length - st > 40) "…" else "") + "」", color = barFg)
                },
                confirmButton = {
                    TextButton(onClick = { readMenu = null; startReadingFrom(target); chrome = false }, colors = ButtonDefaults.textButtonColors(contentColor = accent)) { Text("从这里开始朗读", fontWeight = FontWeight.Bold) }
                },
                dismissButton = { TextButton(onClick = { readMenu = null }, colors = ButtonDefaults.textButtonColors(contentColor = barFg)) { Text("取消") } },
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp))
    }

    if (showToc) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val current = book.tocIndexAt(pos)
        val listState = rememberLazyListState((current - 3).coerceAtLeast(0))
        ModalBottomSheet(onDismissRequest = { showToc = false }, sheetState = sheet, containerColor = barBg, contentColor = barFg) {
            Text("目录（" + book.toc.size + "）", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().height(520.dp)) {
                itemsIndexed(book.toc) { i, t ->
                    Text(
                        t.title,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = if (i == current) accent else barFg,
                        fontWeight = if (i == current) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.fillMaxWidth().clickable {
                            pos = BookPos(t.chapter, t.block, 0)
                            goLastPage = false
                            showToc = false
                            if (reading) ReadAloud.stop(context)
                        }.padding(start = (20 + 16 * t.depth).dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                    )
                }
            }
        }
    }

    if (showSettings) {
        ModalBottomSheet(onDismissRequest = { showSettings = false }, containerColor = barBg, contentColor = barFg) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LabeledSlider("字号 " + textSize.toInt(), textSize, 12f..36f, sliderColors) { settings = settings.copy(textSize = it); prefs.textSize = it }
                LabeledSlider("行距 " + String.format(java.util.Locale.ROOT, "%.1f", spacing), spacing, 1.1f..2.6f, sliderColors) { settings = settings.copy(lineSpacing = it); prefs.lineSpacing = it }
                LabeledSlider("页边距 " + marginDp.toInt(), marginDp, 4f..56f, sliderColors) { settings = settings.copy(marginDp = it); prefs.marginDp = it }
                Text("背景", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReaderTheme.entries.forEach { t ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { settings = settings.withTheme(t); prefs.theme = t }.padding(4.dp)) {
                            Box(Modifier.size(40.dp).background(Color(t.background), CircleShape).border(if (t == theme) 3.dp else 1.dp, if (t == theme) accent else Color.Gray, CircleShape))
                            Text(t.label, style = MaterialTheme.typography.labelSmall, color = barFg)
                        }
                    }
                }
                Text("字体", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReaderFont.entries.forEach { f -> FilterChip(
                        selected = f == font, onClick = { settings = settings.copy(font = f); prefs.font = f }, label = { Text(f.label) },
                        colors = FilterChipDefaults.filterChipColors(labelColor = barFg, selectedLabelColor = barFg, selectedContainerColor = barFg.copy(alpha = 0.18f)),
                        border = FilterChipDefaults.filterChipBorder(enabled = true, selected = f == font, borderColor = barFg.copy(alpha = 0.4f), selectedBorderColor = accent),
                    ) }
                }
                SwitchRow("翻页模式（关闭则上下滚动）", paged) { settings = settings.copy(paged = it); prefs.paged = it }
                SwitchRow("段首缩进两字", indent) { settings = settings.copy(indent = it); prefs.indent = it }
                HorizontalDivider()
                Text("朗读（系统文字转语音，离线引擎优先）", style = MaterialTheme.typography.labelLarge)
                LabeledSlider("语速 " + String.format(java.util.Locale.ROOT, "%.1f", rate), rate, 0.5f..2.5f, sliderColors) { settings = settings.copy(ttsRate = it); prefs.ttsRate = it; ReadAloud.rate = it }
                LabeledSlider("音调 " + String.format(java.util.Locale.ROOT, "%.1f", pitch), pitch, 0.5f..2f, sliderColors) { settings = settings.copy(ttsPitch = it); prefs.ttsPitch = it; ReadAloud.pitch = it }
                Text("语速和音调从下一句开始生效。没有声音时，请在系统设置 → 无障碍 / 文字转语音 中选择引擎并下载中文离线语音。", style = MaterialTheme.typography.bodySmall, color = barFg.copy(alpha = 0.75f))
            }
        }
    }
}

data class ReaderColors(val background: Color, val text: Color, val muted: Color)

@Composable
private fun ChromeButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, highlight: Boolean = false, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .then(if (highlight) Modifier.background(tint.copy(alpha = 0.14f), RoundedCornerShape(12.dp)).border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(12.dp)) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = tint)
        Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, colors: SliderColors, onChange: (Float) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Slider(value = value, onValueChange = onChange, valueRange = range, colors = colors)
    }
}

/** Opening failed. Drawn with fixed high-contrast colours so it is readable on any theme. */
@Composable
private fun ReaderError(message: String, drm: Boolean, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xFFF4ECD8)))
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Color.White,
        titleContentColor = Color(0xFF111111),
        textContentColor = Color(0xFF222222),
        icon = if (drm) ({ Icon(Icons.Filled.Lock, null, tint = Color(0xFFB3261E)) }) else null,
        title = { Text(if (drm) "此 EPUB 受 DRM 保护，无法打开" else "无法打开", fontWeight = FontWeight.Bold) },
        text = { Text(if (drm) "这本书带有版权保护（DRM），本应用不能解密，也不会尝试绕过。请用购买它的书店应用阅读，或换一个没有 DRM 的版本。" else message) },
        confirmButton = { TextButton(onClick = onClose, colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF1A5FB4))) { Text("返回", fontWeight = FontWeight.Bold) } },
    )
}

@Composable
private fun SwitchRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange)
    }
}

/** Scroll mode: one chapter as a list of paragraphs, with buttons to the neighbouring chapters. */
@Composable
private fun ScrollReader(
    book: Book,
    pos: BookPos,
    colors: ReaderColors,
    fontFamily: FontFamily,
    textSize: Float,
    spacing: Float,
    marginDp: Float,
    indent: Boolean,
    images: ReaderImages,
    reading: Boolean,
    aloud: ReadAloud.State,
    onPos: (BookPos) -> Unit,
    onTap: () -> Unit,
    onChapter: (Int) -> Unit,
    onLongPress: (Int) -> Unit = {},
) {
    val chapter = book.chapters.getOrNull(pos.chapter) ?: return
    val listState = remember(pos.chapter) { androidx.compose.foundation.lazy.LazyListState(pos.block + 1, 0) }
    // External moves (TOC, read-aloud) scroll the list.
    LaunchedEffect(pos.chapter, pos.block) {
        val target = pos.block + 1
        if (listState.firstVisibleItemIndex != target && !listState.isScrollInProgress) {
            val visible = listState.layoutInfo.visibleItemsInfo.map { it.index }
            if (target !in visible || (reading && target != listState.firstVisibleItemIndex)) listState.scrollToItem(target)
        }
    }
    LaunchedEffect(listState, pos.chapter) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { i ->
            onPos(BookPos(pos.chapter, (i - 1).coerceIn(0, (chapter.blocks.size - 1).coerceAtLeast(0)), 0))
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .pointerInput(Unit) { detectTapGestures { onTap() } },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = marginDp.dp, vertical = 16.dp),
    ) {
        item {
            if (pos.chapter > 0) TextButton(onClick = { onChapter(pos.chapter - 1) }, modifier = Modifier.fillMaxWidth()) { Text("‹ 上一章：" + book.chapters[pos.chapter - 1].title, color = colors.muted, maxLines = 1) }
        }
        itemsIndexed(chapter.blocks) { bi, b ->
            when (b) {
                is BookBlock.Text -> {
                    val hl = reading && aloud.chapter == pos.chapter && aloud.block == bi
                    val text = buildAnnotatedString {
                        val style = if (indent && b.heading == 0 && !b.pre && b.align == 0) ParagraphStyle(textIndent = TextIndent(firstLine = (textSize * 2).sp)) else ParagraphStyle()
                        withStyle(style) {
                            append(b.text)
                        }
                        for (s in b.spans) {
                            val a = s.start.coerceIn(0, b.text.length); val e = s.end.coerceIn(a, b.text.length)
                            if (e > a) addStyle(SpanStyle(fontWeight = if (s.bold) FontWeight.Bold else null, fontStyle = if (s.italic) FontStyle.Italic else null), a, e)
                        }
                        if (hl) {
                            val a = aloud.start.coerceIn(0, b.text.length); val e = aloud.end.coerceIn(a, b.text.length)
                            if (e > a) addStyle(SpanStyle(background = Color(0x553D8BFD)), a, e)
                        }
                    }
                    val k = when (b.heading) { 0 -> 1f; 1 -> 1.45f; 2 -> 1.3f; 3 -> 1.18f; else -> 1.08f }
                    Text(
                        text,
                        style = TextStyle(
                            color = colors.text,
                            fontSize = (textSize * k).sp,
                            lineHeight = (textSize * k * spacing).sp,
                            fontFamily = if (b.pre) FontFamily.Monospace else fontFamily,
                            fontWeight = if (b.heading > 0) FontWeight.Bold else null,
                            textAlign = when (b.align) { 1 -> TextAlign.Center; 2 -> TextAlign.End; else -> TextAlign.Start },
                        ),
                        modifier = Modifier.fillMaxWidth()
                            .pointerInput(bi) { detectTapGestures(onLongPress = { onLongPress(bi) }, onTap = { onTap() }) }
                            .padding(top = if (b.heading > 0) (textSize * 0.8f).dp else 0.dp, bottom = (textSize * 0.55f).dp),
                    )
                }
                is BookBlock.Image -> {
                    val bmp by produceState<android.graphics.Bitmap?>(null, b.path) {
                        value = withContext(Dispatchers.IO) { images.bitmap(b.path, 1200, 1800) }
                    }
                    val im = bmp
                    if (im != null) Image(im.asImageBitmap(), b.alt, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                    else Text("[图片" + (if (b.alt.isNotBlank()) "：" + b.alt else "") + "]", color = colors.muted)
                }
            }
        }
        item {
            Spacer(Modifier.height(16.dp))
            if (pos.chapter < book.chapters.size - 1) TextButton(onClick = { onChapter(pos.chapter + 1) }, modifier = Modifier.fillMaxWidth()) { Text("下一章：" + book.chapters[pos.chapter + 1].title + " ›", color = colors.muted, maxLines = 1) }
            else Text("— 全书完 —", color = colors.muted, modifier = Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center)
            Spacer(Modifier.height(60.dp))
        }
    }
}
