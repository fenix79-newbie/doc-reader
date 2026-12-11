package my.fenix.docreader.ui.tools

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.fenix.docreader.data.appGraph
import my.fenix.docreader.ui.ConfirmDialog
import my.fenix.docreader.ui.PasswordDialog
import java.io.File
import my.fenix.docreader.pdf.PageOps
import my.fenix.docreader.pdf.PdfCrypto

private data class MergeEntry(val name: String, val file: File, val password: String?, val pages: Int, val key: Long = System.nanoTime())

/** Picks several PDFs, orders them and merges them into one new PDF (without a password). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MergeScreen(onClose: () -> Unit, onOpenResult: (Uri) -> Unit) {
    val context = LocalContext.current
    val graph = remember { context.appGraph() }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val entries = remember { mutableStateListOf<MergeEntry>() }
    // Encrypted files waiting for a password: (name, cached file). Passwords live only in memory.
    val waiting = remember { mutableStateListOf<Pair<String, File>>() }
    var wrong by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            for (uri in uris) {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val ref = graph.files.describe(uri, "application/pdf")
                        val f = graph.files.copyToCache(uri, "pdf")
                        if (PdfCrypto.isEncrypted(f)) Triple(ref.name, f, -1) else Triple(ref.name, f, PageOps.pageCount(f, null))
                    }
                }
                result.fold(
                    onSuccess = { (name, f, pages) -> if (pages < 0) waiting.add(name to f) else entries.add(MergeEntry(name, f, null, pages)) },
                    onFailure = { e -> snackbar.showSnackbar("无法读取文件：" + (e.message ?: e.javaClass.simpleName)) },
                )
            }
            busy = false
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val list = entries.map { it.file to it.password }
        scope.runSave(snackbar, "正在合并…", "已合并为新 PDF", onOpen = { onOpenResult(uri) }) {
            writeVia(graph, uri) { out -> PageOps.merge(list, out) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("合并 PDF") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            )
        },
        floatingActionButton = {
            if (entries.size >= 2) ExtendedFloatingActionButton(
                onClick = { saver.launch(baseName(entries.first().name) + "-合并.pdf") },
                icon = { Icon(Icons.Filled.PictureAsPdf, null) },
                text = { Text("合并并保存") },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "按列表顺序合并成一个新文件，原文件不变。加密的 PDF 需要先输入密码，合并结果不带密码（需要的话可在 PDF 菜单里重新加密）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { picker.launch(arrayOf("application/pdf")) }, enabled = !busy) {
                Icon(Icons.Filled.Add, null)
                Text(if (busy) " 正在读取…" else " 添加 PDF")
            }
            val total = entries.sumOf { it.pages }
            if (entries.isNotEmpty()) Text("共 " + entries.size + " 个文件，" + total + " 页", style = MaterialTheme.typography.labelMedium)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 96.dp)) {
                itemsIndexed(entries, key = { _, e -> e.key }) { i, e ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text((i + 1).toString() + ".", style = MaterialTheme.typography.titleSmall)
                            Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 10.dp)) {
                                Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (e.password != null) Icon(Icons.Filled.Lock, "已加密", Modifier.size(14.dp))
                                    Text(e.pages.toString() + " 页", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            IconButton(enabled = i > 0, onClick = { entries.add(i - 1, entries.removeAt(i)) }) { Icon(Icons.Filled.ArrowUpward, "上移") }
                            IconButton(enabled = i < entries.size - 1, onClick = { entries.add(i + 1, entries.removeAt(i)) }) { Icon(Icons.Filled.ArrowDownward, "下移") }
                            IconButton(onClick = { entries.removeAt(i) }) { Icon(Icons.Filled.Close, "移除") }
                        }
                    }
                }
            }
        }
    }

    waiting.firstOrNull()?.let { (name, f) ->
        PasswordDialog(
            fileName = name,
            wrong = wrong,
            onSubmit = { pw ->
                scope.launch {
                    val pages = withContext(Dispatchers.IO) { runCatching { PageOps.pageCount(f, pw) }.getOrNull() }
                    if (pages == null) {
                        wrong = true
                    } else {
                        wrong = false
                        waiting.removeAt(0)
                        entries.add(MergeEntry(name, f, pw, pages))
                    }
                }
            },
            onCancel = { wrong = false; waiting.removeAt(0) },
        )
    }
}
