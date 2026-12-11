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
import my.fenix.docreader.ui.pdf.SignaturePadDialog

/** Signatures saved inside the app (private storage): draw, rename, delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignatureLibraryScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val graph = remember { context.appGraph() }
    var version by remember { mutableIntStateOf(0) }
    val files = remember(version) { graph.signatures.list() }
    var drawing by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<File?>(null) }
    var deleting by remember { mutableStateOf<File?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("签名库") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { drawing = true }, icon = { Icon(Icons.Filled.Edit, null) }, text = { Text("手写新签名") })
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    "签名只保存在本应用的私有存储里，不会上传。在 PDF 里点「签名」即可选用。这是手写签名图片，不是数字证书签名。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (files.isEmpty()) item { Text("还没有签名，点右下角手写一个。", modifier = Modifier.padding(top = 24.dp)) }
            itemsIndexed(files, key = { _, f -> f.absolutePath + version }) { _, f ->
                val img = remember(f, version) { graph.signatures.load(f)?.asImageBitmap() }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Box(
                            Modifier.fillMaxWidth().height(90.dp).background(Color.White, RoundedCornerShape(6.dp))
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp)).padding(6.dp),
                        ) {
                            if (img != null) Image(img, "签名", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(graph.signatures.nameOf(f), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            IconButton(onClick = { renaming = f }) { Icon(Icons.Filled.Edit, "重命名") }
                            IconButton(onClick = { deleting = f }) { Icon(Icons.Filled.Delete, "删除") }
                        }
                    }
                }
            }
        }
    }

    if (drawing) {
        SignaturePadDialog(
            onDone = { bmp, _ -> graph.signatures.save(bmp); drawing = false; version++ },
            onDismiss = { drawing = false },
        )
    }
    renaming?.let { f ->
        var name by remember(f) { mutableStateOf(graph.signatures.nameOf(f)) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("重命名签名") },
            text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text("名称") }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = { graph.signatures.rename(f, name.trim()); renaming = null; version++ }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("取消") } },
        )
    }
    deleting?.let { f ->
        ConfirmDialog(
            title = "删除这个签名？",
            text = "只删除应用里保存的签名图片，已签好的 PDF 不受影响。",
            confirm = "删除",
            onConfirm = { graph.signatures.delete(f); deleting = null; version++ },
            onDismiss = { deleting = null },
        )
    }
}
