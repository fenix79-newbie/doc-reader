package my.fenix.docreader.ui.text

import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import my.fenix.docreader.markdown.MdPaths
import my.fenix.docreader.markdown.TreeDocs
import my.fenix.docreader.ui.markdown.MdImageLoader
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.graphics.asAndroidBitmap
import my.fenix.docreader.ui.markdown.MdImageResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.fenix.docreader.appGraph
import my.fenix.docreader.data.DocRef
import my.fenix.docreader.data.ReadingMode
import my.fenix.docreader.data.TooLargeException
import my.fenix.docreader.domain.Bom
import my.fenix.docreader.domain.DecodedText
import my.fenix.docreader.domain.FileKind
import my.fenix.docreader.domain.TextCodec
import my.fenix.docreader.domain.TextEncoding
import my.fenix.docreader.domain.TextSearchIndex
import my.fenix.docreader.markdown.MdModel
import my.fenix.docreader.ui.ErrorView
import my.fenix.docreader.ui.Loading
import my.fenix.docreader.ui.OpenLinkDialog
import my.fenix.docreader.ui.UnsavedDialog
import my.fenix.docreader.ui.markdown.MarkdownView
import my.fenix.docreader.ui.markdown.headingSlug
import my.fenix.docreader.ui.paperColors

private const val MAX_TEXT_BYTES = 48L * 1024 * 1024
private const val MAX_EDIT_CHARS = 3_000_000

