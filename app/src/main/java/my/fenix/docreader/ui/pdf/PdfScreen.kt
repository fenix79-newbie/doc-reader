package my.fenix.docreader.ui.pdf

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.FormatUnderlined
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Toc
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import my.fenix.docreader.pdf.PdfCrypto
import my.fenix.docreader.ui.tools.runSave
import my.fenix.docreader.ui.tools.writeVia
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.fenix.docreader.appGraph
import my.fenix.docreader.data.DocRef
import my.fenix.docreader.pdf.MarkEdit
import my.fenix.docreader.pdf.PdfForms
import my.fenix.docreader.pdf.PdfMark
import my.fenix.docreader.pdf.PdfSession
import my.fenix.docreader.pdf.PdfWriter
import my.fenix.docreader.pdf.RenderPlan
import my.fenix.docreader.pdf.SaveOptions
import my.fenix.docreader.pdf.StampKind
import my.fenix.docreader.pdf.TocEntry
import my.fenix.docreader.pdf.WrongPasswordException
import my.fenix.docreader.pdf.FormField
import my.fenix.docreader.ui.ErrorView
import my.fenix.docreader.ui.Loading
import my.fenix.docreader.ui.OpenLinkDialog
import my.fenix.docreader.ui.PasswordDialog
import my.fenix.docreader.ui.UnsavedDialog
import my.fenix.docreader.data.ReadingMode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed class Pending {
    object SignaturePicker : Pending()
    object SignaturePad : Pending()
    object TextBox : Pending()
    object DateStamp : Pending()
    object Toc : Pending()
    object Jump : Pending()
    object Forms : Pending()
    object Save : Pending()
    object Hits : Pending()
    object AddPassword : Pending()
}

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun PdfScreen(ref: DocRef, onClose: () -> Unit, onOpenOther: (Uri) -> Unit, onManagePages: ((DocRef) -> Unit)? = null) {
    val context = LocalContext.current
    val graph = remember { context.appGraph() }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val dark = isSystemInDarkTheme()
    // The file on screen. Changes when "save as" switches the viewer to the new file.
    var cur by remember { mutableStateOf(ref) }
    val cacheBytes = remember {
        val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        RenderPlan.cacheBytes(Runtime.getRuntime().maxMemory(), am?.isLowRamDevice == true)
    }

    var file by remember { mutableStateOf<File?>(null) }
    var state by remember { mutableStateOf<PdfViewState?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var askPassword by remember { mutableStateOf(false) }
    var wrongPassword by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(graph.settings.readingMode) }
    var pending by remember { mutableStateOf<Pending?>(null) }
    var menu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    var toc by remember { mutableStateOf<List<TocEntry>?>(null) }
    var link by remember { mutableStateOf<String?>(null) }
    var formFields by remember { mutableStateOf<List<FormField>?>(null) }
    var formError by remember { mutableStateOf<String?>(null) }
    var showUnsaved by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveKeep by remember { mutableStateOf(true) }
    var leaveAfterSave by remember { mutableStateOf(false) }
    // New open password while the save-as picker is up. Memory only, cleared right after use.
    var newPassword by remember { mutableStateOf<String?>(null) }
    val cryptoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val st0 = state
        val pw = newPassword
        newPassword = null
        if (uri == null || st0 == null) return@rememberLauncherForActivityResult
        val src = st0.session.file
        val currentPw = st0.session.password
        scope.runSave(snackbar, "正在处理…", if (pw != null) "已保存加密副本（AES-256）" else "已保存无密码副本", onOpen = { onOpenOther(uri) }) {
            writeVia(graph, uri) { out ->
                if (pw != null) PdfCrypto.addPassword(src, currentPw, pw, out)
                else PdfCrypto.removePassword(src, currentPw ?: "", out)
            }
        }
    }

    suspend fun openWith(password: String?) {
        val f = file ?: return
        try {
            val session = PdfSession.open(context, f, password)
            askPassword = false
            val s = PdfViewState(session, cacheBytes)
            state = s
            // Restore the last position: "p:page:fraction".
            graph.recents.position(ref.uri)?.removePrefix("p:")?.split(':')?.let { parts ->
                val page = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, session.pageCount - 1) ?: 0
                val frac = parts.getOrNull(1)?.toFloatOrNull() ?: 0f
                s.pendingRestore = page to frac
            }
        } catch (e: WrongPasswordException) {
            wrongPassword = password != null
            askPassword = true
        } catch (e: Exception) {
            error = e.message ?: "无法打开这个 PDF。"
        }
    }

    LaunchedEffect(ref.uri) {
        val r = withContext(Dispatchers.IO) { runCatching { graph.files.copyToCache(ref.uri, "pdf") } }
        r.fold(
            onSuccess = {
                file = it
                openWith(null)
            },
            onFailure = { e ->
                error = if (e is SecurityException) "没有权限读取这个文件。请从首页「打开文件」重新选择它。" else "无法读取：" + (e.message ?: "")
            },
        )
    }
    DisposableEffect(Unit) {
        onDispose {
            state?.session?.close()
            state?.clearCache()
        }
    }

    val s = state

    // Restore and remember the reading position.
    LaunchedEffect(s, s?.viewportH) {
        val st = s ?: return@LaunchedEffect
        if (st.viewportH <= 1) return@LaunchedEffect
        st.pendingRestore?.let { (page, frac) ->
            st.pendingRestore = null
            runCatching { st.list.scrollToItem(page, (st.pageHeightPx(page) * frac).toInt()) }
        }
        snapshotFlow { st.list.firstVisibleItemIndex to st.list.firstVisibleItemScrollOffset }
            .debounce(500)
            .collect { (i, o) ->
                val frac = o / st.pageHeightPx(i).coerceAtLeast(1f)
                graph.recents.savePosition(cur.uri, "p:$i:" + String.format(Locale.ROOT, "%.4f", frac))
            }
    }

    fun scrollToPage(page: Int, fraction: Float = 0f) {
        val st = s ?: return
        scope.launch {
            val off = (st.pageHeightPx(page) * fraction - st.viewportH / 3f).toInt().coerceAtLeast(0)
            st.list.scrollToItem(page.coerceIn(0, st.pageCount - 1), off)
        }
    }

    fun runSearch(q: String) {
        val st = s ?: return
        searchJob?.cancel()
        st.hits.clear()
        st.hitIndex = -1
        st.searchQuery = q
        if (q.isBlank()) return
        searchJob = scope.launch {
            val startPage = st.currentPage()
            for (k in 0 until st.pageCount) {
                st.searchProgress = k
                val page = k
                val found = runCatching { st.session.search(page, q) }.getOrDefault(emptyList())
                if (found.isNotEmpty()) {
                    st.hits.addAll(found)
                    if (st.hitIndex < 0 && page >= startPage) {
                        st.hitIndex = st.hits.size - found.size
                        val h = st.hits[st.hitIndex]
                        scrollToPage(h.page, h.rects.firstOrNull()?.top ?: 0f)
                    }
                }
                if (st.hits.size > 5000) break
            }
            if (st.hitIndex < 0 && st.hits.isNotEmpty()) {
                st.hitIndex = 0
                scrollToPage(st.hits[0].page, st.hits[0].rects.firstOrNull()?.top ?: 0f)
            }
            st.searchProgress = -1
            if (st.hits.isEmpty()) snackbar.showSnackbar("没有找到「$q」。扫描版 PDF 没有文字，无法搜索。")
        }
    }

    fun gotoHit(delta: Int) {
        val st = s ?: return
        if (st.hits.isEmpty()) return
        st.hitIndex = (st.hitIndex + delta + st.hits.size) % st.hits.size
        val h = st.hits[st.hitIndex]
        scrollToPage(h.page, h.rects.firstOrNull()?.top ?: 0f)
    }

    fun placeStamp(png: File, kind: StampKind, label: String, widthPt: Float?) {
        val st = s ?: return
        scope.launch {
            val page = st.mostVisiblePage()
            val aspect = st.session.aspect[page]
            val imgAspect = StampImages.aspect(png.absolutePath)
            val pageWidthPt = runCatching { st.session.pageWidthPoints(page) }.getOrDefault(595f)
            val fraction = widthPt?.let { it / pageWidthPt } ?: 0.35f
            val rect = MarkEdit.placeCentered(st.visibleCenter(page), fraction, imgAspect, aspect)
            val mark = PdfMark.Stamp(st.newId(), page, rect, png.absolutePath, kind, label)
            st.marks.add(mark)
            st.annotating = true
            st.selectedId = mark.id
            snackbar.showSnackbar("已放在第 " + (page + 1) + " 页。拖动可移动，拖右下角改大小，点红色 × 删除。")
        }
    }

    val stampDir = remember { File(graph.files.scratchDir, "stamps") }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val f = withContext(Dispatchers.IO) {
                    runCatching {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("无法读取图片")
                        val bmp = StampRender.importImage(bytes) ?: error("不是有效的图片")
                        StampRender.save(bmp, stampDir, "img")
                    }
                }
                f.fold(
                    onSuccess = { placeStamp(it, StampKind.IMAGE, "图片", null) },
                    onFailure = { snackbar.showSnackbar(it.message ?: "无法插入图片") },
                )
            }
        }
    }

    fun doSave(target: Uri?, keep: Boolean) {
        val st = s ?: return
        val src = file ?: return
        saving = true
        scope.launch {
            val out = File(graph.files.scratchDir, "save-" + System.nanoTime() + ".pdf")
            val dest = target ?: cur.uri
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val report = PdfWriter.save(src, st.session.password, st.marks.toList(), st.formValues.toMap(), SaveOptions(keepEncryption = keep), out)
                    graph.files.overwrite(dest) { os -> out.inputStream().use { it.copyTo(os) } }
                    report
                }
            }
            val report = result.getOrNull()
            if (report == null) {
                out.delete()
                saving = false
                leaveAfterSave = false
                val e = result.exceptionOrNull()
                snackbar.showSnackbar(
                    if (e is OutOfMemoryError) "文件太大，保存时内存不够。"
                    else "保存失败：" + (e?.message ?: e?.javaClass?.simpleName ?: ""),
                )
                return@launch
            }
            val note = if (report.warnings.isNotEmpty()) report.warnings.joinToString("\n").take(400) else "已保存"
            if (leaveAfterSave) {
                out.delete()
                saving = false
                scope.launch { snackbar.showSnackbar(note) }
                onClose()
                return@launch
            }
            // Show the saved result right away: open the saved file in PDFium, drop every cached bitmap,
            // and keep the page, scroll position and zoom. For "save as", the viewer switches to the new file.
            val fresh = runCatching { PdfSession.open(context, out, st.session.password) }
            val newRef = if (target != null) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        val persisted = graph.files.persist(target, flags) || graph.files.hasPersisted(target)
                        graph.files.describe(target, "application/pdf").also { graph.recents.touch(target, it.name, it.kind, persisted) }
                    }.getOrNull()
                }
            } else {
                null
            }
            val session = fresh.getOrNull()
            if (session != null) {
                val old = st.session
                st.session = session
                st.clearCache()
                st.epoch++
                old.close()
                st.marks.clear()
                st.formValues.clear()
                st.selectedId = null
                st.pendingNote = null
                val previous = file
                file = out
                if (previous != null && previous != out && previous.parentFile == graph.files.scratchDir) previous.delete()
                formFields = null
                formError = null
                if (newRef != null) cur = newRef
                saving = false
                scope.launch { snackbar.showSnackbar(note) }
            } else {
                // The file is saved, but the viewer could not reload it. Say so instead of showing stale pages.
                out.delete()
                saving = false
                snackbar.showSnackbar("已保存，但重新载入失败：" + (fresh.exceptionOrNull()?.message ?: "") + "。请退出后重新打开这个文件。")
            }
        }
    }

    val createPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) doSave(uri, saveKeep) else leaveAfterSave = false
    }

    BackHandler {
        val st = s
        when {
            searching -> { searching = false; searchJob?.cancel(); st?.hits?.clear() }
            st?.annotating == true -> { st.annotating = false; st.tool = Tool.NONE; st.selectedId = null }
            st?.dirty == true -> showUnsaved = true
            else -> onClose()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (searching && s != null) {
                var q by remember { mutableStateOf(s.searchQuery) }
                TopAppBar(
                    title = {
                        TextField(
                            value = q,
                            onValueChange = { q = it },
                            singleLine = true,
                            placeholder = { Text("在 PDF 中查找") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { runSearch(q) }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    navigationIcon = { IconButton(onClick = { searching = false; searchJob?.cancel(); s.hits.clear() }) { Icon(Icons.Filled.Close, "关闭查找") } },
                    actions = {
                        IconButton(onClick = { runSearch(q) }) { Icon(Icons.Filled.Search, "查找") }
                        IconButton(onClick = { gotoHit(-1) }) { Icon(Icons.Filled.KeyboardArrowUp, "上一个") }
                        IconButton(onClick = { gotoHit(1) }) { Icon(Icons.Filled.KeyboardArrowDown, "下一个") }
                        IconButton(onClick = { pending = Pending.Hits }) { Icon(Icons.AutoMirrored.Filled.FormatListBulleted, "结果列表") }
                    },
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                (if (s?.dirty == true) "• " else "") + cur.name,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (s != null) {
                                Text(
                                    "第 " + (s.currentPage() + 1) + " / " + s.pageCount + " 页" + (if (s.zoom > 1.01f) " · " + (s.zoom * 100).toInt() + "%" else "") +
                                        (if (s.session.password != null) " · 已加密" else ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.clickable { pending = Pending.Jump },
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { if (s?.dirty == true) showUnsaved = true else onClose() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                    },
                    actions = {
                        if (s != null) {
                            IconButton(onClick = { searching = true }) { Icon(Icons.Filled.Search, "查找") }
                            IconButton(onClick = {
                                s.annotating = !s.annotating
                                if (!s.annotating) { s.tool = Tool.NONE; s.selectedId = null }
                            }) { Icon(Icons.Filled.Edit, "标注与签名") }
                            if (s.dirty) IconButton(onClick = { pending = Pending.Save }) { Icon(Icons.Filled.Save, "保存") }
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "更多") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("目录") }, leadingIcon = { Icon(Icons.Filled.Toc, null) }, onClick = {
                                    menu = false
                                    pending = Pending.Toc
                                    scope.launch { toc = runCatching { s.session.toc() }.getOrDefault(emptyList()) }
                                })
                                DropdownMenuItem(text = { Text("跳到页…") }, onClick = { menu = false; pending = Pending.Jump })
                                DropdownMenuItem(text = { Text("填写表单") }, onClick = {
                                    menu = false
                                    pending = Pending.Forms
                                    if (formFields == null) {
                                        scope.launch {
                                            val r = withContext(Dispatchers.IO) {
                                                runCatching { PdfWriter.load(s.session.file, s.session.password).use { PdfForms.read(it) } }
                                            }
                                            r.fold(onSuccess = { formFields = it }, onFailure = { formError = "读取表单失败：" + (it.message ?: "") })
                                        }
                                    }
                                })
                                DropdownMenuItem(text = { Text("保存 / 另存为…") }, onClick = { menu = false; pending = Pending.Save })
                                if (onManagePages != null) DropdownMenuItem(text = { Text("页面管理（排序/旋转/删除/提取/拆分）") }, onClick = {
                                    menu = false
                                    if (s.dirty) scope.launch { snackbar.showSnackbar("请先保存当前的标注或表单，再管理页面。") } else onManagePages(cur)
                                })
                                DropdownMenuItem(text = { Text(if (s.session.password != null) "另存为新密码副本…" else "设置打开密码…") }, onClick = {
                                    menu = false
                                    if (s.dirty) scope.launch { snackbar.showSnackbar("请先保存当前的修改，再加密。") } else pending = Pending.AddPassword
                                })
                                if (s.session.password != null) DropdownMenuItem(text = { Text("另存为无密码副本…") }, onClick = {
                                    menu = false
                                    if (s.dirty) scope.launch { snackbar.showSnackbar("请先保存当前的修改。") }
                                    else { newPassword = null; cryptoLauncher.launch(my.fenix.docreader.ui.tools.baseName(cur.name) + "-无密码.pdf") }
                                })
                                HorizontalDivider()
                                ReadingMode.entries.forEach { m ->
                                    DropdownMenuItem(
                                        text = { Text((if (m == mode) "✓ " else "    ") + m.label + "模式") },
                                        onClick = { mode = m; graph.settings.readingMode = m; menu = false },
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("适合宽度（100%）") }, onClick = { menu = false; s.zoom = 1f; s.xOffset = 0f })
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (s != null && s.annotating) AnnotateBar(
                s,
                onSignature = { pending = Pending.SignaturePicker },
                onText = { pending = Pending.TextBox },
                onDate = { pending = Pending.DateStamp },
                onImage = { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onDone = { s.annotating = false; s.tool = Tool.NONE; s.selectedId = null },
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when {
                error != null -> ErrorView(error!!, onBack = onClose)
                s == null -> if (!askPassword) Loading()
                else -> {
                    PdfPages(
                        state = s,
                        mode = mode,
                        dark = dark,
                        onLink = { l ->
                            when {
                                l.page != null -> scrollToPage(l.page)
                                l.uri != null -> link = l.uri
                            }
                        },
                        onTextSelected = { page, type, rects, box ->
                            val m = markupFrom(s, page, type, rects, box)
                            if (m != null) s.marks.add(m)
                        },
                    )
                    if (s.searchProgress >= 0) {
                        LinearProgressIndicator(
                            progress = { s.searchProgress.toFloat() / s.pageCount.coerceAtLeast(1) },
                            modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                        )
                    }
                    if (searching && s.hits.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.inverseSurface,
                            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                        ) {
                            Text(
                                "" + (s.hitIndex + 1) + " / " + s.hits.size + (if (s.searchProgress >= 0) "（搜索中…）" else ""),
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    }
                    if (saving) Loading("正在保存…")
                }
            }
        }
    }

    if (askPassword) {
        PasswordDialog(
            fileName = cur.name,
            wrong = wrongPassword,
            onSubmit = { pwd -> scope.launch { openWith(pwd) } },
            onCancel = { askPassword = false; onClose() },
        )
    }

    val st = s
    when (pending) {
        Pending.AddPassword -> AddPasswordDialog(
            onDone = { pw ->
                pending = null
                newPassword = pw
                cryptoLauncher.launch(my.fenix.docreader.ui.tools.baseName(cur.name) + "-加密.pdf")
            },
            onDismiss = { pending = null },
        )
        Pending.SignaturePicker -> SignaturePickerDialog(
            saved = remember(pending) { graph.signatures.list() },
            nameOf = { graph.signatures.nameOf(it) },
            onPick = { f -> pending = null; placeStamp(f, StampKind.SIGNATURE, "签名", null) },
            onDelete = { f -> graph.signatures.delete(f); pending = null; pending = Pending.SignaturePicker },
            onNew = { pending = Pending.SignaturePad },
            onImport = { pending = null; imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onDismiss = { pending = null },
        )
        Pending.SignaturePad -> SignaturePadDialog(
            onDone = { bmp, keep ->
                pending = null
                val f = if (keep) graph.signatures.save(bmp) else StampRender.save(bmp, stampDir, "sig")
                placeStamp(f, StampKind.SIGNATURE, "签名", null)
            },
            onDismiss = { pending = null },
        )
        Pending.TextBox, Pending.DateStamp -> {
            val isDate = pending == Pending.DateStamp
            TextStampDialog(
                title = if (isDate) "日期" else "文本框",
                initial = if (isDate) SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date()) else "",
                onDone = { text, sizePt, color ->
                    pending = null
                    val bmp = StampRender.text(text, sizePt, color)
                    val f = StampRender.save(bmp, stampDir, "txt")
                    // The bitmap is drawn at 4 px per point, so its width in points is width / 4.
                    placeStamp(f, if (isDate) StampKind.DATE else StampKind.TEXT, text, bmp.width / 4f)
                },
                onDismiss = { pending = null },
            )
        }
        Pending.Toc -> AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("目录") },
            text = {
                val list = toc
                when {
                    list == null -> Text("正在读取…")
                    list.isEmpty() -> Text("这个 PDF 没有目录（书签）。")
                    else -> LazyColumn(Modifier.heightIn(max = 480.dp)) {
                        itemsIndexed(list) { _, e ->
                            Row(
                                Modifier.fillMaxWidth().clickable { pending = null; scrollToPage(e.page) }
                                    .padding(start = (e.depth * 14).dp, top = 8.dp, bottom = 8.dp),
                            ) {
                                Text(e.title, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("" + (e.page + 1), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pending = null }) { Text("关闭") } },
        )
        Pending.Jump -> if (st != null) {
            var text by remember { mutableStateOf("" + (st.currentPage() + 1)) }
            val n = text.toIntOrNull()
            val ok = n != null && n in 1..st.pageCount
            AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text("跳到页") },
                text = {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { v -> text = v.filter { it.isDigit() }.take(6) },
                        label = { Text("1 – " + st.pageCount) },
                        isError = text.isNotEmpty() && !ok,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (ok) { pending = null; scrollToPage(n!! - 1) } }),
                    )
                },
                confirmButton = { TextButton(enabled = ok, onClick = { pending = null; scrollToPage(n!! - 1) }) { Text("跳转") } },
                dismissButton = { TextButton(onClick = { pending = null }) { Text("取消") } },
            )
        }
        Pending.Forms -> if (st != null) FormFieldsDialog(
            fields = formFields,
            error = formError,
            values = st.formValues,
            onChange = { name, v -> if (v == null) st.formValues.remove(name) else st.formValues[name] = v },
            onDismiss = { pending = null },
        )
        Pending.Save -> if (st != null) SavePdfDialog(
            defaultName = signedName(cur.name),
            encrypted = st.session.password != null,
            canOverwrite = remember(cur.uri) { graph.files.canWrite(cur.uri) },
            hasStamps = st.marks.any { it is PdfMark.Stamp },
            onSaveAs = { keep -> pending = null; saveKeep = keep; createPdf.launch(signedName(cur.name)) },
            onOverwrite = { keep -> pending = null; doSave(cur.uri, keep) },
            onDismiss = { pending = null; leaveAfterSave = false },
        )
        Pending.Hits -> if (st != null) AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("搜索结果（" + st.hits.size + "）") },
            text = {
                LazyColumn(Modifier.heightIn(max = 480.dp)) {
                    itemsIndexed(st.hits) { i, h ->
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                pending = null
                                st.hitIndex = i
                                scrollToPage(h.page, h.rects.firstOrNull()?.top ?: 0f)
                            }.padding(vertical = 8.dp),
                        ) {
                            Text("第 " + (h.page + 1) + " 页", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(h.snippet, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pending = null }) { Text("关闭") } },
        )
        null -> Unit
    }

    st?.pendingNote?.let { (page, at) ->
        val editingId = st.noteEditId
        NoteDialog(
            initial = st.noteDraft,
            editing = editingId != null,
            onSave = { text ->
                if (editingId != null) {
                    val i = st.marks.indexOfFirst { it.id == editingId }
                    if (i >= 0) st.marks[i] = (st.marks[i] as PdfMark.Note).copy(text = text)
                } else {
                    st.marks.add(PdfMark.Note(st.newId(), page, at, text))
                }
                st.pendingNote = null; st.noteEditId = null; st.noteDraft = ""
            },
            onDelete = {
                st.marks.removeAll { it.id == editingId }
                st.pendingNote = null; st.noteEditId = null; st.noteDraft = ""
            },
            onDismiss = { st.pendingNote = null; st.noteEditId = null; st.noteDraft = "" },
        )
    }

    if (showUnsaved) {
        UnsavedDialog(
            onSave = { showUnsaved = false; leaveAfterSave = true; pending = Pending.Save },
            onDiscard = { showUnsaved = false; onClose() },
            onCancel = { showUnsaved = false },
        )
    }

    link?.let { url ->
        OpenLinkDialog(url, onOpen = {
            link = null
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        }, onDismiss = { link = null })
    }
}

@Composable
private fun AnnotateBar(
    s: PdfViewState,
    onSignature: () -> Unit,
    onText: () -> Unit,
    onDate: () -> Unit,
    onImage: () -> Unit,
    onDone: () -> Unit,
) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.navigationBarsPadding()) {
            if (s.tool == Tool.INK) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("颜色", style = MaterialTheme.typography.labelMedium)
                    listOf(0xFF1A237E.toInt(), 0xFF000000.toInt(), 0xFFD32F2F.toInt(), 0xFF2E7D32.toInt()).forEach { c ->
                        Box(
                            Modifier.size(24.dp).background(Color(c), CircleShape)
                                .then(if (s.inkColor == c) Modifier.background(Color.Transparent) else Modifier)
                                .clickable { s.inkColor = c },
                        ) { if (s.inkColor == c) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(18.dp).align(Alignment.Center)) }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("粗细", style = MaterialTheme.typography.labelMedium)
                    listOf(0.002f to "细", 0.004f to "中", 0.008f to "粗").forEach { (wv, label) ->
                        TextButton(onClick = { s.inkWidth = wv }) { Text((if (s.inkWidth == wv) "●" else "") + label) }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolButton(Icons.Filled.PanTool, "浏览", s.tool == Tool.NONE) { s.tool = Tool.NONE }
                ToolButton(Icons.Filled.Highlight, "高亮", s.tool == Tool.HIGHLIGHT) { s.tool = Tool.HIGHLIGHT }
                ToolButton(Icons.Filled.FormatUnderlined, "下划线", s.tool == Tool.UNDERLINE) { s.tool = Tool.UNDERLINE }
                ToolButton(Icons.Filled.FormatStrikethrough, "删除线", s.tool == Tool.STRIKE) { s.tool = Tool.STRIKE }
                ToolButton(Icons.Filled.Brush, "画笔", s.tool == Tool.INK) { s.tool = Tool.INK }
                ToolButton(Icons.Filled.StickyNote2, "便签", s.tool == Tool.NOTE) { s.tool = Tool.NOTE }
                ToolButton(Icons.Filled.Draw, "签名", false, onSignature)
                ToolButton(Icons.Filled.TextFields, "文本框", false, onText)
                ToolButton(Icons.Filled.CalendarToday, "日期", false, onDate)
                ToolButton(Icons.Filled.Image, "图片", false, onImage)
                ToolButton(Icons.Outlined.CleaningServices, "橡皮擦", s.tool == Tool.ERASER) { s.tool = Tool.ERASER }
                ToolButton(Icons.AutoMirrored.Filled.Undo, "撤销", false) {
                    if (s.marks.isNotEmpty()) s.marks.removeAt(s.marks.size - 1)
                    s.selectedId = null
                }
                ToolButton(Icons.Filled.Check, "完成", false, onDone)
            }
            Text(
                when (s.tool) {
                    Tool.NONE -> "拖动签名/文本框可移动；双指缩放和翻页。"
                    Tool.HIGHLIGHT, Tool.UNDERLINE, Tool.STRIKE -> "用一根手指划过文字；双指可滚动。扫描件会标出划过的区域。"
                    Tool.INK -> "一根手指书写；双指滚动和缩放。"
                    Tool.NOTE -> "点页面上要加便签的位置。"
                    Tool.ERASER -> "点要删除的标注。"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
            )
        }
    }
}

@Composable
private fun ToolButton(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            .padding(2.dp)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}
