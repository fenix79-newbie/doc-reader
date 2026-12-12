package my.fenix.docreader.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.fenix.docreader.appGraph
import my.fenix.docreader.data.DocRef
import my.fenix.docreader.domain.FileKind
import my.fenix.docreader.domain.FileKinds
import my.fenix.docreader.ui.office.DocxScreen
import my.fenix.docreader.ui.office.PptxScreen
import my.fenix.docreader.ui.office.XlsxScreen
import my.fenix.docreader.ui.pdf.PdfScreen
import my.fenix.docreader.ui.text.TextScreen
import my.fenix.docreader.ui.reader.ReaderScreen
import my.fenix.docreader.ui.tools.MergeScreen
import my.fenix.docreader.ui.tools.PageManagerScreen
import my.fenix.docreader.ui.tools.PhotosToPdfScreen
import my.fenix.docreader.ui.tools.SignatureLibraryScreen
import my.fenix.docreader.data.AppGraph
import my.fenix.docreader.book.ChapterDetector
import my.fenix.docreader.domain.TextCodec

data class OpenRequest(val uri: Uri?, val mime: String?, val flags: Int, val error: String?)

/** How to show a txt file: the editor, the novel reader, or decide from its content. */
enum class TextMode { AUTO, EDITOR, READER }

sealed class Route {
    object Home : Route()
    object About : Route()
    object Loading : Route()
    data class Doc(val ref: DocRef, val nonce: Long = System.nanoTime(), val textMode: TextMode = TextMode.AUTO) : Route()
    data class Failed(val message: String) : Route()
    data class Pages(val ref: DocRef) : Route()
    object Merge : Route()
    object Photos : Route()
    object Signatures : Route()
}

@Composable
fun App(pendingOpen: OpenRequest?, onConsumed: () -> Unit) {
    DocTheme {
        val context = LocalContext.current
        val graph = remember { context.appGraph() }
        val scope = rememberCoroutineScope()
        var route by remember { mutableStateOf<Route>(Route.Home) }
        var recentsVersion by remember { mutableStateOf(0) }

        fun open(uri: Uri, mime: String?, flags: Int) {
            route = Route.Loading
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val persisted = graph.files.persist(uri, flags) || graph.files.hasPersisted(uri)
                        val ref = graph.files.describe(uri, mime)
                        if (ref.kind != FileKind.UNKNOWN) graph.recents.touch(uri, ref.name, ref.kind, persisted)
                        ref
                    }
                }
                recentsVersion++
                route = result.fold(
                    onSuccess = { ref ->
                        when {
                            ref.kind.isLegacyOffice || ref.kind == FileKind.UNKNOWN -> Route.Failed(FileKinds.unsupportedMessage(ref.kind))
                            ref.kind == FileKind.TEXT && graph.reader.txtAsBook -> {
                                // Novels (chapter headings, or simply long) open in the reader; notes in the editor.
                                val book = withContext(Dispatchers.IO) { runCatching { looksLikeNovel(graph, ref) }.getOrDefault(false) }
                                Route.Doc(ref, textMode = if (book) TextMode.READER else TextMode.EDITOR)
                            }
                            else -> Route.Doc(ref)
                        }
                    },
                    onFailure = { e ->
                        Route.Failed(
                            if (e is SecurityException) "没有权限读取这个文件。请从首页「打开文件」重新选择它。"
                            else "无法读取这个文件：" + (e.message ?: e.javaClass.simpleName),
                        )
                    },
                )
            }
        }

        LaunchedEffect(pendingOpen) {
            val req = pendingOpen ?: return@LaunchedEffect
            onConsumed()
            if (req.error != null) route = Route.Failed(req.error)
            else if (req.uri != null) open(req.uri, req.mime, req.flags)
        }

        val goHome: () -> Unit = { route = Route.Home; recentsVersion++ }
        when (val r = route) {
            Route.Home -> HomeScreen(
                graph = graph,
                version = recentsVersion,
                onOpen = { uri, flags -> open(uri, null, flags) },
                onAbout = { route = Route.About },
                onTool = { route = it },
            )
            is Route.Pages -> {
                BackHandler { goHome() }
                PageManagerScreen(r.ref, onClose = goHome, onOpenResult = { uri -> open(uri, "application/pdf", Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) })
            }
            Route.Merge -> {
                BackHandler { goHome() }
                MergeScreen(onClose = goHome, onOpenResult = { uri -> open(uri, "application/pdf", Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) })
            }
            Route.Photos -> {
                BackHandler { goHome() }
                PhotosToPdfScreen(onClose = goHome, onOpenResult = { uri -> open(uri, "application/pdf", Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) })
            }
            Route.Signatures -> {
                BackHandler { goHome() }
                SignatureLibraryScreen(onClose = goHome)
            }
            Route.About -> {
                BackHandler { goHome() }
                AboutScreen(onBack = goHome)
            }
            Route.Loading -> Loading()
            is Route.Failed -> {
                BackHandler { goHome() }
                ErrorView(r.message, onBack = goHome)
            }
            is Route.Doc -> {
                val openOther: (Uri) -> Unit = { uri ->
                    open(uri, null, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
                when (r.ref.kind) {
                    FileKind.PDF -> PdfScreen(r.ref, onClose = goHome, onOpenOther = openOther, onManagePages = { ref -> route = Route.Pages(ref) })
                    FileKind.TEXT -> if (r.textMode == TextMode.READER) {
                        ReaderScreen(r.ref, onClose = goHome, onEditText = { route = Route.Doc(r.ref, textMode = TextMode.EDITOR) })
                    } else {
                        TextScreen(r.ref, onClose = goHome, onOpenOther = openOther, onReadAsBook = { route = Route.Doc(r.ref, textMode = TextMode.READER) })
                    }
                    FileKind.MARKDOWN -> TextScreen(r.ref, onClose = goHome, onOpenOther = openOther)
                    FileKind.EPUB -> ReaderScreen(r.ref, onClose = goHome, onEditText = null)
                    FileKind.DOCX -> DocxScreen(r.ref, onClose = goHome)
                    FileKind.XLSX -> XlsxScreen(r.ref, onClose = goHome)
                    FileKind.PPTX -> PptxScreen(r.ref, onClose = goHome)
                    else -> ErrorView(FileKinds.unsupportedMessage(r.ref.kind), onBack = goHome)
                }
            }
        }
    }
}

/** A txt file is read as a book when it has chapter headings or is long. */
private fun looksLikeNovel(graph: AppGraph, ref: DocRef): Boolean {
    if (ref.size in 0..20_000) return false
    val bytes = graph.files.readAll(ref.uri, 64L shl 20)
    val text = TextCodec.decode(bytes, null).text
    return ChapterDetector.detect(text).size >= 2 || text.length > 300_000
}