private class Loaded(val bytes: ByteArray, val decoded: DecodedText)

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun TextScreen(ref: DocRef, onClose: () -> Unit, onOpenOther: (Uri) -> Unit, onReadAsBook: (() -> Unit)? = null) {
    val context = LocalContext.current
    val graph = remember { context.appGraph() }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val isMd = ref.kind == FileKind.MARKDOWN

    var loaded by remember { mutableStateOf<Loaded?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf(graph.settings.readingMode) }
    var fontSize by remember { mutableStateOf(graph.settings.textSizeSp) }
    var editing by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(TextFieldValue("")) }
    // Text as last saved or loaded; edits compare against it.
    var baseline by remember { mutableStateOf("") }
    var encoding by remember { mutableStateOf(TextEncoding.UTF8) }
    var bom by remember { mutableStateOf(Bom.NONE) }
    var lineEnding by remember { mutableStateOf("\n") }
    var menu by remember { mutableStateOf(false) }
    var encodingMenu by remember { mutableStateOf(false) }
    var showUnsaved by remember { mutableStateOf(false) }
    var saveDialog by remember { mutableStateOf<SaveTarget?>(null) }
    var pendingLink by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var matchIndex by remember { mutableStateOf(0) }
    var treeUri by remember {
        val stored = graph.recents.position(Uri.parse("tree:" + ref.uri))?.let { Uri.parse(it) }
        mutableStateOf(grantedTreeFor(context, stored, ref.uri))
    }
    var imageEpoch by remember { mutableStateOf(0) }
    var leaveAfterSave by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val colors = paperColors(mode)
    val dirty = editing && edit.text != baseline || (!editing && edit.text != baseline && edit.text.isNotEmpty())

    fun applyDecoded(d: DecodedText) {
        encoding = d.detection.encoding
        bom = d.detection.bom
        lineEnding = d.lineEnding
        baseline = d.text
        edit = TextFieldValue(d.text)
    }

    LaunchedEffect(ref.uri) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = graph.files.readAll(ref.uri, MAX_TEXT_BYTES)
                Loaded(bytes, TextCodec.decode(bytes, null))
            }
        }
        result.fold(
            onSuccess = {
                loaded = it
                applyDecoded(it.decoded)
            },
            onFailure = { e ->
                error = when (e) {
                    is TooLargeException -> "文件超过 48 MB，太大了，无法作为文本打开。"
                    is SecurityException -> "没有权限读取这个文件。请从首页「打开文件」重新选择它。"
                    else -> "无法读取：" + (e.message ?: e.javaClass.simpleName)
                }
            },
        )
    }

    val chunks = remember(baseline) { TextChunks.split(baseline) }
    val searchIndex = remember(baseline, query) { TextSearchIndex.build(baseline, query) }
    val mdBlocks = remember(baseline, isMd) { if (isMd) runCatching { MdModel.parse(baseline) }.getOrDefault(emptyList()) else emptyList() }

    // Restore and remember the reading position.
    LaunchedEffect(loaded) {
        if (loaded == null) return@LaunchedEffect
        graph.recents.position(ref.uri)?.let { pos ->
            val parts = pos.removePrefix("t:").split(':')
            val idx = parts.getOrNull(0)?.toIntOrNull() ?: 0
            val off = parts.getOrNull(1)?.toIntOrNull() ?: 0
            runCatching { listState.scrollToItem(idx, off) }
        }
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .debounce(400)
            .collect { (i, o) -> graph.recents.savePosition(ref.uri, "t:$i:$o") }
    }

    fun persistTree(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        graph.recents.savePosition(Uri.parse("tree:" + ref.uri), uri.toString())
        MdImageCache.clear()
        treeUri = uri
        imageEpoch++ // every image, including placeholders already on screen, loads again
        val outside = TreeDocs.isKnownOutside(uri.toString(), ref.uri.toString())
        scope.launch {
            snackbar.showSnackbar(
                if (outside) "你选的文件夹不包含这个文档，图片可能找不到。请选择文档所在的文件夹。" else "已授权，正在加载图片",
            )
        }
    }

    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) persistTree(uri)
    }
    fun pickTree() = treePicker.launch(pickerHint(ref.uri))

    val imageSource = remember(treeUri, ref.uri) { MdImageSource(context, ref.uri, ref.name, treeUri) }
    val imageLoader: MdImageLoader = { src -> imageSource.load(src) }
    val exportPdf = my.fenix.docreader.ui.export.rememberPdfExport(
        suggestedName = ref.name,
        blocks = {
            if (isMd) my.fenix.docreader.export.ExportModel.fromMarkdown(MdModel.parse(edit.text))
            else my.fenix.docreader.export.ExportModel.fromText(edit.text, ref.name.substringBeforeLast('.'))
        },
        imageLoader = { src -> (imageSource.load(src) as? MdImageResult.Loaded)?.bitmap?.asAndroidBitmap() },
        snackbar = snackbar,
    )
    val localImages = remember(mdBlocks) { MdModel.imageSources(mdBlocks).filter { MdPaths.isLocal(it) } }

    fun doSave(target: SaveTarget, chosen: TextEncoding) {
        val text = edit.text
        val useBom = if (chosen == encoding) bom else Bom.NONE
        scope.launch {
            val encoded = TextCodec.encode(text, chosen, useBom, lineEnding)
            val bytes = encoded.bytes
            if (bytes == null) {
                snackbar.showSnackbar("有字符无法用 " + chosen.label + " 保存，请改用 UTF-8。")
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    when (target) {
                        SaveTarget.InPlace -> graph.files.overwrite(ref.uri) { it.write(bytes) }
                        is SaveTarget.NewFile -> graph.files.writeNew(target.uri) { it.write(bytes) }
                    }
                }
            }
            result.fold(
                onSuccess = {
                    if (target is SaveTarget.NewFile) {
                        snackbar.showSnackbar("已另存为新文件")
                        baseline = text
                        onOpenOther(target.uri)
                    } else {
                        baseline = text
                        encoding = chosen
                        bom = useBom
                        snackbar.showSnackbar("已保存（" + chosen.label + "）")
                        if (leaveAfterSave) onClose()
                    }
                },
                onFailure = { e ->
                    snackbar.showSnackbar(
                        if (target == SaveTarget.InPlace) "这个位置不允许直接保存，请用「另存为」。" else "保存失败：" + (e.message ?: ""),
                    )
                },
            )
        }
    }

    val createDoc = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(if (isMd) "text/markdown" else "text/plain"),
    ) { uri -> if (uri != null) saveDialog = SaveTarget.NewFile(uri) }

    fun requestSaveInPlace() {
        val canWrite = graph.files.canWrite(ref.uri)
        if (!canWrite) {
            scope.launch { snackbar.showSnackbar("这个文件是只读打开的（例如来自其他应用的「打开方式」），请用「另存为」。") }
            createDoc.launch(ref.name)
        } else {
            saveDialog = SaveTarget.InPlace
        }
    }

    BackHandler {
        when {
            searching -> {
                searching = false
                query = ""
            }
            edit.text != baseline -> showUnsaved = true
            else -> onClose()
        }
    }

    DisposableEffect(Unit) { onDispose { } }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (searching) {
                TopAppBar(
                    title = {
                        TextField(
                            value = query,
                            onValueChange = {
                                query = it
                                matchIndex = 0
                            },
                            placeholder = { Text("查找") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    navigationIcon = { IconButton(onClick = { searching = false; query = "" }) { Icon(Icons.Filled.Close, "关闭查找") } },
                    actions = {
                        Text(if (searchIndex.count == 0) "0" else "" + (matchIndex + 1) + "/" + searchIndex.count, style = MaterialTheme.typography.bodySmall)
                        IconButton(onClick = {
                            if (searchIndex.count > 0) {
                                matchIndex = (matchIndex - 1 + searchIndex.count) % searchIndex.count
                                scope.launch { listState.animateScrollToItem(chunks.chunkOf(searchIndex.positions[matchIndex])) }
                            }
                        }) { Icon(Icons.Filled.KeyboardArrowUp, "上一个") }
                        IconButton(onClick = {
                            if (searchIndex.count > 0) {
                                matchIndex = (matchIndex + 1) % searchIndex.count
                                scope.launch { listState.animateScrollToItem(chunks.chunkOf(searchIndex.positions[matchIndex])) }
                            }
                        }) { Icon(Icons.Filled.KeyboardArrowDown, "下一个") }
                    },
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text((if (edit.text != baseline) "• " else "") + ref.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            Text(encoding.label + if (bom != Bom.NONE) " BOM" else "", style = MaterialTheme.typography.bodySmall)
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { if (edit.text != baseline) showUnsaved = true else onClose() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                        }
                    },
                    actions = {
                        if (!editing && !isMd) IconButton(onClick = { searching = true }) { Icon(Icons.Filled.Search, "查找") }
                        if (loaded != null) {
                            IconButton(onClick = {
                                if (!editing && baseline.length > MAX_EDIT_CHARS) {
                                    scope.launch { snackbar.showSnackbar("文件太大（超过 300 万字），只能阅读，不能编辑。") }
                                } else {
                                    editing = !editing
                                }
                            }) {
                                Icon(if (editing) Icons.Filled.Visibility else Icons.Filled.Edit, if (editing) (if (isMd) "预览" else "阅读") else "编辑")
                            }
                        }
                        if (edit.text != baseline) IconButton(onClick = { requestSaveInPlace() }) { Icon(Icons.Filled.Save, "保存") }
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "更多") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("保存") }, onClick = { menu = false; requestSaveInPlace() })
                            DropdownMenuItem(text = { Text("另存为…") }, onClick = { menu = false; createDoc.launch(ref.name) })
                            DropdownMenuItem(text = { Text("导出为 PDF…") }, onClick = { menu = false; exportPdf() })
                            if (onReadAsBook != null) DropdownMenuItem(text = { Text("小说阅读模式") }, onClick = {
                                menu = false
                                if (edit.text != baseline) scope.launch { snackbar.showSnackbar("请先保存修改，再进入小说阅读模式。") } else onReadAsBook()
                            })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("编码：" + encoding.label) }, onClick = { menu = false; encodingMenu = true })
                            DropdownMenuItem(text = { Text("字号放大") }, onClick = {
                                fontSize = (fontSize + 1f).coerceAtMost(36f); graph.settings.textSizeSp = fontSize
                            })
                            DropdownMenuItem(text = { Text("字号缩小") }, onClick = {
                                fontSize = (fontSize - 1f).coerceAtLeast(10f); graph.settings.textSizeSp = fontSize
                            })
                            HorizontalDivider()
                            ReadingMode.entries.forEach { m ->
                                DropdownMenuItem(
                                    text = { Text((if (m == mode) "✓ " else "    ") + m.label + "模式") },
                                    onClick = { mode = m; graph.settings.readingMode = m; menu = false },
                                )
                            }
                            if (isMd) {
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("授权所在文件夹以显示图片") }, onClick = { menu = false; pickTree() })
                            }
                        }
                    },
                )
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).background(colors.background)) {
            when {
                error != null -> ErrorView(error!!, onBack = onClose)
                loaded == null -> Loading()
                editing -> BasicTextField(
                    value = edit,
                    onValueChange = { edit = it },
                    textStyle = TextStyle(
                        color = colors.text,
                        fontSize = fontSize.sp,
                        lineHeight = (fontSize * 1.5f).sp,
                        fontFamily = if (isMd) FontFamily.Monospace else FontFamily.Default,
                    ),
                    cursorBrush = SolidColor(colors.link),
                    modifier = Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
                )
                isMd -> Column(Modifier.fillMaxSize()) {
                  if (treeUri == null && localImages.isNotEmpty()) {
                    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "这篇文档里有本地图片（共 " + localImages.size + " 张）。授权它所在的文件夹后才能显示。",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Button(onClick = { pickTree() }) { Text("授权所在文件夹以显示图片") }
                        }
                    }
                  }
                  MarkdownView(
                    blocks = if (edit.text == baseline) mdBlocks else remember(edit.text) { runCatching { MdModel.parse(edit.text) }.getOrDefault(emptyList()) },
                    colors = colors,
                    fontSize = fontSize,
                    state = listState,
                    loadImage = imageLoader,
                    onLink = { link ->
                        if (link.startsWith("#")) {
                            val slug = link.removePrefix("#").lowercase()
                            val idx = mdBlocks.indexOfFirst { b ->
                                b is my.fenix.docreader.markdown.MdBlock.Heading && headingSlug(b.spans.joinToString("") { it.text }) == slug
                            }
                            if (idx >= 0) scope.launch { listState.animateScrollToItem(idx) }
                        } else {
                            pendingLink = link
                        }
                    },
                    onImageMissing = { pickTree() },
                    reloadKey = treeUri.toString() + "#" + imageEpoch,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                  )
                }
                else -> SelectionContainer {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
                        itemsIndexed(chunks.parts) { i, part ->
                            val start = chunks.starts[i]
                            val hits = searchIndex.inRange(start, start + part.length)
                            val current = searchIndex.positions.getOrNull(matchIndex)
                            val styled = if (hits.isEmpty()) {
                                buildAnnotatedString { append(part) }
                            } else {
                                buildAnnotatedString {
                                    append(part)
                                    for (h in hits) {
                                        val a = h - start
                                        val b = (a + query.length).coerceAtMost(part.length)
                                        addStyle(SpanStyle(background = if (h == current) Color(0xFFFF9800) else Color(0x88FFEB3B)), a, b)
                                    }
                                }
                            }
                            Text(styled, style = TextStyle(color = colors.text, fontSize = fontSize.sp, lineHeight = (fontSize * 1.6f).sp))
                        }
                    }
                }
            }
        }
    }

    if (encodingMenu) {
        AlertDialog(
            onDismissRequest = { encodingMenu = false },
            title = { Text("选择编码") },
            text = {
                Column {
                    Text("出现乱码时换一种编码试试。", style = MaterialTheme.typography.bodySmall)
                    TextEncoding.entries.forEach { e ->
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = e == encoding, onClick = {
                                val l = loaded ?: return@selectable
                                if (edit.text != baseline) {
                                    scope.launch { snackbar.showSnackbar("请先保存或撤销修改，再切换编码。") }
                                } else {
                                    applyDecoded(TextCodec.decode(l.bytes, e))
                                }
                                encodingMenu = false
                            }).padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = e == encoding, onClick = null)
                            Text(e.label, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { encodingMenu = false }) { Text("关闭") } },
        )
    }

    saveDialog?.let { target ->
        val canKeep = TextCodec.firstUnmappable(edit.text, encoding) < 0
        var choice by remember(target) { mutableStateOf(if (canKeep) encoding else TextEncoding.UTF8) }
        AlertDialog(
            onDismissRequest = { saveDialog = null; leaveAfterSave = false },
            title = { Text(if (target == SaveTarget.InPlace) "保存" else "另存为") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = choice == encoding, enabled = canKeep, onClick = { choice = encoding }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice == encoding, onClick = null, enabled = canKeep)
                        Text("保持原编码（" + encoding.label + "）", modifier = Modifier.padding(start = 8.dp))
                    }
                    if (encoding != TextEncoding.UTF8) {
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = choice == TextEncoding.UTF8, onClick = { choice = TextEncoding.UTF8 }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = choice == TextEncoding.UTF8, onClick = null)
                            Text("改用 UTF-8", modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    if (!canKeep) {
                        Text("新内容里有 " + encoding.label + " 无法表示的字符（例如表情符号），只能用 UTF-8 保存。", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Text("换行符保持原样（" + when (lineEnding) { "\r\n" -> "Windows CRLF"; "\r" -> "CR"; else -> "LF" } + "）。", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { saveDialog = null; doSave(target, choice) }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { saveDialog = null; leaveAfterSave = false }) { Text("取消") } },
        )
    }

    if (showUnsaved) {
        UnsavedDialog(
            onSave = {
                showUnsaved = false
                leaveAfterSave = true
                requestSaveInPlace()
            },
            onDiscard = {
                showUnsaved = false
                onClose()
            },
            onCancel = { showUnsaved = false },
        )
    }

    pendingLink?.let { link ->
        OpenLinkDialog(
            url = link,
            onOpen = {
                pendingLink = null
                runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(link))) }
            },
            onDismiss = { pendingLink = null },
        )
    }
}

