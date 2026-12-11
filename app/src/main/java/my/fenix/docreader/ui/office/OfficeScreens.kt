package my.fenix.docreader.ui.office

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.withContext
import my.fenix.docreader.appGraph
import my.fenix.docreader.data.DocRef
import my.fenix.docreader.data.ReadingMode
import my.fenix.docreader.office.Align
import my.fenix.docreader.office.CellRef
import my.fenix.docreader.office.DocBlock
import my.fenix.docreader.office.DocxDocument
import my.fenix.docreader.office.DocxParser
import my.fenix.docreader.office.OoxmlPackage
import my.fenix.docreader.office.Presentation
import my.fenix.docreader.office.PptxParser
import my.fenix.docreader.office.SheetData
import my.fenix.docreader.office.SlideItem
import my.fenix.docreader.office.TextRun
import my.fenix.docreader.office.Workbook
import my.fenix.docreader.office.XlsxParser
import my.fenix.docreader.ui.ErrorView
import my.fenix.docreader.ui.Loading
import my.fenix.docreader.ui.OpenLinkDialog
import my.fenix.docreader.ui.PaperColors
import my.fenix.docreader.ui.paperColors
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.asAndroidBitmap

/** Loads a package from the cache copy of a document and closes it when the screen leaves. */
@Composable
private fun <T> rememberOffice(ref: DocRef, ext: String, parse: (OoxmlPackage) -> T): Triple<OoxmlPackage?, T?, String?> {
    val context = LocalContext.current
    var pkg by remember { mutableStateOf<OoxmlPackage?>(null) }
    var data by remember { mutableStateOf<T?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(ref.uri) {
        val r = withContext(Dispatchers.IO) {
            runCatching {
                val file = context.appGraph().files.copyToCache(ref.uri, ext)
                val p = OoxmlPackage(file)
                try {
                    p to parse(p)
                } catch (e: Throwable) {
                    p.close()
                    throw e
                }
            }
        }
        r.fold(
            onSuccess = { (p, d) -> pkg = p; data = d },
            onFailure = { e ->
                error = when (e) {
                    is OutOfMemoryError -> "文档太大，内存不够，无法打开。"
                    is SecurityException -> "没有权限读取这个文件。请从首页「打开文件」重新选择它。"
                    else -> e.message ?: "无法打开这个文档。"
                }
            },
        )
    }
    DisposableEffect(Unit) { onDispose { runCatching { pkg?.close() } } }
    return Triple(pkg, data, error)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OfficeScaffold(
    ref: DocRef,
    subtitle: String?,
    mode: ReadingMode,
    onMode: (ReadingMode) -> Unit,
    onZoom: ((Float) -> Unit)?,
    onClose: () -> Unit,
    snackbar: androidx.compose.material3.SnackbarHostState? = null,
    extraMenu: (@Composable (close: () -> Unit) -> Unit)? = null,
    content: @Composable (PaperColors) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val colors = paperColors(mode)
    BackHandler { onClose() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(ref.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text(subtitle ?: (ref.kind.label + " · 只读"), style = MaterialTheme.typography.bodySmall)
                    }
                },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = {
                    if (onZoom != null) {
                        IconButton(onClick = { onZoom(1f / 1.2f) }) { Icon(Icons.Filled.ZoomOut, "缩小") }
                        IconButton(onClick = { onZoom(1.2f) }) { Icon(Icons.Filled.ZoomIn, "放大") }
                    }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "更多") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (extraMenu != null) {
                            extraMenu { menu = false }
                            HorizontalDivider()
                        }
                        ReadingMode.entries.forEach { m ->
                            DropdownMenuItem(
                                text = { Text((if (m == mode) "✓ " else "    ") + m.label + "模式") },
                                onClick = { onMode(m); menu = false },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { if (snackbar != null) androidx.compose.material3.SnackbarHost(snackbar) },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).background(colors.background)) { content(colors) }
    }
}

@OptIn(FlowPreview::class)
@Composable
private fun RememberListPosition(ref: DocRef, state: LazyListState, ready: Boolean) {
    val graph = LocalContext.current.appGraph()
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        graph.recents.position(ref.uri)?.removePrefix("l:")?.split(':')?.let { p ->
            runCatching { state.scrollToItem(p[0].toInt(), p.getOrNull(1)?.toInt() ?: 0) }
        }
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
            .debounce(400)
            .collect { (i, o) -> graph.recents.savePosition(ref.uri, "l:$i:$o") }
    }
}

