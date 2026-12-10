package my.fenix.docreader.ui.markdown

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import my.fenix.docreader.markdown.MdBlock
import my.fenix.docreader.markdown.MdSpan
import my.fenix.docreader.ui.PaperColors

/** Resolves an image source; returns null when it cannot be shown (remote, missing, no folder access). */
typealias MdImageLoader = suspend (src: String) -> ImageBitmap?

@Composable
fun MarkdownView(
    blocks: List<MdBlock>,
    colors: PaperColors,
    fontSize: Float,
    state: LazyListState,
    loadImage: MdImageLoader,
    onLink: (String) -> Unit,
    onImageMissing: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    SelectionContainer(modifier) {
        LazyColumn(state = state, modifier = Modifier.fillMaxWidth().background(colors.background), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
            itemsIndexed(blocks) { _, block ->
                Block(block, colors, fontSize, loadImage, onLink, onImageMissing)
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

fun headingSlug(text: String): String =
    text.trim().lowercase().replace(Regex("""[^\p{L}\p{N}\s-]"""), "").replace(Regex("""\s+"""), "-")

fun spansToAnnotated(spans: List<MdSpan>, colors: PaperColors, onLink: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    for (s in spans) {
        val style = SpanStyle(
            fontWeight = if (s.bold) FontWeight.Bold else null,
            fontStyle = if (s.italic) FontStyle.Italic else null,
            fontFamily = if (s.code) FontFamily.Monospace else null,
            background = if (s.code) colors.codeBg else androidx.compose.ui.graphics.Color.Unspecified,
            textDecoration = when {
                s.strike && s.link != null -> TextDecoration.combine(listOf(TextDecoration.LineThrough, TextDecoration.Underline))
                s.strike -> TextDecoration.LineThrough
                s.link != null -> TextDecoration.Underline
                else -> null
            },
            color = if (s.link != null) colors.link else androidx.compose.ui.graphics.Color.Unspecified,
        )
        val link = s.link
        if (link != null) {
            withLink(LinkAnnotation.Clickable(tag = link) { onLink(link) }) { withStyle(style) { append(s.text) } }
        } else {
            withStyle(style) { append(s.text) }
        }
    }
}

@Composable
private fun Block(
    block: MdBlock,
    colors: PaperColors,
    fontSize: Float,
    loadImage: MdImageLoader,
    onLink: (String) -> Unit,
    onImageMissing: (String) -> Unit,
) {
    val base = TextStyle(color = colors.text, fontSize = fontSize.sp, lineHeight = (fontSize * 1.55f).sp)
    when (block) {
        is MdBlock.Heading -> {
            val scale = when (block.level) { 1 -> 1.7f; 2 -> 1.45f; 3 -> 1.25f; 4 -> 1.1f; else -> 1.0f }
            Column {
                Text(
                    spansToAnnotated(block.spans, colors, onLink),
                    style = base.copy(fontSize = (fontSize * scale).sp, lineHeight = (fontSize * scale * 1.3f).sp, fontWeight = FontWeight.Bold),
                )
                if (block.level <= 2) HorizontalDivider(Modifier.padding(top = 4.dp), color = colors.border)
            }
        }
        is MdBlock.Para -> Text(spansToAnnotated(block.spans, colors, onLink), style = base)
        is MdBlock.ListItem -> Row(Modifier.padding(start = (block.depth * 18).dp)) {
            val marker = when (block.checked) {
                true -> "☑"
                false -> "☐"
                null -> block.marker
            }
            Text(marker, style = base, modifier = Modifier.width(if (marker.length > 2) 36.dp else 22.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                block.blocks.forEach { Block(it, colors, fontSize, loadImage, onLink, onImageMissing) }
            }
        }
        is MdBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(colors.border))
            Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                block.blocks.forEach { Block(it, colors.copy(text = colors.muted), fontSize, loadImage, onLink, onImageMissing) }
            }
        }
        is MdBlock.CodeBlock -> Box(
            Modifier.fillMaxWidth().background(colors.codeBg, RoundedCornerShape(6.dp)).horizontalScroll(rememberScrollState()).padding(12.dp),
        ) {
            Text(block.code, style = base.copy(fontFamily = FontFamily.Monospace, fontSize = (fontSize * 0.85f).sp, lineHeight = (fontSize * 1.3f).sp))
        }
        MdBlock.Rule -> HorizontalDivider(color = colors.border, thickness = 2.dp)
        is MdBlock.Html -> Text(block.raw, style = base.copy(fontFamily = FontFamily.Monospace, color = colors.muted, fontSize = (fontSize * 0.85f).sp))
        is MdBlock.Table -> MdTable(block, colors, fontSize, onLink)
        is MdBlock.ImageBlock -> MdImage(block, colors, fontSize, loadImage, onImageMissing)
    }
}

@Composable
private fun MdTable(t: MdBlock.Table, colors: PaperColors, fontSize: Float, onLink: (String) -> Unit) {
    val cols = maxOf(t.header.size, t.rows.maxOfOrNull { it.size } ?: 0)
    val widths = (0 until cols).map { c ->
        val longest = (listOfNotNull(t.header.getOrNull(c)) + t.rows.mapNotNull { it.getOrNull(c) })
            .maxOfOrNull { cell -> cell.sumOf { it.text.length } } ?: 4
        (longest * fontSize * 0.75f).coerceIn(56f, 280f).dp
    }
    val style = TextStyle(color = colors.text, fontSize = (fontSize * 0.9f).sp)
    Box(Modifier.horizontalScroll(rememberScrollState())) {
        Column(Modifier.border(1.dp, colors.border)) {
            Row(Modifier.background(colors.codeBg)) {
                for (c in 0 until cols) {
                    Box(Modifier.width(widths[c]).border(0.5.dp, colors.border).padding(6.dp)) {
                        Text(spansToAnnotated(t.header.getOrNull(c).orEmpty(), colors, onLink), style = style.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
            t.rows.forEach { row ->
                Row(Modifier.height(IntrinsicSize.Min)) {
                    for (c in 0 until cols) {
                        val align = when (t.align.getOrNull(c)) { 1 -> Alignment.TopCenter; 2 -> Alignment.TopEnd; else -> Alignment.TopStart }
                        Box(Modifier.width(widths[c]).fillMaxHeight().border(0.5.dp, colors.border).padding(6.dp), contentAlignment = align) {
                            Text(spansToAnnotated(row.getOrNull(c).orEmpty(), colors, onLink), style = style)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MdImage(b: MdBlock.ImageBlock, colors: PaperColors, fontSize: Float, loadImage: MdImageLoader, onImageMissing: (String) -> Unit) {
    val image by produceState<ImageBitmap?>(null, b.src) {
        value = withContext(Dispatchers.IO) { runCatching { loadImage(b.src) }.getOrNull() }
    }
    val img = image
    if (img != null) {
        Image(
            img,
            contentDescription = b.alt,
            contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().heightIn(max = 1200.dp),
        )
    } else {
        Box(
            Modifier.fillMaxWidth().border(1.dp, colors.border, RoundedCornerShape(6.dp)).padding(10.dp),
        ) {
            Text(
                buildAnnotatedString {
                    append("🖼 ")
                    append(b.alt.ifBlank { "图片" })
                    append("\n")
                    withStyle(SpanStyle(color = colors.muted, fontSize = (fontSize * 0.8f).sp)) {
                        append(b.src)
                        append("\n")
                        append(
                            if (my.fenix.docreader.markdown.MdModel.isRemote(b.src)) "网络图片不加载（本应用只在检查更新时联网）。"
                            else "点这里授权文档所在文件夹后显示本地图片。",
                        )
                    }
                },
                style = TextStyle(color = colors.text, fontSize = (fontSize * 0.9f).sp),
                modifier = if (my.fenix.docreader.markdown.MdModel.isRemote(b.src)) Modifier else Modifier.clickableNoRipple { onImageMissing(b.src) },
            )
        }
    }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(onClick = onClick))
