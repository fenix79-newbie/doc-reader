package my.fenix.docreader.ui.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import my.fenix.docreader.pdf.FieldType
import my.fenix.docreader.pdf.FormField
import java.io.File

const val VISUAL_SIGNATURE_NOTE = "这是手写签名图片（视觉签名），不是带证书的加密数字签名，不能证明文件未被改动。"

/** Draws strokes onto a transparent bitmap cropped to the ink, ready to place on a page. */
object StampRender {
    fun strokes(strokes: List<List<Offset>>, padSize: IntSize, color: Int, widthPx: Float, scale: Float = 2f): Bitmap? {
        val pts = strokes.flatten()
        if (pts.isEmpty()) return null
        val pad = widthPx * 2
        val minX = (pts.minOf { it.x } - pad).coerceAtLeast(0f)
        val minY = (pts.minOf { it.y } - pad).coerceAtLeast(0f)
        val maxX = (pts.maxOf { it.x } + pad).coerceAtMost(padSize.width.toFloat())
        val maxY = (pts.maxOf { it.y } + pad).coerceAtMost(padSize.height.toFloat())
        val w = ((maxX - minX) * scale).toInt().coerceAtLeast(4)
        val h = ((maxY - minY) * scale).toInt().coerceAtLeast(4)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = widthPx * scale
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (s in strokes) {
            if (s.size == 1) {
                c.drawPoint((s[0].x - minX) * scale, (s[0].y - minY) * scale, paint)
                continue
            }
            val path = android.graphics.Path()
            path.moveTo((s[0].x - minX) * scale, (s[0].y - minY) * scale)
            for (i in 1 until s.size) path.lineTo((s[i].x - minX) * scale, (s[i].y - minY) * scale)
            c.drawPath(path, paint)
        }
        return bmp
    }

    /** Renders text (any script the phone can show) into a transparent bitmap. [sizePt] is in PDF points. */
    fun text(text: String, sizePt: Float, color: Int, scale: Float = 4f): Bitmap {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = sizePt * scale
        }
        val maxLine = text.lines().maxOfOrNull { paint.measureText(it) } ?: 10f
        val width = (maxLine + paint.textSize * 0.4f).toInt().coerceIn(8, 8000)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(true)
            .build()
        val bmp = Bitmap.createBitmap(width, layout.height.coerceAtLeast(8), Bitmap.Config.ARGB_8888)
        layout.draw(Canvas(bmp))
        return bmp
    }

    fun save(bmp: Bitmap, dir: File, prefix: String): File {
        dir.mkdirs()
        val f = File(dir, prefix + "-" + System.nanoTime() + ".png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f
    }

    /** Re-encodes a picked image as PNG, at most [maxSide] pixels. */
    fun importImage(bytes: ByteArray, maxSide: Int = 1600): Bitmap? {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0) return null
        var sample = 1
        while (o.outWidth / sample > maxSide * 2 || o.outHeight / sample > maxSide * 2) sample *= 2
        val raw = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = minOf(1f, maxSide.toFloat() / maxOf(raw.width, raw.height))
        return if (scale < 1f) Bitmap.createScaledBitmap(raw, (raw.width * scale).toInt().coerceAtLeast(1), (raw.height * scale).toInt().coerceAtLeast(1), true) else raw
    }
}

/** Handwriting pad. Returns the drawn signature bitmap and whether to keep it for reuse. */
@Composable
fun SignaturePadDialog(onDone: (Bitmap, Boolean) -> Unit, onDismiss: () -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var live by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var padSize by remember { mutableStateOf(IntSize(1, 1)) }
    var keep by remember { mutableStateOf(true) }
    var colorIndex by remember { mutableIntStateOf(0) }
    val colors = listOf(Color(0xFF000000), Color(0xFF0D47A1), Color(0xFFB71C1C))
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("手写签名", style = MaterialTheme.typography.titleLarge)
                Text(VISUAL_SIGNATURE_NOTE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .background(Color.White, RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                        .onSizeChanged { padSize = it }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                val pts = arrayListOf(down.position)
                                live = pts.toList()
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) break
                                    ch.consume()
                                    pts.add(ch.position)
                                    live = pts.toList()
                                }
                                strokes.add(pts.toList())
                                live = emptyList()
                            }
                        },
                ) {
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                        val all = strokes + listOf(live)
                        for (s in all) {
                            if (s.isEmpty()) continue
                            val path = androidx.compose.ui.graphics.Path()
                            path.moveTo(s[0].x, s[0].y)
                            for (i in 1 until s.size) path.lineTo(s[i].x, s[i].y)
                            if (s.size == 1) drawCircle(colors[colorIndex], 3.dp.toPx(), s[0])
                            drawPath(path, colors[colorIndex], style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                        }
                        if (strokes.isEmpty() && live.isEmpty()) {
                            drawLine(Color.LightGray, Offset(24f, size.height * 0.75f), Offset(size.width - 24f, size.height * 0.75f), 2f)
                        }
                    }
                    if (strokes.isEmpty() && live.isEmpty()) {
                        Text("在这里签名", color = Color.Gray, modifier = Modifier.align(Alignment.Center))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("颜色")
                    colors.forEachIndexed { i, c ->
                        Box(
                            Modifier.size(28.dp).background(c, CircleShape)
                                .border(if (i == colorIndex) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                .clickable { colorIndex = i },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = keep, onCheckedChange = { keep = it })
                    Text("保存这个签名，下次直接使用（只存在本机应用内）")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { strokes.clear() }) { Text("清除") }
                    TextButton(onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.size - 1) }) { Text("撤销一笔") }
                    Box(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("取消") }
                    TextButton(
                        enabled = strokes.isNotEmpty(),
                        onClick = {
                            val bmp = StampRender.strokes(strokes.toList(), padSize, colors[colorIndex].toArgb(), 3f * (padSize.width / 360f).coerceAtLeast(1f))
                            if (bmp != null) onDone(bmp, keep)
                        },
                    ) { Text("使用") }
                }
            }
        }
    }
}

