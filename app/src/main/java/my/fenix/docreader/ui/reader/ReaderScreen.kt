package my.fenix.docreader.ui.reader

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
    if (error != null) { BackHandler { onClose() }; ErrorView(error!!, onBack = onClose); return }
    if (l == null) { BackHandler { onClose() }; Loading(); return }
    val book = l.book
    val images = remember(l) { ReaderImages(l.epub) }

    // Settings, kept as state so changes re-render at once.
    var textSize by remember { mutableStateOf(prefs.textSize) }
    var spacing by remember { mutableStateOf(prefs.lineSpacing) }
    var marginDp by remember { mutableStateOf(prefs.marginDp) }
    var theme by remember { mutableStateOf(prefs.theme) }
    var font by remember { mutableStateOf(prefs.font) }
    var paged by remember { mutableStateOf(prefs.paged) }
    var indent by remember { mutableStateOf(prefs.indent) }
    var rate by remember { mutableStateOf(prefs.ttsRate) }
    var pitch by remember { mutableStateOf(prefs.ttsPitch) }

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

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        ReadAloud.rate = rate; ReadAloud.pitch = pitch
        ReadAloud.start(context, book, bookKey, book.title, pos)
    }
    fun startReading() {
        ReadAloud.rate = rate
        ReadAloud.pitch = pitch
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            ReadAloud.start(context, book, bookKey, book.title, pos)
        }
    }

    val export = rememberPdfExport(
        suggestedName = book.title + ".pdf",
        blocks = { book.chapters.flatMapIndexed { i, c -> (if (i > 0) listOf(ExBlock.PageBreak) else emptyList()) + ExportModel.fromBook(c.blocks) } },
        imageLoader = { key -> images.bitmap(key, 1200, 1600) },
        snackbar = snackbar,
    )

    val colors = remember(theme) { ReaderColors(Color(theme.background), Color(theme.text), Color(theme.muted)) }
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
                )
                val pages by produceState<List<ReaderPage>?>(null, pos.chapter, style, w, h, book) {
                    value = null
                    value = withContext(Dispatchers.Default) {
                        Paginator.paginate(pos.chapter, chapter?.blocks.orEmpty(), w, h, style, images)
                    }
                }
                val ps = pages
                if (ps == null) {
                    Text("排版中…", color = colors.muted, modifier = Modifier.align(Alignment.Center))
                } else {
                    LaunchedEffect(ps, goLastPage) {
                        if (goLastPage) { pos = ps.last().start; goLastPage = false }
                    }
                    val index = Paginator.pageOf(ps, pos)
                    val page = ps.getOrNull(index)
                    fun next() {
                        if (index < ps.size - 1) pos = ps[index + 1].start
                        else if (pos.chapter < book.chapters.size - 1) goChapter(pos.chapter + 1)
                        else scope.launch { snackbar.showSnackbar("已经是最后一页") }
                    }
                    fun prev() {
                        if (index > 0) pos = ps[index - 1].start
                        else if (pos.chapter > 0) { pos = BookPos(pos.chapter - 1, 0, 0); goLastPage = true }
                    }
                    var drag by remember { mutableStateOf(0f) }
                    val highlight = if (reading && aloud.chapter == pos.chapter) aloud else null
                    Canvas(
                        Modifier.fillMaxSize()
                            .pointerInput(ps, index) {
                                detectTapGestures { o ->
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
                                            nc.drawPath(path, Paint().apply { color = 0x553D8BFD })
                                        }
                                        piece.layout.draw(nc)
                                        nc.restore()
                                    }
                                    is Piece.ImagePiece -> {
                                        val b = piece.bitmap
                                        val r = RectF(piece.left, piece.top, piece.left + piece.width, piece.top + piece.height)
                                        if (b != null && !b.isRecycled) nc.drawBitmap(b, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
                                        else nc.drawRect(r, Paint().apply { color = colors.muted.copy(alpha = 0.2f).toArgb() })
                                    }
                                }
                            }
                            nc.restore()
                            // Footer: chapter, page and overall progress.
                            val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.muted.toArgb(); textSize = with(density) { 11.sp.toPx() } }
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
                onPos = { pos = it }, onTap = { chrome = !chrome }, onChapter = { goChapter(it) })
        }

        if (chrome) {
            Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f), tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)) {
                Row(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                    Column(Modifier.weight(1f)) {
                        Text(book.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text(chapter?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "更多") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (onEditText != null) DropdownMenuItem(text = { Text("用文本编辑器打开") }, onClick = { menu = false; onEditText() })
                            DropdownMenuItem(text = { Text("导出为 PDF…") }, onClick = { menu = false; export() })
                        }
                    }
                }
            }
            Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f), tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter)) {
                Column(Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { goChapter(pos.chapter - 1) }, enabled = pos.chapter > 0) { Text("上一章") }
                        Slider(
                            value = pos.chapter.toFloat(),
                            onValueChange = { goChapter(it.toInt()) },
                            valueRange = 0f..(book.chapters.size - 1).coerceAtLeast(1).toFloat(),
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { goChapter(pos.chapter + 1) }, enabled = pos.chapter < book.chapters.size - 1) { Text("下一章") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        ChromeButton(Icons.AutoMirrored.Filled.List, "目录") { showToc = true; chrome = false }
                        if (reading) {
                            ChromeButton(if (aloud.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (aloud.playing) "暂停" else "继续") {
                                if (aloud.playing) ReadAloud.pause(context) else ReadAloud.resume(context)
                            }
                            ChromeButton(Icons.Filled.Stop, "停止") { ReadAloud.stop(context) }
                        } else {
                            ChromeButton(Icons.Filled.RecordVoiceOver, "朗读") { startReading(); chrome = false }
                        }
                        ChromeButton(Icons.Filled.TextFields, "设置") { showSettings = true; chrome = false }
                    }
                }
            }
        }
        // A small floating control while reading aloud and the bars are hidden.
        if (reading && !chrome) {
            Row(
                Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(end = 12.dp, bottom = 34.dp)
                    .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f), RoundedCornerShape(24.dp)),
            ) {
                IconButton(onClick = { if (aloud.playing) ReadAloud.pause(context) else ReadAloud.resume(context) }) {
                    Icon(if (aloud.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (aloud.playing) "暂停朗读" else "继续朗读")
                }
                IconButton(onClick = { ReadAloud.stop(context) }) { Icon(Icons.Filled.Stop, "停止朗读") }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp))
    }

    if (showToc) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val current = book.tocIndexAt(pos)
        val listState = rememberLazyListState((current - 3).coerceAtLeast(0))
        ModalBottomSheet(onDismissRequest = { showToc = false }, sheetState = sheet) {
            Text("目录（" + book.toc.size + "）", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            LazyColumn(state = listState, modifier = Modifier.fillMaxWidth().height(520.dp)) {
                itemsIndexed(book.toc) { i, t ->
                    Text(
                        t.title,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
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
        ModalBottomSheet(onDismissRequest = { showSettings = false }) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LabeledSlider("字号 " + textSize.toInt(), textSize, 12f..36f) { textSize = it; prefs.textSize = it }
                LabeledSlider("行距 " + String.format(java.util.Locale.ROOT, "%.1f", spacing), spacing, 1.1f..2.6f) { spacing = it; prefs.lineSpacing = it }
                LabeledSlider("页边距 " + marginDp.toInt(), marginDp, 4f..56f) { marginDp = it; prefs.marginDp = it }
                Text("背景", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReaderTheme.entries.forEach { t ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { theme = t; prefs.theme = t }.padding(4.dp)) {
                            Box(Modifier.size(40.dp).background(Color(t.background), CircleShape).border(if (t == theme) 3.dp else 1.dp, if (t == theme) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape))
                            Text(t.label, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Text("字体", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReaderFont.entries.forEach { f -> FilterChip(selected = f == font, onClick = { font = f; prefs.font = f }, label = { Text(f.label) }) }
                }
                SwitchRow("翻页模式（关闭则上下滚动）", paged) { paged = it; prefs.paged = it }
                SwitchRow("段首缩进两字", indent) { indent = it; prefs.indent = it }
                HorizontalDivider()
                Text("朗读（系统文字转语音，离线引擎优先）", style = MaterialTheme.typography.labelLarge)
                LabeledSlider("语速 " + String.format(java.util.Locale.ROOT, "%.1f", rate), rate, 0.5f..2.5f) { rate = it; prefs.ttsRate = it; ReadAloud.rate = it }
                LabeledSlider("音调 " + String.format(java.util.Locale.ROOT, "%.1f", pitch), pitch, 0.5f..2f) { pitch = it; prefs.ttsPitch = it; ReadAloud.pitch = it }
                Text("语速和音调从下一句开始生效。没有声音时，请在系统设置 → 无障碍 / 文字转语音 中选择引擎并下载中文离线语音。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

data class ReaderColors(val background: Color, val text: Color, val muted: Color)

@Composable
private fun ChromeButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 4.dp)) {
        Icon(icon, contentDescription = label)
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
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
            if (listState.isScrollInProgress) onPos(BookPos(pos.chapter, (i - 1).coerceIn(0, (chapter.blocks.size - 1).coerceAtLeast(0)), 0))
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
                        modifier = Modifier.fillMaxWidth().padding(top = if (b.heading > 0) (textSize * 0.8f).dp else 0.dp, bottom = (textSize * 0.55f).dp),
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
