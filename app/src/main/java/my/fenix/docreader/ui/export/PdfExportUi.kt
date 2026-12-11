package my.fenix.docreader.ui.export

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.fenix.docreader.appGraph
import my.fenix.docreader.export.ExBlock
import my.fenix.docreader.export.PdfExporter
import java.io.File

/**
 * "Export as PDF": asks where to save (system file picker), lays out [blocks] on A4 pages and writes the
 * file. Returns the function that starts it.
 */
@Composable
fun rememberPdfExport(
    suggestedName: String,
    blocks: () -> List<ExBlock>,
    imageLoader: (String) -> Bitmap?,
    snackbar: SnackbarHostState,
): () -> Unit {
    val context = LocalContext.current
    val graph = remember { context.appGraph() }
    val scope = rememberCoroutineScope()
    val currentBlocks = rememberUpdatedState(blocks)
    val currentLoader = rememberUpdatedState(imageLoader)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val job = launch { snackbar.showSnackbar("正在导出 PDF…", duration = SnackbarDuration.Indefinite) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(graph.files.scratchDir, "export-" + System.nanoTime() + ".pdf")
                    try {
                        PdfExporter(currentLoader.value).export(currentBlocks.value(), tmp)
                        graph.files.overwrite(uri) { os -> tmp.inputStream().use { it.copyTo(os) } }
                        tmp.length()
                    } finally {
                        tmp.delete()
                    }
                }
            }
            job.cancel()
            snackbar.currentSnackbarData?.dismiss()
            result.fold(
                onSuccess = { snackbar.showSnackbar("已导出 PDF（" + my.fenix.docreader.ui.humanSize(it) + "）") },
                onFailure = { e -> snackbar.showSnackbar(if (e is OutOfMemoryError) "内容太多，导出时内存不够。" else "导出失败：" + (e.message ?: e.javaClass.simpleName)) },
            )
        }
    }
    return { launcher.launch(suggestedName.substringBeforeLast('.').ifBlank { "导出" } + ".pdf") }
}