/** Lists saved signatures with options to draw a new one or import a picture. */
@Composable
fun SignaturePickerDialog(
    saved: List<File>,
    onPick: (File) -> Unit,
    onDelete: (File) -> Unit,
    onNew: () -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
    nameOf: (File) -> String = { "" },
) {
    var confirmDelete by remember { mutableStateOf<File?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("签名") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(VISUAL_SIGNATURE_NOTE, style = MaterialTheme.typography.bodySmall)
                if (saved.isEmpty()) {
                    Text("还没有保存的签名。")
                } else {
                    Text("点一下使用，点垃圾桶删除：", style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(saved, key = { it.absolutePath }) { f ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val img = remember(f) { android.graphics.BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() }
                                Column(Modifier.weight(1f).clickable { onPick(f) }) {
                                    Box(
                                        Modifier.fillMaxWidth().height(64.dp).background(Color.White, RoundedCornerShape(6.dp))
                                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
                                            .padding(4.dp),
                                    ) {
                                        if (img != null) Image(img, "已保存的签名", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                                    }
                                    val n = nameOf(f)
                                    if (n.isNotBlank()) Text(n, style = MaterialTheme.typography.labelSmall)
                                }
                                IconButton(onClick = { confirmDelete = f }) { Icon(Icons.Filled.Delete, "删除签名") }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onNew) { Text("手写新签名") }
                    OutlinedButton(onClick = onImport) { Text("用图片") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
    confirmDelete?.let { f ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除这个签名？") },
            text = { Text("只删除应用里保存的签名图片，已签好的 PDF 不受影响。") },
            confirmButton = { TextButton(onClick = { onDelete(f); confirmDelete = null }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消") } },
        )
    }
}

/** Text box or date stamp editor. Returns text, size in points and color. */
@Composable
fun TextStampDialog(title: String, initial: String, onDone: (String, Float, Int) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    var sizeIndex by remember { mutableIntStateOf(1) }
    var colorIndex by remember { mutableIntStateOf(0) }
    val sizes = listOf(9f to "小", 12f to "中", 16f to "大", 22f to "特大")
    val colors = listOf(Color(0xFF000000), Color(0xFF0D47A1), Color(0xFFB71C1C))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("文字") }, modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 6)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("字号")
                    sizes.forEachIndexed { i, (_, label) ->
                        if (i == sizeIndex) {
                            androidx.compose.material3.Button(onClick = {}) { Text(label) }
                        } else {
                            OutlinedButton(onClick = { sizeIndex = i }) { Text(label) }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("颜色")
                    colors.forEachIndexed { i, c ->
                        Box(
                            Modifier.size(28.dp).background(c, CircleShape)
                                .border(if (i == colorIndex) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                .clickable { colorIndex = i },
                        )
                    }
                }
                Text("放到页面后可以拖动位置、拖右下角改大小。", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = { onDone(text.trimEnd(), sizes[sizeIndex].first, colors[colorIndex].toArgb()) }) { Text("放到页面") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun NoteDialog(initial: String, editing: Boolean, onSave: (String) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (editing) "便签" else "添加便签") },
        text = {
            OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("内容") }, modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 10)
        },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onSave(text.trim()) }) { Text("保存") } },
        dismissButton = {
            Row {
                if (editing) TextButton(onClick = onDelete) { Text("删除") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

/** AcroForm editor. Values are kept in memory until the PDF is saved. */
@Composable
fun FormFieldsDialog(
    fields: List<FormField>?,
    error: String?,
    values: Map<String, String>,
    onChange: (String, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(12.dp).heightIn(max = 640.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("填写表单", style = MaterialTheme.typography.titleLarge)
                when {
                    error != null -> Text(error)
                    fields == null -> Text("正在读取表单字段…")
                    fields.isEmpty() -> Text("这个 PDF 没有可填写的表单字段（AcroForm）。可以用「文本框」「日期」直接写在页面上。")
                    else -> {
                        Text("保存 PDF 时写入。共 " + fields.size + " 个字段。", style = MaterialTheme.typography.bodySmall)
                        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(fields, key = { it.name }) { f -> FieldEditor(f, values[f.name], onChange) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("完成") }
                }
            }
        }
    }
}

@Composable
private fun FieldEditor(f: FormField, pending: String?, onChange: (String, String?) -> Unit) {
    val value = pending ?: f.value
    fun set(v: String) = onChange(f.name, if (v == f.value) null else v)
    Column {
        when (f.type) {
            FieldType.TEXT -> OutlinedTextField(
                value = value,
                onValueChange = { set(it) },
                label = { Text(f.label) },
                enabled = !f.readOnly,
                singleLine = !f.multiline,
                minLines = if (f.multiline) 3 else 1,
                modifier = Modifier.fillMaxWidth(),
            )
            FieldType.CHECKBOX -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f.label, modifier = Modifier.weight(1f))
                Switch(checked = value == "true", enabled = !f.readOnly, onCheckedChange = { set(if (it) "true" else "false") })
            }
            FieldType.RADIO, FieldType.CHOICE -> {
                var open by remember { mutableStateOf(false) }
                Text(f.label, style = MaterialTheme.typography.bodyMedium)
                Box {
                    OutlinedButton(onClick = { open = true }, enabled = !f.readOnly) { Text(value.ifEmpty { "（未选择）" }) }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        f.options.forEach { opt -> DropdownMenuItem(text = { Text(opt) }, onClick = { set(opt); open = false }) }
                    }
                }
            }
            FieldType.SIGNATURE -> Text(f.label + "：签名字段。请用工具栏的「签名」放置手写签名（视觉签名）。", style = MaterialTheme.typography.bodySmall)
            FieldType.OTHER -> Text(f.label + "：" + value + "（不支持编辑）", style = MaterialTheme.typography.bodySmall)
        }
        if (pending != null) Text("已修改", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
}

/** Options shown before writing the annotated PDF. */
@Composable
fun SavePdfDialog(
    defaultName: String,
    encrypted: Boolean,
    canOverwrite: Boolean,
    hasStamps: Boolean,
    onSaveAs: (keepEncryption: Boolean) -> Unit,
    onOverwrite: (keepEncryption: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var keep by remember { mutableStateOf(true) }
    var confirmOverwrite by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("保存 PDF") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("默认另存为新文件「$defaultName」，原文件保持不变。")
                if (encrypted) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = keep, onCheckedChange = { keep = it })
                        Text("保持加密（使用刚才输入的同一个密码）")
                    }
                    if (!keep) {
                        Text("⚠ 输出的文件将不再加密，任何人拿到都能直接打开。", color = MaterialTheme.colorScheme.error)
                    }
                    Text("密码只在这次打开期间保存在内存里，不会存到手机上。", style = MaterialTheme.typography.bodySmall)
                }
                if (hasStamps) Text(VISUAL_SIGNATURE_NOTE, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { onSaveAs(keep) }) { Text("另存为新文件") }
                if (canOverwrite) TextButton(onClick = { confirmOverwrite = true }) { Text("覆盖原文件…") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
    if (confirmOverwrite) {
        AlertDialog(
            onDismissRequest = { confirmOverwrite = false },
            title = { Text("覆盖原文件？") },
            text = { Text("原来的 PDF 会被替换成带标注的版本，无法撤销。" + if (encrypted && !keep) "\n\n⚠ 覆盖后的文件将不再加密。" else "") },
            confirmButton = { TextButton(onClick = { confirmOverwrite = false; onOverwrite(keep) }) { Text("覆盖") } },
            dismissButton = { TextButton(onClick = { confirmOverwrite = false }) { Text("取消") } },
        )
    }
}

fun signedName(original: String): String {
    val base = original.substringBeforeLast('.', original)
    return "$base-signed.pdf"
}

fun unusedRectF() = RectF()

/** Asks for a new open password twice. The password is returned once and never stored. */
@Composable
fun AddPasswordDialog(onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val mismatch = b.isNotEmpty() && a != b
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置打开密码") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("会另存一份用 AES-256 加密的副本，原文件不变。打开副本需要这个密码。密码不会被保存，忘记了就无法打开，请记牢。", style = MaterialTheme.typography.bodySmall)
                androidx.compose.material3.OutlinedTextField(
                    a, { a = it }, singleLine = true, label = { Text("新密码") },
                    visualTransformation = if (visible) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
                    supportingText = { if (a.isNotEmpty() && a.length < 6) Text("建议至少 6 位") },
                )
                androidx.compose.material3.OutlinedTextField(
                    b, { b = it }, singleLine = true, label = { Text("再输入一次") }, isError = mismatch,
                    visualTransformation = if (visible) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
                    supportingText = { if (mismatch) Text("两次输入不一致") },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(visible, { visible = it })
                    Text("显示密码")
                }
            }
        },
        confirmButton = { TextButton(enabled = a.isNotEmpty() && a == b, onClick = { onDone(a) }) { Text("选择保存位置") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
