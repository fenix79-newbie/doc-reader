package my.fenix.docreader.ui.tools

import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import my.fenix.docreader.appGraph
import my.fenix.docreader.pdf.ImagesToPdf
import my.fenix.docreader.pdf.PhotoPageSize
import my.fenix.docreader.photo.PhotoBitmaps
import my.fenix.docreader.photo.PhotoEdit
import my.fenix.docreader.photo.PhotoFilter
import my.fenix.docreader.photo.PhotoInfo
import my.fenix.docreader.photo.PhotoMath
import my.fenix.docreader.photo.PhotoStore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.DisposableEffect
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/** [info] is null while the picture is still being copied and decoded (or if that failed: [failed]). */
private data class PhotoItem(val uri: Uri, val info: PhotoInfo? = null, val failed: Boolean = false, val edit: PhotoEdit = PhotoEdit(), val key: Long = System.nanoTime())

private val MARGINS = listOf(0f to "无边距", 18f to "窄边距", 36f to "标准边距")

/** Gallery or camera photos → crop/rotate/enhance → one PDF. No CAMERA permission: the system camera app takes the picture. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotosToPdfScreen(onClose: () -> Unit, onOpenResult: (Uri) -> Unit) {
    val context = LocalContext.current
    val graph = remember { context.appGraph() }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val photos = remember { mutableStateListOf<PhotoItem>() }
    var editing by remember { mutableStateOf<Int?>(null) }
    var pageSize by remember { mutableStateOf(PhotoPageSize.A4) }
    var margin by remember { mutableStateOf(18f) }
    var pendingCamera by rememberSaveable { mutableStateOf<Uri?>(null) }
    val store = remember { PhotoStore(context) }
    DisposableEffect(Unit) { onDispose { store.clear() } }
    var exportDone by remember { mutableStateOf<Int?>(null) }

    // Shows the row at once, then copies and decodes the picture in the background.
    fun addUris(uris: List<Uri>) {
        for (u in uris) {
            val item = PhotoItem(u)
            photos.add(item)
            scope.launch {
                val result = runCatching { store.import(u) }
                val i = photos.indexOfFirst { it.key == item.key }
                if (i >= 0) photos[i] = result.fold({ photos[i].copy(info = it) }, { photos[i].copy(failed = true) })
                else result.getOrNull()?.let { store.forget(it) }
            }
        }
    }
    val importing = photos.count { it.info == null && !it.failed }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(60)) { uris -> addUris(uris) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = pendingCamera
        if (ok && u != null) addUris(listOf(u))
        pendingCamera = null
    }
    fun takePhoto() {
        runCatching {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val f = File(dir, "photo-" + System.currentTimeMillis() + ".jpg")
            val u = FileProvider.getUriForFile(context, context.packageName + ".files", f)
            pendingCamera = u
            camera.launch(u)
        }.onFailure { scope.launch { snackbar.showSnackbar("没有找到可用的相机应用。") } }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val list = photos.filter { it.info != null }
        val size = pageSize
        val m = margin
        exportDone = 0
        scope.runSave(snackbar, "正在生成 PDF…", "已生成 PDF，共 " + list.size + " 页", onOpen = { onOpenResult(uri) }) {
            try {
                writeVia(graph, uri) { out ->
                    ImagesToPdf.build(list.size, { i ->
                        val p = list[i]
                        val bmp = store.forExport(p.info!!, p.edit) ?: throw java.io.IOException("无法读取第 " + (i + 1) + " 张图片")
                        exportDone = i + 1
                        bmp
                    }, size, m, 0.85f, out)
                }
            } finally {
                exportDone = null
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("照片转 PDF") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            )
        },
        floatingActionButton = {
            if (photos.any { it.info != null } && importing == 0 && exportDone == null) ExtendedFloatingActionButton(
                onClick = { saver.launch("照片-" + java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.CHINA).format(java.util.Date()) + ".pdf") },
                icon = { Icon(Icons.Filled.PictureAsPdf, null) },
                text = { Text("生成 PDF") },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                val total = photos.size
                val exp = exportDone
                if (importing > 0) {
                    Column(Modifier.padding(bottom = 6.dp)) {
                        Text("正在导入图片 " + (total - importing) + "/" + total + "…", style = MaterialTheme.typography.labelMedium)
                        LinearProgressIndicator(progress = { if (total == 0) 0f else (total - importing).toFloat() / total }, modifier = Modifier.fillMaxWidth())
                    }
                }
                if (exp != null) {
                    val count = photos.count { it.info != null }
                    Column(Modifier.padding(bottom = 6.dp)) {
                        Text("正在生成 PDF：第 " + exp + "/" + count + " 页…", style = MaterialTheme.typography.labelMedium)
                        LinearProgressIndicator(progress = { if (count == 0) 0f else exp.toFloat() / count }, modifier = Modifier.fillMaxWidth())
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                        Icon(Icons.Filled.PhotoLibrary, null); Text(" 选择图片")
                    }
                    OutlinedButton(onClick = { takePhoto() }) { Icon(Icons.Filled.PhotoCamera, null); Text(" 拍照") }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("页面大小", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PhotoPageSize.entries.forEach { s -> FilterChip(selected = pageSize == s, onClick = { pageSize = s }, label = { Text(s.label) }) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MARGINS.forEach { (v, label) -> FilterChip(selected = margin == v, onClick = { margin = v }, label = { Text(label) }) }
                    }
                }
            }
            if (photos.isEmpty()) item {
                Text(
                    "选择或拍摄要合成的照片。每张一页，可以裁剪、旋转、调亮度对比度，或用「文档增强」让文字更清楚。全部在手机本地处理。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
            itemsIndexed(photos, key = { _, p -> p.key }) { i, p ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        val info = p.info
                        val thumb by produceState<Bitmap?>(null, info, p.edit) {
                            value = if (info == null) null else runCatching { store.thumb(info, p.edit) }.getOrNull()
                        }
                        Box(Modifier.size(72.dp).background(Color(0xFFE0E0E0), RoundedCornerShape(4.dp)).clickable(enabled = info != null) { editing = i }, contentAlignment = Alignment.Center) {
                            val t = thumb
                            if (t != null) Image(t.asImageBitmap(), "第 " + (i + 1) + " 张", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                            else if (p.failed) Text("读取失败", style = MaterialTheme.typography.labelSmall, color = Color(0xFFB3261E))
                            else CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text("第 " + (i + 1) + " 页")
                            val notes = buildList {
                                if (p.edit.rotation != 0) add("旋转 " + p.edit.rotation + "°")
                                if (p.edit.hasCrop) add("已裁剪")
                                if (p.edit.filter != PhotoFilter.NONE) add(p.edit.filter.label)
                                if (p.edit.brightness != 0f || p.edit.contrast != 1f) add("已调色")
                            }
                            if (notes.isNotEmpty()) Text(notes.joinToString("，"), style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(enabled = p.info != null, onClick = { editing = i }) { Icon(Icons.Filled.Tune, "编辑") }
                        Column {
                            IconButton(enabled = i > 0, onClick = { photos.add(i - 1, photos.removeAt(i)) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.ArrowUpward, "上移") }
                            IconButton(enabled = i < photos.size - 1, onClick = { photos.add(i + 1, photos.removeAt(i)) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Filled.ArrowDownward, "下移") }
                        }
                        IconButton(onClick = { photos.removeAt(i).info?.let { store.forget(it) } }) { Icon(Icons.Filled.Close, "移除") }
                    }
                }
            }
        }
    }

    editing?.let { i ->
        val item = photos.getOrNull(i)
        val info = item?.info
        if (item == null || info == null) editing = null else PhotoEditorDialog(
            store = store,
            info = info,
            initial = item.edit,
            onDone = { e -> photos[i] = item.copy(edit = e); editing = null },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun PhotoEditorDialog(store: PhotoStore, info: PhotoInfo, initial: PhotoEdit, onDone: (PhotoEdit) -> Unit, onDismiss: () -> Unit) {
    var edit by remember { mutableStateOf(initial) }
    val base by produceState<Bitmap?>(null, info) { value = runCatching { store.editorImage(info) }.getOrNull() }
    val shown = remember(base, edit.rotation) {
        base?.let { b ->
            if (edit.rotation == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(edit.rotation.toFloat()) }, true)
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF1E1E1E)) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("取消", color = Color.White) }
                    Text("编辑照片", color = Color.White, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { onDone(edit) }) { Text("完成") }
                }
                Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    val b = shown
                    if (b == null) Text("正在载入…", color = Color.White)
                    else CropView(b, edit, onCrop = { l, t, r, bt -> edit = edit.copy(cropL = l, cropT = t, cropR = r, cropB = bt) })
                }
                Column(Modifier.background(Color(0xFF2A2A2A)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(onClick = { edit = edit.rotated(270) }) { Icon(Icons.AutoMirrored.Filled.RotateLeft, "向左旋转", tint = Color.White) }
                        IconButton(onClick = { edit = edit.rotated(90) }) { Icon(Icons.AutoMirrored.Filled.RotateRight, "向右旋转", tint = Color.White) }
                        TextButton(onClick = { edit = edit.copy(cropL = 0f, cropT = 0f, cropR = 1f, cropB = 1f) }) {
                            Icon(Icons.Filled.Crop, null, tint = Color.White); Text(" 取消裁剪", color = Color.White)
                        }
                        TextButton(onClick = { edit = PhotoEdit() }) { Text("全部还原", color = Color.White) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PhotoFilter.entries.forEach { f ->
                            FilterChip(selected = edit.filter == f, onClick = { edit = edit.copy(filter = f) }, label = { Text(f.label, color = Color.White) })
                        }
                    }
                    Text("亮度", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    Slider(edit.brightness, { edit = edit.copy(brightness = if (abs(it) < 0.03f) 0f else it) }, valueRange = -0.6f..0.6f)
                    Text("对比度", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    Slider(edit.contrast, { edit = edit.copy(contrast = if (abs(it - 1f) < 0.04f) 1f else it) }, valueRange = 0.5f..2f)
                }
            }
        }
    }
}

/** The picture fitted into the box with a draggable crop rectangle (corners resize, inside moves). */
@Composable
private fun CropView(bitmap: Bitmap, edit: PhotoEdit, onCrop: (Float, Float, Float, Float) -> Unit) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val filter = remember(edit.filter, edit.brightness, edit.contrast) {
        if (edit.hasColor) ColorFilter.colorMatrix(ColorMatrix(PhotoMath.colorMatrix(edit))) else null
    }
    val handle = with(LocalDensity.current) { 28.dp.toPx() }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val k = minOf(boxW / bitmap.width, boxH / bitmap.height)
        val w = bitmap.width * k
        val h = bitmap.height * k
        val ox = (boxW - w) / 2f
        val oy = (boxH - h) / 2f
        val current = remember { mutableStateOf(edit) }
        current.value = edit
        Image(image, null, colorFilter = filter, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        Canvas(
            Modifier.fillMaxSize().pointerInput(w, h) {
                var mode = -1 // 0..3 corners (lt, rt, rb, lb), 4 move
                detectDragGestures(
                    onDragStart = { p ->
                        val e = current.value
                        val corners = listOf(
                            Offset(ox + e.cropL * w, oy + e.cropT * h), Offset(ox + e.cropR * w, oy + e.cropT * h),
                            Offset(ox + e.cropR * w, oy + e.cropB * h), Offset(ox + e.cropL * w, oy + e.cropB * h),
                        )
                        val near = corners.indices.minByOrNull { hypot(corners[it].x - p.x, corners[it].y - p.y) }!!
                        mode = when {
                            hypot(corners[near].x - p.x, corners[near].y - p.y) < handle * 1.5f -> near
                            p.x in corners[0].x..corners[2].x && p.y in corners[0].y..corners[2].y -> 4
                            else -> -1
                        }
                    },
                    onDrag = { change, d ->
                        if (mode < 0) return@detectDragGestures
                        change.consume()
                        val e = current.value
                        val dx = d.x / w
                        val dy = d.y / h
                        var l = e.cropL; var t = e.cropT; var r = e.cropR; var b = e.cropB
                        when (mode) {
                            0 -> { l += dx; t += dy }
                            1 -> { r += dx; t += dy }
                            2 -> { r += dx; b += dy }
                            3 -> { l += dx; b += dy }
                            4 -> {
                                val mx = dx.coerceIn(-l, 1f - r)
                                val my = dy.coerceIn(-t, 1f - b)
                                l += mx; r += mx; t += my; b += my
                            }
                        }
                        val c = PhotoMath.clampCrop(l, t, r, b)
                        onCrop(c[0], c[1], c[2], c[3])
                    },
                )
            },
        ) {
            val l = ox + edit.cropL * w
            val t = oy + edit.cropT * h
            val r = ox + edit.cropR * w
            val b = oy + edit.cropB * h
            val dim = Color(0x99000000)
            drawRect(dim, Offset(ox, oy), Size(w, t - oy))
            drawRect(dim, Offset(ox, b), Size(w, oy + h - b))
            drawRect(dim, Offset(ox, t), Size(l - ox, b - t))
            drawRect(dim, Offset(r, t), Size(ox + w - r, b - t))
            drawRect(Color.White, Offset(l, t), Size(r - l, b - t), style = Stroke(2.dp.toPx()))
            for (gx in 1..2) drawLine(Color(0x66FFFFFF), Offset(l + (r - l) * gx / 3f, t), Offset(l + (r - l) * gx / 3f, b))
            for (gy in 1..2) drawLine(Color(0x66FFFFFF), Offset(l, t + (b - t) * gy / 3f), Offset(r, t + (b - t) * gy / 3f))
            listOf(Offset(l, t), Offset(r, t), Offset(r, b), Offset(l, b)).forEach { drawCircle(Color.White, 9.dp.toPx(), it) }
        }
    }
}