private sealed class SaveTarget {
    object InPlace : SaveTarget()
    data class NewFile(val uri: Uri) : SaveTarget()
}

/** Splits long text into paragraphs-sized pieces so the list stays fast on big novels. */
class TextChunks(val parts: List<String>, val starts: IntArray) {
    fun chunkOf(offset: Int): Int {
        val i = starts.toList().binarySearch(offset)
        return if (i >= 0) i else (-i - 2).coerceAtLeast(0)
    }

    companion object {
        fun split(text: String, target: Int = 3000): TextChunks {
            val parts = ArrayList<String>()
            val starts = ArrayList<Int>()
            var i = 0
            while (i < text.length) {
                var end = (i + target).coerceAtMost(text.length)
                if (end < text.length) {
                    val nl = text.indexOf('\n', end)
                    end = if (nl in end until (end + 2000).coerceAtMost(text.length)) nl + 1 else end
                }
                starts.add(i)
                parts.add(text.substring(i, end).removeSuffix("\n"))
                i = end
            }
            if (parts.isEmpty()) {
                parts.add("")
                starts.add(0)
            }
            return TextChunks(parts, starts.toIntArray())
        }
    }
}

internal fun decodeSampled(bytes: ByteArray, maxSide: Int = 2048): ImageBitmap? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    if (opts.outWidth <= 0) return null
    var sample = 1
    while (opts.outWidth / sample > maxSide || opts.outHeight / sample > maxSide) sample *= 2
    val real = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, real)?.asImageBitmap()
}
