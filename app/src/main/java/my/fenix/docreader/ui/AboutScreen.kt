package my.fenix.docreader.ui

import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.heightIn
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.fenix.docreader.BuildConfig
import my.fenix.docreader.appGraph
import my.fenix.docreader.domain.ApkVerdict
import my.fenix.docreader.domain.ApkVerifier
import my.fenix.docreader.domain.DigestCheck
import my.fenix.docreader.domain.ReleaseInfo
import my.fenix.docreader.domain.UpdateErrors
import my.fenix.docreader.domain.UpdatePolicy
import my.fenix.docreader.domain.UpdateSource
import my.fenix.docreader.update.ReleaseClient
import my.fenix.docreader.update.UpdateCheckException
import my.fenix.docreader.update.UpdateInstaller
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val graph = remember { context.appGraph() }
    val scope = rememberCoroutineScope()
    var beta by remember { mutableStateOf(graph.settings.betaUpdates) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<ReleaseInfo?>(null) }
    var progress by remember { mutableStateOf(-1f) }
    val fingerprint = remember { UpdateInstaller.installedFingerprint(context) }
    val installError = remember { graph.settings.lastInstallError }

    fun check() {
        busy = true
        status = "正在检查…"
        found = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { ReleaseClient.list() } }
            busy = false
            result.fold(
                onSuccess = { list ->
                    val pick = UpdatePolicy.pick(list, BuildConfig.VERSION_NAME, beta)
                    found = pick
                    status = if (pick == null) "已是最新版本（" + BuildConfig.VERSION_NAME + "）。" else "发现新版本 " + pick.tag + "。"
                },
                onFailure = { e ->
                    status = if (e is UpdateCheckException) UpdateErrors.message(e.failure) else UpdateErrors.message(my.fenix.docreader.domain.UpdateFailure.NETWORK)
                },
            )
        }
    }

    fun download(release: ReleaseInfo) {
        if (!UpdateInstaller.canInstall(context)) {
            status = "请先允许本应用「安装未知应用」，然后回来再点一次。"
            UpdateInstaller.openInstallSettings(context)
            return
        }
        busy = true
        progress = 0f
        status = "正在下载 " + release.apkName + "…"
        scope.launch {
            val dest = File(context.cacheDir, "update/" + "docreader-update.apk")
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val hex = ReleaseClient.download(release.apkUrl, dest) { done, total ->
                        if (total > 0) progress = done.toFloat() / total
                    }
                    if (release.sizeBytes > 0 && dest.length() != release.sizeBytes) error("文件大小和发布页不一致")
                    if (!DigestCheck.matches(release.digest, hex)) error("文件校验值（SHA-256）不一致")
                    UpdateInstaller.verify(context, dest)
                }
            }
            busy = false
            progress = -1f
            result.fold(
                onSuccess = { verdict ->
                    if (verdict == ApkVerdict.OK) {
                        status = "校验通过，正在交给系统安装…"
                        runCatching { UpdateInstaller.install(context, dest) }.onFailure { status = "无法启动安装：" + it.message }
                    } else {
                        dest.delete()
                        status = ApkVerifier.message(verdict)
                    }
                },
                onFailure = {
                    dest.delete()
                    status = "下载失败：" + (it.message ?: "未知错误")
                },
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("关于与更新") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") } },
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("文档阅读器 " + BuildConfig.VERSION_NAME + "（" + BuildConfig.VERSION_CODE + "）", style = MaterialTheme.typography.titleMedium)
                    Text("包名：" + context.packageName, style = MaterialTheme.typography.bodySmall)
                    Text("签名证书 SHA-256：" + (fingerprint ?: "未知"), style = MaterialTheme.typography.bodySmall)
                    Text("没有广告，没有统计。只有「检查更新」会联网，读取 GitHub 上本应用的发布页。", style = MaterialTheme.typography.bodySmall)
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("应用内更新", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("接收测试版")
                            Text("关闭时只提示正式版。", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = beta, onCheckedChange = {
                            beta = it
                            graph.settings.betaUpdates = it
                        })
                    }
                    Text(
                        "注意：仓库 " + UpdateSource.OWNER + "/" + UpdateSource.REPO + " 目前是私有的，GitHub 不允许匿名读取私有仓库，所以在仓库公开之前，检查更新会提示失败，这是正常的。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { check() }, enabled = !busy) { Text("检查更新") }
                        found?.let { rel -> Button(onClick = { download(rel) }, enabled = !busy) { Text("下载并安装") } }
                    }
                    if (progress >= 0f) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    status?.let { Text(it) }
                    found?.notes?.takeIf { it.isNotBlank() }?.let { Text(it.take(1500), style = MaterialTheme.typography.bodySmall) }
                    OutlinedButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateSource.RELEASES_PAGE))) }
                    }) { Text("在浏览器打开发布页") }
                    installError?.let { Text("上次安装失败：$it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("签名说明", style = MaterialTheme.typography.titleMedium)
                    Text("PDF 里的「签名」是手写签名图片（视觉签名），不是带证书的加密数字签名，无法证明文件未被改动。", style = MaterialTheme.typography.bodySmall)
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("开源组件", style = MaterialTheme.typography.titleMedium)
                    listOf(
                        "PDFium（BSD-3-Clause）— PDF 显示、文字、搜索、目录",
                        "PdfiumAndroidKt io.legere:pdfiumandroid（Apache-2.0）",
                        "PdfBox-Android com.tom-roush:pdfbox-android（Apache-2.0）— 标注、签名、表单、保存",
                        "commonmark-java（BSD-2-Clause）— Markdown",
                        "Noto Sans SC 思源黑体子集（SIL OFL 1.1）— PDF 表单中文字体",
                        "AndroidX / Jetpack Compose / Kotlin（Apache-2.0）",
                        "本应用以 GPL-3.0-only 发布。",
                    ).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                    var showOfl by remember { mutableStateOf(false) }
                    TextButton(onClick = { showOfl = true }) { Text("查看 Noto Sans SC 字体许可证（OFL 1.1）") }
                    if (showOfl) {
                        val ofl = remember { runCatching { context.assets.open("licenses/OFL-NotoSansSC.txt").bufferedReader().use { it.readText() } }.getOrDefault("无法读取许可证文件。") }
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { showOfl = false },
                            title = { Text("SIL Open Font License 1.1") },
                            text = {
                                Text(
                                    ofl,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()),
                                )
                            },
                            confirmButton = { TextButton(onClick = { showOfl = false }) { Text("关闭") } },
                        )
                    }
                }
            }
        }
    }
}
