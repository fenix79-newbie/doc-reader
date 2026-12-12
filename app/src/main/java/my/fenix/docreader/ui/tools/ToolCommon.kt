package my.fenix.docreader.ui.tools

import android.net.Uri
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.fenix.docreader.data.AppGraph
import my.fenix.docreader.ui.humanSize
import java.io.File

/** Writes [produce]'s output to a scratch file, then copies it to [uri]. Returns the size. */
suspend fun writeVia(graph: AppGraph, uri: Uri, produce: (File) -> Unit): Long = withContext(Dispatchers.IO) {
    val tmp = File(graph.files.scratchDir, "tool-" + System.nanoTime() + ".pdf")
    try {
        produce(tmp)
        graph.files.overwrite(uri) { os -> tmp.inputStream().use { it.copyTo(os) } }
        tmp.length()
    } finally {
        tmp.delete()
    }
}

/** Runs a save with a progress snackbar; offers "打开" when [onOpen] is given. */
fun CoroutineScope.runSave(
    snackbar: SnackbarHostState,
    progress: String,
    done: String,
    onOpen: (() -> Unit)?,
    work: suspend () -> Long,
) {
    launch {
        val job = launch { snackbar.showSnackbar(progress, duration = SnackbarDuration.Indefinite) }
        val result = runCatching { work() }
        job.cancel()
        snackbar.currentSnackbarData?.dismiss()
        result.fold(
            onSuccess = { size ->
                val r = snackbar.showSnackbar(done + "（" + humanSize(size) + "）", actionLabel = if (onOpen != null) "打开" else null, duration = SnackbarDuration.Long)
                if (r == SnackbarResult.ActionPerformed) onOpen?.invoke()
            },
            onFailure = { e -> snackbar.showSnackbar(toolError(e)) },
        )
    }
}

fun toolError(e: Throwable): String = when {
    e is OutOfMemoryError -> "内存不够，请减少页数或图片后再试。"
    e is com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException -> "密码不正确。"
    else -> "操作失败：" + (e.message ?: e.javaClass.simpleName)
}

fun baseName(name: String): String = name.substringBeforeLast('.').ifBlank { "文档" }