fun runsToAnnotated(runs: List<TextRun>, colors: PaperColors, baseSize: Float, onLink: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    for (r in runs) {
        val color = r.style.color?.let { c ->
            val col = Color(c)
            // Keep very dark or very light colors readable on the current paper.
            if (colors.background.luminanceApprox() < 0.3f && col.luminanceApprox() < 0.25f) Color.Unspecified else col
        } ?: Color.Unspecified
        val style = SpanStyle(
            fontWeight = if (r.style.bold) FontWeight.Bold else null,
            fontStyle = if (r.style.italic) FontStyle.Italic else null,
            textDecoration = when {
                r.style.underline && r.style.strike -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
                r.style.underline || r.link != null -> TextDecoration.Underline
                r.style.strike -> TextDecoration.LineThrough
                else -> null
            },
            fontSize = r.style.sizePt?.let { (it / 11f * baseSize).coerceIn(baseSize * 0.6f, baseSize * 2.6f).sp } ?: androidx.compose.ui.unit.TextUnit.Unspecified,
            color = if (r.link != null) colors.link else color,
            baselineShift = when {
                r.style.superscript -> BaselineShift.Superscript
                r.style.subscript -> BaselineShift.Subscript
                else -> null
            },
        )
        val link = r.link
        if (link != null && !link.startsWith("#")) {
            withLink(LinkAnnotation.Clickable(link) { onLink(link) }) { withStyle(style) { append(r.text) } }
        } else {
            withStyle(style) { append(r.text) }
        }
    }
}

