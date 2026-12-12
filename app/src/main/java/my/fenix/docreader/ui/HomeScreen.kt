package my.fenix.docreader.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.MenuBook
import kotlinx.coroutines.launch
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import my.fenix.docreader.data.AppGraph
import my.fenix.docreader.data.RecentEntry
import my.fenix.docreader.domain.FileKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun kindIcon(kind: FileKind): ImageVector = when (kind) {
    FileKind.PDF -> Icons.Filled.PictureAsPdf
    FileKind.TEXT -> Icons.Filled.TextSnippet
    FileKind.MARKDOWN -> Icons.AutoMirrored.Filled.Article
    FileKind.XLSX -> Icons.Filled.GridOn
    FileKind.PPTX -> Icons.Filled.Slideshow
    FileKind.EPUB -> Icons.Filled.MenuBook
    else -> Icons.Filled.Description
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(graph: AppGraph, version: Int, onOpen: (Uri, Int) -> Unit, onAbout: () -> Unit, onTool: (Route) -> Unit) {
    var tick by remember { mutableStateOf(0) }
    val recents = remember(version, tick) { graph.recents.list() }
    var menuFor by remember { mutableStateOf<RecentEntry?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            onOpen(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
    }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val pagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val ref = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        graph.files.persist(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                        graph.files.describe(uri, "application/pdf")
                    }.getOrNull()
                }
                if (ref != null && ref.kind == FileKind.PDF) onTool(Route.Pages(ref))
                else android.widget.Toast.makeText(context, "请选择一个 PDF 文件", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("文档阅读器") },
                actions = {
                    IconButton(onClick = onAbout) { Icon(Icons.Filled.Info, contentDescription = "关于与更新") }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                    Icon(Icons.Filled.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("打开文件")
                }
                Text(
                    "支持 PDF、TXT（小说模式）、EPUB、Markdown、Word (.docx)、Excel (.xlsx)、PowerPoint (.pptx)。也可以在其他应用里选「打开方式」或「分享」到本应用。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text("工具", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { pagePicker.launch(arrayOf("application/pdf")) }, label = { Text("PDF 页面管理/拆分") }, leadingIcon = { Icon(Icons.Filled.GridView, null) })
                    AssistChip(onClick = { onTool(Route.Merge) }, label = { Text("合并 PDF") }, leadingIcon = { Icon(Icons.Filled.MergeType, null) })
                    AssistChip(onClick = { onTool(Route.Photos) }, label = { Text("照片转 PDF") }, leadingIcon = { Icon(Icons.Filled.PhotoCamera, null) })
                    AssistChip(onClick = { onTool(Route.Signatures) }, label = { Text("签名库") }, leadingIcon = { Icon(Icons.Filled.Draw, null) })
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("最近打开", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (recents.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text("清空") }
            }
            if (recents.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("还没有打开过文件", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(recents, key = { it.uri }) { e ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onOpen(Uri.parse(e.uri), 0) },
                                    onLongClick = { menuFor = e },
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(kindIcon(e.kind), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    e.kind.label + " · " + fmt.format(Date(e.openedAt)) + if (e.persisted) "" else " · 临时权限，可能需要重新选择",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    menuFor?.let { e ->
        AlertDialog(
            onDismissRequest = { menuFor = null },
            title = { Text(e.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = { Text("从最近列表移除后，本应用也会放弃对它的访问权限（文件本身不会被删除）。") },
            confirmButton = {
                TextButton(onClick = {
                    graph.recents.remove(e.uri)
                    graph.files.release(Uri.parse(e.uri))
                    menuFor = null
                    tick++
                }) { Text("从列表移除") }
            },
            dismissButton = { TextButton(onClick = { menuFor = null }) { Text("取消") } },
        )
    }
    if (confirmClear) {
        ConfirmDialog(
            title = "清空最近列表？",
            text = "只清空列表和访问权限，不会删除任何文件。",
            confirm = "清空",
            onConfirm = {
                graph.recents.list().forEach { graph.files.release(Uri.parse(it.uri)) }
                graph.recents.clear()
                confirmClear = false
                tick++
            },
            onDismiss = { confirmClear = false },
        )
    }
}
