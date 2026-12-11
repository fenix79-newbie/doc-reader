package my.fenix.docreader.ui.tools

import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileCopy
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.fenix.docreader.data.appGraph
import my.fenix.docreader.data.DocRef
import my.fenix.docreader.pdf.PageEdit
import my.fenix.docreader.pdf.PageOps
import my.fenix.docreader.pdf.PdfSession
import my.fenix.docreader.pdf.WrongPasswordException
import my.fenix.docreader.ui.ConfirmDialog
import my.fenix.docreader.ui.ErrorView
import my.fenix.docreader.ui.Loading
import my.fenix.docreader.ui.PasswordDialog
import java.io.File

private data class PageItem(val index: Int, val rotate: Int = 0, val key: Long = nextKey++)
private var nextKey = 1L

private enum class SaveKind { ALL, SELECTED }

/**
 * Thumbnail grid for one PDF: long-press and drag to reorder, tap to select, rotate, delete,
 * extract and split. Always writes a new file unless the user explicitly overwrites.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageManagerScreen(ref: DocRef, onClose: () -> Unit, onOpenResult: (Uri) -> Unit) {
    val context = LocalContext.current
    val graph = remember { context.appGraph() }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var file by remember { mutableStateOf<File?>(null) }
    var session by remember { mutableStateOf<PdfSession?>(null) }
    var password by remember { mutableStateOf<String?>(null) }
    var askPassword by remember { mutableStateOf(false) }
    var wrongPassword by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val items = remember { mutableStateListOf<PageItem>() }
    val selected = remember { mutableStateMapOf<Long, Boolean>() }
    var dirty by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var splitDialog by remember { mutableStateOf(false) }
    var confirmOverwrite by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf(SaveKind.ALL) }
    var pendingSplit by remember { mutableStateOf<List<List<PageItem>>>(emptyList()) }
    val canWrite = remember(ref.uri) { runCatching { graph.files.canWrite(ref.uri) }.getOrDefault(false) }

    suspend fun openWith(pw: String?) {
        val f = file ?: return
        try {
            val s = PdfSession.open(context, f, pw)
            session?.close()
            session = s
            password = pw
            askPassword = false
            items.clear()
            items.addAll((0 until s.pageCount).map { PageItem(it) })
        } catch (_: WrongPasswordException) {
            wrongPassword = pw != null
            askPassword = true
        } catch (e: Exception) {
            error = e.message ?: "无法打开这个 PDF。"
        }
    }

    LaunchedEffect(ref.uri) {
        try {
            file = withContext(Dispatchers.IO) { graph.files.copyToCache(ref.uri, "pdf") }
            openWith(null)
        } catch (e: Exception) {
            error = e.message ?: "无法读取文件。"
        }
    }
    DisposableEffect(Unit) { onDispose { session?.close() } }

    fun edits(list: List<PageItem>) = list.map { PageEdit(it.index, it.rotate) }
    val selectedItems = items.filter { selected[it.key] == true }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val f = file
        if (uri == null || f == null) return@rememberLauncherForActivityResult
        val list = if (pendingSave == SaveKind.SELECTED) selectedItems else items.toList()
        scope.runSave(snackbar, "正在保存…", "已保存为新文件", onOpen = { onOpenResult(uri) }) {
            writeVia(graph, uri) { out -> PageOps.rearrange(f, password, edits(list), out) }.also { if (pendingSave == SaveKind.ALL) dirty = false }
        }
    }
    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val f = file
        val parts = pendingSplit
        if (tree == null || f == null || parts.isEmpty()) return@rememberLauncherForActivityResult
        scope.runSave(snackbar, "正在拆分…", "已拆分为 " + parts.size + " 个文件", onOpen = null) {
            withContext(Dispatchers.IO) {
                val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                var total = 0L
                val base = baseName(ref.name)
                parts.forEachIndexed { i, part ->
                    val uri = DocumentsContract.createDocument(context.contentResolver, dir, "application/pdf", base + "-" + (i + 1) + ".pdf")
                        ?: throw java.io.IOException("无法在所选文件夹里创建文件")
                    total += writeVia(graph, uri) { out -> PageOps.rearrange(f, password, edits(part), out) }
                }
                total
            }
        }
    }

    fun leave() { if (dirty) confirmLeave = true else onClose() }
    androidx.activity.compose.BackHandler { leave() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("页面管理", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (selectedItems.isEmpty()) ref.name + " · " + items.size + " 页" else "已选 " + selectedItems.size + " 页",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = { leave() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = {
                    IconButton(onClick = { pendingSave = SaveKind.ALL; saveLauncher.launch(baseName(ref.name) + "-已编辑.pdf") }, enabled = items.isNotEmpty()) {
                        Icon(Icons.Filled.Save, "另存为新文件")
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "更多") }
                        DropdownMenu(menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("拆分…") }, leadingIcon = { Icon(Icons.Filled.CallSplit, null) }, onClick = { menu = false; splitDialog = true })
                            DropdownMenuItem(
                                text = { Text("覆盖原文件…") },
                                enabled = canWrite && dirty,
                                onClick = { menu = false; confirmOverwrite = true },
                            )
                            DropdownMenuItem(text = { Text("恢复原始顺序") }, onClick = {
                                menu = false
                                val n = session?.pageCount ?: 0
                                items.clear(); items.addAll((0 until n).map { PageItem(it) }); selected.clear(); dirty = false
                            })
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (items.isNotEmpty()) BottomAppBar {
                val any = selectedItems.isNotEmpty()
                IconButton(onClick = {
                    if (selectedItems.size == items.size) selected.clear() else items.forEach { selected[it.key] = true }
                }) { Icon(Icons.Filled.SelectAll, "全选") }
                IconButton(enabled = any, onClick = {
                    for (i in items.indices) if (selected[items[i].key] == true) items[i] = items[i].copy(rotate = (items[i].rotate + 270) % 360)
                    dirty = true
                }) { Icon(Icons.AutoMirrored.Filled.RotateLeft, "向左旋转") }
                IconButton(enabled = any, onClick = {
                    for (i in items.indices) if (selected[items[i].key] == true) items[i] = items[i].copy(rotate = (items[i].rotate + 90) % 360)
                    dirty = true
                }) { Icon(Icons.AutoMirrored.Filled.RotateRight, "向右旋转") }
                IconButton(enabled = any, onClick = {
                    if (selectedItems.size >= items.size) {
                        scope.launch { snackbar.showSnackbar("至少要保留一页。") }
                    } else {
                        val keys = selectedItems.map { it.key }.toSet()
                        items.removeAll { it.key in keys }
                        selected.clear(); dirty = true
                    }
                }) { Icon(Icons.Filled.Delete, "删除所选页") }
                TextButton(enabled = any, onClick = {
                    pendingSave = SaveKind.SELECTED
                    saveLauncher.launch(baseName(ref.name) + "-提取.pdf")
                }) {
                    Icon(Icons.Filled.FileCopy, null)
                    Text(" 提取为新 PDF")
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val s = session
            when {
                error != null -> ErrorView(error!!, onBack = onClose)
                s == null -> Loading("正在打开…")
                else -> PageGrid(
                    session = s,
                    items = items,
                    selected = selected,
                    onMoved = { dirty = true },
                )
            }
        }
    }

    if (askPassword) {
        PasswordDialog(ref.name, wrongPassword, onSubmit = { pw -> scope.launch { openWith(pw) } }, onCancel = { askPassword = false; onClose() })
    }
    if (splitDialog) {
        SplitDialog(
            count = items.size,
            onDismiss = { splitDialog = false },
            onSplit = { ranges ->
                splitDialog = false
                pendingSplit = ranges.map { r -> r.map { items[it] } }
                scope.launch { snackbar.showSnackbar("请选择保存拆分文件的文件夹") }
                treeLauncher.launch(null)
            },
        )
    }
    if (confirmOverwrite) {
        ConfirmDialog(
            title = "覆盖原文件？",
            text = "会用当前的页面顺序、旋转和删除结果替换原文件，无法撤销。建议优先用「另存为新文件」。",
            confirm = "覆盖",
            onConfirm = {
                confirmOverwrite = false
                val f = file ?: return@ConfirmDialog
                val list = items.toList()
                scope.runSave(snackbar, "正在保存…", "已覆盖原文件", onOpen = null) {
                    writeVia(graph, ref.uri) { out -> PageOps.rearrange(f, password, edits(list), out) }.also { dirty = false }
                }
            },
            onDismiss = { confirmOverwrite = false },
        )
    }
    if (confirmLeave) {
        ConfirmDialog(
            title = "放弃修改？",
            text = "页面修改还没有保存。",
            confirm = "放弃",
            onConfirm = { confirmLeave = false; onClose() },
            onDismiss = { confirmLeave = false },
        )
    }
}

@Composable
private fun PageGrid(
    session: PdfSession,
    items: MutableList<PageItem>,
    selected: MutableMap<Long, Boolean>,
    onMoved: () -> Unit,
) {
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var draggingKey by remember { mutableStateOf<Long?>(null) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }

    fun itemAt(p: Offset) = gridState.layoutInfo.visibleItemsInfo.firstOrNull {
        p.x >= it.offset.x && p.x < it.offset.x + it.size.width && p.y >= it.offset.y && p.y < it.offset.y + it.size.height
    }

    Column(Modifier.fillMaxSize()) {
        Text(
            "点一下选择页面；长按并拖动可调整顺序。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(108.dp),
            state = gridState,
            contentPadding = PaddingValues(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { off ->
                        val hit = itemAt(off)
                        draggingKey = hit?.key as? Long
                        dragPos = off
                    },
                    onDrag = { change, amount ->
                        val key = draggingKey ?: return@detectDragGesturesAfterLongPress
                        change.consume()
                        dragPos += amount
                        val target = itemAt(dragPos)
                        val from = items.indexOfFirst { it.key == key }
                        if (target != null && from >= 0 && target.index != from && target.index in items.indices) {
                            val moved = items.removeAt(from)
                            items.add(target.index, moved)
                            onMoved()
                        }
                        val h = gridState.layoutInfo.viewportSize.height
                        val edge = 80.dp.toPx()
                        if (dragPos.y < edge) scope.launch { gridState.scrollBy(-24f) }
                        else if (dragPos.y > h - edge) scope.launch { gridState.scrollBy(24f) }
                    },
                    onDragEnd = { draggingKey = null },
                    onDragCancel = { draggingKey = null },
                )
            },
        ) {
            itemsIndexed(items, key = { _, it -> it.key }) { position, item ->
                val isSel = selected[item.key] == true
                val dragging = draggingKey == item.key
                PageThumb(
                    session = session,
                    item = item,
                    label = (position + 1).toString() + if (position != item.index) "（原 " + (item.index + 1) + "）" else "",
                    selected = isSel,
                    dragging = dragging,
                    onClick = { if (isSel) selected.remove(item.key) else selected[item.key] = true },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
}

@Composable
private fun PageThumb(
    session: PdfSession,
    item: PageItem,
    label: String,
    selected: Boolean,
    dragging: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val aspect = session.aspect.getOrElse(item.index) { 0.707f }.takeIf { it > 0f } ?: 0.707f
    val bmp by produceState<Bitmap?>(null, item.index) {
        value = runCatching {
            val w = 240
            session.render(item.index, w, (w / aspect).toInt().coerceIn(60, 800))
        }.getOrNull()
    }
    val turned = item.rotate % 180 != 0
    Column(modifier.graphicsLayer { if (dragging) { scaleX = 1.06f; scaleY = 1.06f; alpha = 0.85f } }, horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            border = BorderStroke(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = if (dragging) 8.dp else 1.dp,
            modifier = Modifier.fillMaxWidth().aspectRatio(0.72f).clickable(onClick = onClick),
        ) {
            Box(Modifier.background(Color(0xFFEDEDED)).padding(6.dp), contentAlignment = Alignment.Center) {
                val b = bmp
                if (b != null) {
                    Image(
                        b.asImageBitmap(),
                        contentDescription = "第 " + (item.index + 1) + " 页",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            rotationZ = item.rotate.toFloat()
                            if (turned) { val k = 0.72f.coerceAtMost(1f / 0.72f * 0.72f); scaleX = k; scaleY = k }
                        },
                    )
                }
                if (selected) {
                    Icon(
                        Icons.Filled.CheckCircle, null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.align(Alignment.TopEnd).size(22.dp).background(Color.White, RoundedCornerShape(11.dp)),
                    )
                }
            }
        }
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun SplitDialog(count: Int, onDismiss: () -> Unit, onSplit: (List<IntRange>) -> Unit) {
    var byRanges by remember { mutableStateOf(false) }
    var every by remember { mutableStateOf("1") }
    var ranges by remember { mutableStateOf("") }
    val result: List<IntRange>? = remember(byRanges, every, ranges, count) {
        if (byRanges) {
            runCatching { PageOps.parseRanges(ranges, count) }.getOrNull()?.takeIf { it.isNotEmpty() }
        } else {
            every.toIntOrNull()?.takeIf { it in 1..count }?.let { PageOps.chunks(count, it) }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("拆分 PDF") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("按当前页面顺序拆分（共 $count 页），每份保存为一个新文件。", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !byRanges, onClick = { byRanges = false }, label = { Text("每 N 页一份") })
                    FilterChip(selected = byRanges, onClick = { byRanges = true }, label = { Text("按页码范围") })
                }
                if (byRanges) {
                    OutlinedTextField(
                        ranges, { ranges = it },
                        label = { Text("范围，如 1-3, 4-6, 9") },
                        singleLine = true,
                        isError = ranges.isNotBlank() && result == null,
                        supportingText = { Text("每个范围生成一个文件") },
                    )
                } else {
                    OutlinedTextField(
                        every, { every = it.filter(Char::isDigit).take(4) },
                        label = { Text("每份页数") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = result == null,
                    )
                }
                if (result != null) Text("将生成 " + result.size + " 个文件。", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = result != null, onClick = { result?.let(onSplit) }) { Text("选择文件夹并拆分") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