private fun Color.luminanceApprox(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

// ---------------------------------------------------------------- DOCX

@Composable
fun DocxScreen(ref: DocRef, onClose: () -> Unit) {
    val context = LocalContext.current
    val graph = remember { context.appGraph() }
    var mode by remember { mutableStateOf(graph.settings.readingMode) }
    var size by remember { mutableFloatStateOf(graph.settings.textSizeSp) }
    var link by remember { mutableStateOf<String?>(null) }
    val (pkg, doc, error) = rememberOffice(ref, "docx") { DocxParser.parse(it) }
    val state = rememberLazyListState()
    RememberListPosition(ref, state, doc != null)
    val snackbar = remember { androidx.compose.material3.SnackbarHostState() }
    val exportPdf = my.fenix.docreader.ui.export.rememberPdfExport(
        suggestedName = ref.name,
        blocks = { doc?.let { my.fenix.docreader.export.ExportModel.fromDocx(it.blocks) } ?: emptyList() },
        imageLoader = { part -> pkg?.let { p -> OfficeImages.load(p, part, 2000)?.let { it.asAndroidBitmap() } } },
        snackbar = snackbar,
    )
    OfficeScaffold(
        ref, if (doc?.truncated == true) "内容太多，只显示了前面一部分" else null, mode,
        onMode = { mode = it; graph.settings.readingMode = it },
        onZoom = { f -> size = (size * f).coerceIn(10f, 36f); graph.settings.textSizeSp = size },
        onClose = onClose,
        snackbar = snackbar,
        extraMenu = { close ->
            DropdownMenuItem(text = { Text("导出为 PDF…") }, enabled = doc != null, onClick = { close(); exportPdf() })
        },
    ) { colors ->
        when {
            error != null -> ErrorView(error, onBack = onClose)
            doc == null || pkg == null -> Loading()
            doc.blocks.isEmpty() -> ErrorView("这个文档没有可显示的正文。")
            else -> SelectionContainer {
                LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                    items(doc.blocks.size) { i ->
                        DocBlockView(doc.blocks[i], pkg, colors, size) { link = it }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }
    link?.let { url ->
        OpenLinkDialog(url, onOpen = {
            link = null
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        }, onDismiss = { link = null })
    }
}

@Composable
private fun DocBlockView(block: DocBlock, pkg: OoxmlPackage, colors: PaperColors, size: Float, onLink: (String) -> Unit) {
    when (block) {
        is DocBlock.Paragraph -> {
            val scale = when (block.heading) { 1 -> 1.6f; 2 -> 1.4f; 3 -> 1.25f; 4 -> 1.12f; 0 -> 1f; else -> 1.05f }
            val style = TextStyle(
                color = colors.text,
                fontSize = (size * scale).sp,
                lineHeight = (size * scale * 1.5f).sp,
                fontWeight = if (block.heading > 0) FontWeight.Bold else null,
                textAlign = when (block.align) { Align.CENTER -> TextAlign.Center; Align.END -> TextAlign.End; else -> TextAlign.Start },
            )
            Row(Modifier.fillMaxWidth().padding(start = (block.indent * 16).dp)) {
                if (!block.listLabel.isNullOrEmpty()) {
                    Text(block.listLabel + " ", style = style)
                }
                Text(runsToAnnotated(block.runs, colors, size * scale, onLink), style = style, modifier = Modifier.weight(1f))
            }
        }
        is DocBlock.Table -> DocTable(block, pkg, colors, size, onLink)
        is DocBlock.Image -> OfficeImage(pkg, block.part, block.widthEmu, block.heightEmu)
        DocBlock.PageBreak -> HorizontalDivider(color = colors.border, thickness = 2.dp, modifier = Modifier.padding(vertical = 8.dp))
    }
}

@Composable
private fun DocTable(t: DocBlock.Table, pkg: OoxmlPackage, colors: PaperColors, size: Float, onLink: (String) -> Unit) {
    val cols = t.rows.maxOfOrNull { row -> row.sumOf { it.colSpan } } ?: 0
    if (cols == 0) return
    val colWidth = 140.dp
    Box(Modifier.horizontalScroll(rememberScrollState())) {
        Column(Modifier.border(1.dp, colors.border)) {
            t.rows.forEach { row ->
                Row(Modifier.height(IntrinsicSize.Min)) {
                    row.forEach { cell ->
                        Column(
                            Modifier.width(colWidth * cell.colSpan).fillMaxHeight().border(0.5.dp, colors.border).padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            if (!cell.mergedAbove) cell.blocks.forEach { DocBlockView(it, pkg, colors, size * 0.9f, onLink) }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- PPTX

@Composable
fun PptxScreen(ref: DocRef, onClose: () -> Unit) {
    val context = LocalContext.current
    val graph = remember { context.appGraph() }
    var mode by remember { mutableStateOf(graph.settings.readingMode) }
    var size by remember { mutableFloatStateOf(graph.settings.textSizeSp) }
    var showNotes by remember { mutableStateOf(true) }
    val (pkg, pres, error) = rememberOffice(ref, "pptx") { PptxParser.parse(it) }
    val state = rememberLazyListState()
    RememberListPosition(ref, state, pres != null)
    val visible = state.firstVisibleItemIndex + 1
    OfficeScaffold(
        ref,
        pres?.let { "第 " + visible.coerceAtMost(it.slides.size) + " / " + it.slides.size + " 页" + if (it.truncated) "（只显示前 " + it.slides.size + " 页）" else "" },
        mode,
        onMode = { mode = it; graph.settings.readingMode = it },
        onZoom = { f -> size = (size * f).coerceIn(10f, 36f); graph.settings.textSizeSp = size },
        onClose = onClose,
    ) { colors ->
        when {
            error != null -> ErrorView(error, onBack = onClose)
            pres == null || pkg == null -> Loading()
            pres.slides.isEmpty() -> ErrorView("这个演示文稿没有幻灯片。")
            else -> SelectionContainer {
                LazyColumn(state = state, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(pres.slides, key = { it.index }) { slide ->
                        Card(colors = CardDefaults.cardColors(containerColor = colors.codeBg), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("幻灯片 " + (slide.index + 1), style = TextStyle(color = colors.muted, fontSize = (size * 0.75f).sp))
                                slide.items.forEach { item -> SlideItemView(item, pkg, colors, size) }
                                if (slide.items.isEmpty()) Text("（这一页没有文字或图片）", style = TextStyle(color = colors.muted, fontSize = size.sp))
                                if (showNotes && slide.notes.isNotEmpty()) {
                                    HorizontalDivider(color = colors.border)
                                    Text("备注", style = TextStyle(color = colors.muted, fontSize = (size * 0.8f).sp, fontWeight = FontWeight.Bold))
                                    slide.notes.forEach { Text(it, style = TextStyle(color = colors.muted, fontSize = (size * 0.85f).sp)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlideItemView(item: SlideItem, pkg: OoxmlPackage, colors: PaperColors, size: Float) {
    when (item) {
        is SlideItem.TextBox -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item.paragraphs.forEach { p ->
                val scale = if (item.isTitle) 1.45f else 1f
                val style = TextStyle(
                    color = colors.text,
                    fontSize = (size * scale).sp,
                    lineHeight = (size * scale * 1.4f).sp,
                    fontWeight = if (item.isTitle) FontWeight.Bold else null,
                )
                Row(Modifier.padding(start = (p.level * 18).dp)) {
                    if (!p.bullet.isNullOrEmpty() && !item.isTitle) Text(p.bullet + " ", style = style)
                    Text(runsToAnnotated(p.runs, colors, size * scale) {}, style = style)
                }
            }
        }
        is SlideItem.Picture -> OfficeImage(pkg, item.part, 0, 0, Modifier.fillMaxWidth())
        is SlideItem.Table -> {
            val cols = item.rows.maxOfOrNull { it.size } ?: 0
            Box(Modifier.horizontalScroll(rememberScrollState())) {
                Column(Modifier.border(1.dp, colors.border)) {
                    item.rows.forEach { row ->
                        Row(Modifier.height(IntrinsicSize.Min)) {
                            for (c in 0 until cols) {
                                Box(Modifier.width(120.dp).fillMaxHeight().border(0.5.dp, colors.border).padding(6.dp)) {
                                    Text(row.getOrNull(c).orEmpty(), style = TextStyle(color = colors.text, fontSize = (size * 0.85f).sp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- XLSX

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XlsxScreen(ref: DocRef, onClose: () -> Unit) {
    val context = LocalContext.current
    val graph = remember { context.appGraph() }
    var mode by remember { mutableStateOf(graph.settings.readingMode) }
    var zoom by remember { mutableFloatStateOf(1f) }
    val (pkg, wb, error) = rememberOffice(ref, "xlsx") { XlsxParser.openWorkbook(it) }
    var tab by remember { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<SheetData?>(null) }
    var sheetError by remember { mutableStateOf<String?>(null) }
    var cellDetail by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(wb, tab) {
        val book = wb ?: return@LaunchedEffect
        val p = pkg ?: return@LaunchedEffect
        val info = book.sheets.getOrNull(tab) ?: return@LaunchedEffect
        sheet = null
        sheetError = null
        val r = withContext(Dispatchers.IO) { runCatching { XlsxParser.readSheet(p, book, info) } }
        r.fold(
            onSuccess = { sheet = it },
            onFailure = { e -> sheetError = if (e is OutOfMemoryError) "这个工作表太大，内存不够。" else (e.message ?: "无法读取工作表") },
        )
    }

    OfficeScaffold(
        ref,
        sheet?.let { s -> "单元格 " + s.cellCount + if (s.truncated) "（太大，只显示前 " + XlsxParser.MAX_CELLS + " 个）" else "" },
        mode,
        onMode = { mode = it; graph.settings.readingMode = it },
        onZoom = { f -> zoom = (zoom * f).coerceIn(0.5f, 3f) },
        onClose = onClose,
    ) { colors ->
        when {
            error != null -> ErrorView(error, onBack = onClose)
            wb == null -> Loading()
            wb.sheets.isEmpty() -> ErrorView("这个工作簿没有工作表。")
            else -> Column(Modifier.fillMaxSize()) {
                if (wb.sheets.size > 1) {
                    PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                        wb.sheets.forEachIndexed { i, s ->
                            Tab(selected = i == tab, onClick = { tab = i }, text = { Text(s.name + if (s.hidden) "（隐藏）" else "", maxLines = 1) })
                        }
                    }
                }
                when {
                    sheetError != null -> ErrorView(sheetError!!)
                    sheet == null -> Loading("正在读取工作表…")
                    else -> SheetGrid(sheet!!, colors, zoom) { r, c, v -> cellDetail = (CellRef.columnName(c) + (r + 1)) to v }
                }
            }
        }
    }
    cellDetail?.let { (refName, value) ->
        AlertDialog(
            onDismissRequest = { cellDetail = null },
            title = { Text(refName) },
            text = { SelectionContainer { Text(value) } },
            confirmButton = { TextButton(onClick = { cellDetail = null }) { Text("关闭") } },
        )
    }
}

@Composable
private fun SheetGrid(data: SheetData, colors: PaperColors, zoom: Float, onCell: (Int, Int, String) -> Unit) {
    val density = LocalDensity.current
    val rowH = (26f * zoom)
    val headerW = (44f * zoom)
    val cols = (data.maxCol + 1).coerceAtLeast(1)
    val widthsDp = remember(data, zoom) {
        FloatArray(cols) { c ->
            if (c in data.hiddenCols) 0f else ((data.colWidthsChars[c] ?: 8.43f) * 7.5f + 6f).coerceIn(24f, 600f) * zoom
        }
    }
    val starts = remember(widthsDp) {
        val s = FloatArray(cols + 1)
        for (i in 0 until cols) s[i + 1] = s[i] + widthsDp[i]
        s
    }
    val totalW = starts[cols]
    var scrollX by remember(data) { mutableFloatStateOf(0f) }
    var viewportW by remember { mutableFloatStateOf(1000f) }
    val maxScroll = (totalW + headerW - viewportW).coerceAtLeast(0f)
    val hState = rememberScrollableState { delta ->
        val dpDelta = with(density) { delta.toDp().value }
        val old = scrollX
        scrollX = (scrollX - dpDelta).coerceIn(0f, maxScroll)
        with(density) { -(scrollX - old).dp.toPx() }
    }
    // Merged areas by their top-left cell, and the cells they hide.
    val mergeStarts = remember(data) { data.merges.associateBy { it.firstRow.toLong() shl 20 or it.firstCol.toLong() } }
    val hidden = remember(data) {
        val set = HashSet<Long>()
        for (m in data.merges) {
            if ((m.lastRow - m.firstRow + 1).toLong() * (m.lastCol - m.firstCol + 1) > 20_000) continue
            for (r in m.firstRow..m.lastRow) for (c in m.firstCol..m.lastCol) {
                if (r != m.firstRow || c != m.firstCol) set.add(r.toLong() shl 20 or c.toLong())
            }
        }
        set
    }
    val textStyle = TextStyle(color = colors.text, fontSize = (13f * zoom).sp)
    val headStyle = TextStyle(color = colors.muted, fontSize = (11f * zoom).sp, textAlign = TextAlign.Center)
    val rowsCount = (data.maxRow + 1).coerceAtLeast(1)

    fun visibleCols(): IntRange {
        val left = scrollX
        val right = scrollX + viewportW
        var a = java.util.Arrays.binarySearch(starts, left)
        if (a < 0) a = (-a - 2).coerceAtLeast(0)
        var b = java.util.Arrays.binarySearch(starts, right)
        if (b < 0) b = (-b - 1)
        return a.coerceAtMost(cols - 1)..(b.coerceAtMost(cols - 1))
    }

    Column(
        Modifier.fillMaxSize()
            .androidxOnSize { w -> viewportW = with(density) { w.toDp().value } }
            .scrollable(hState, Orientation.Horizontal),
    ) {
        // Column letters
        Row(Modifier.height(rowH.dp).fillMaxWidth().background(colors.codeBg)) {
            Box(Modifier.width(headerW.dp).fillMaxHeight().border(0.5.dp, colors.border))
            Box(Modifier.fillMaxSize().clipToBoundsCompat()) {
                for (c in visibleCols()) {
                    if (widthsDp[c] <= 0f) continue
                    Box(
                        Modifier.offset { IntOffset(((starts[c] - scrollX) * density.density).roundToInt(), 0) }
                            .width(widthsDp[c].dp).fillMaxHeight().border(0.5.dp, colors.border),
                        contentAlignment = Alignment.Center,
                    ) { Text(CellRef.columnName(c), style = headStyle, maxLines = 1) }
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(rowsCount) { r ->
                val row = data.row(r)
                Row(Modifier.height(rowH.dp).fillMaxWidth()) {
                    Box(Modifier.width(headerW.dp).fillMaxHeight().background(colors.codeBg).border(0.5.dp, colors.border), contentAlignment = Alignment.Center) {
                        Text((r + 1).toString(), style = headStyle, maxLines = 1)
                    }
                    Box(Modifier.fillMaxSize()) {
                        for (c in visibleCols()) {
                            if (widthsDp[c] <= 0f) continue
                            val key = r.toLong() shl 20 or c.toLong()
                            if (key in hidden) continue
                            val merge = mergeStarts[key]
                            val w = if (merge != null) starts[(merge.lastCol + 1).coerceAtMost(cols)] - starts[c] else widthsDp[c]
                            val h = if (merge != null) rowH * (merge.lastRow - merge.firstRow + 1) else rowH
                            val v = row?.valueAt(c)
                            val numeric = v != null && v.isNotEmpty() && (v[0].isDigit() || v[0] == '-') && v.toDoubleOrNull() != null
                            Box(
                                Modifier.offset { IntOffset(((starts[c] - scrollX) * density.density).roundToInt(), 0) }
                                    .width(w.dp).requiredHeightCompat(h.dp)
                                    .background(if (merge != null) colors.background else Color.Transparent)
                                    .border(0.5.dp, colors.border)
                                    .clickable(enabled = v != null) { onCell(r, c, v.orEmpty()) }
                                    .padding(horizontal = 4.dp),
                                contentAlignment = if (merge != null) Alignment.Center else if (numeric) Alignment.CenterEnd else Alignment.CenterStart,
                            ) {
                                if (v != null) Text(v, style = textStyle, maxLines = if (merge != null) 3 else 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.androidxOnSize(block: (Int) -> Unit): Modifier = this.onSizeChanged { block(it.width) }

private fun Modifier.clipToBoundsCompat(): Modifier = this.clipToBounds()

/** Lets a merged cell grow below its row, anchored at the top. */
private fun Modifier.requiredHeightCompat(h: androidx.compose.ui.unit.Dp): Modifier =
    this.wrapContentHeight(Alignment.Top, unbounded = true).height(h)
