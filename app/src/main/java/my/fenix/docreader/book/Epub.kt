package my.fenix.docreader.book

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.util.zip.ZipFile

open class EpubException(message: String) : IOException(message)

/** The EPUB is protected by DRM (Adobe ADEPT, Apple FairPlay, Readium LCP, ...). */
class EpubDrmException : EpubException("这本 EPUB 有 DRM 版权保护（加密），本应用无法打开。请使用购买它的书店应用阅读，或换一个无 DRM 的版本。")

/** An opened EPUB: the parsed [book] and access to its pictures. Close it when done. */
class EpubBook internal constructor(val book: Book, private val zip: ZipFile, private val names: Map<String, String>) : Closeable {
    fun image(path: String, limit: Long = 20L shl 20): ByteArray? {
        val real = names[path.lowercase()] ?: return null
        val e = zip.getEntry(real) ?: return null
        if (e.size > limit) return null
        return zip.getInputStream(e).use { it.readBytes() }
    }

    override fun close() = zip.close()
}

/**
 * Reads non-DRM EPUB 2 and 3 books: container.xml → OPF (metadata, manifest, spine) → nav (EPUB 3) or
 * NCX (EPUB 2) table of contents → XHTML chapters turned into [BookBlock]s with basic CSS.
 */
object EpubParser {
    private const val MAX_ENTRY = 24L shl 20
    private val fontObfuscation = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#rc")

    private class Item(val id: String, val href: String, val type: String, val props: String)

    fun open(file: File): EpubBook {
        val zip = try {
            ZipFile(file)
        } catch (e: Exception) {
            throw EpubException("不是有效的 EPUB 文件（无法按 zip 读取）。")
        }
        try {
            val names = HashMap<String, String>()
            for (e in zip.entries()) if (!e.isDirectory) names[e.name.lowercase()] = e.name
            fun read(path: String): String? {
                val real = names[path.lowercase()] ?: return null
                val e = zip.getEntry(real) ?: return null
                if (e.size > MAX_ENTRY) throw EpubException("EPUB 里的文件太大：" + path)
                return zip.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) }.removePrefix("\uFEFF")
            }
            checkDrm(names.keys, ::read)
            val container = read("META-INF/container.xml") ?: throw EpubException("不是有效的 EPUB 文件（缺少 META-INF/container.xml）。")
            val opfPath = Html.tokenize(container).filterIsInstance<HTok.Start>()
                .firstOrNull { it.local == "rootfile" }?.attr("full-path")?.let { decodePath(it) }
                ?: throw EpubException("EPUB 缺少内容清单（OPF）。")
            val opf = read(opfPath) ?: throw EpubException("找不到 EPUB 内容清单：" + opfPath)
            val book = parseOpf(opfPath, opf, ::read)
            return EpubBook(book, zip, names)
        } catch (e: Exception) {
            zip.close()
            throw e
        }
    }

    private fun checkDrm(names: Set<String>, read: (String) -> String?) {
        if ("meta-inf/rights.xml" in names) throw EpubDrmException()
        if ("meta-inf/license.lcpl" in names) throw EpubDrmException()
        if ("meta-inf/sinf.xml" in names) throw EpubDrmException()
        val enc = read("META-INF/encryption.xml") ?: return
        val algorithms = Html.tokenize(enc).filterIsInstance<HTok.Start>()
            .filter { it.local == "encryptionmethod" }
            .mapNotNull { it.attr("algorithm")?.lowercase() }
        if (algorithms.any { it !in fontObfuscation }) throw EpubDrmException()
    }

    internal fun parseOpf(opfPath: String, opf: String, read: (String) -> String?): Book {
        val base = opfPath.substringBeforeLast('/', "")
        val toks = Html.tokenize(opf)
        var title: String? = null
        var author: String? = null
        val items = LinkedHashMap<String, Item>()
        val spine = ArrayList<String>()
        var ncxId: String? = null
        var k = 0
        while (k < toks.size) {
            val t = toks[k]
            if (t is HTok.Start) {
                when (t.name) {
                    "dc:title", "title" -> if (title == null) title = textUntilEnd(toks, k, t.name)
                    "dc:creator", "creator" -> if (author == null) author = textUntilEnd(toks, k, t.name)
                }
                when (t.local) {
                    "item" -> {
                        val id = t.attr("id") ?: ""
                        val href = t.attr("href") ?: ""
                        if (href.isNotEmpty()) items[id] = Item(id, resolve(base, href), t.attr("media-type").orEmpty().lowercase(), t.attr("properties").orEmpty())
                    }
                    "itemref" -> if (t.attr("linear") != "no") t.attr("idref")?.let { spine.add(it) }
                    "spine" -> ncxId = t.attr("toc")
                }
            }
            k++
        }
        // Non-linear items (notes, covers) still count if nothing else is there.
        if (spine.isEmpty()) {
            toks.filterIsInstance<HTok.Start>().filter { it.local == "itemref" }.mapNotNullTo(spine) { it.attr("idref") }
        }
        val chapterPaths = spine.mapNotNull { items[it] }
            .filter { it.type.contains("html") || it.href.endsWith(".xhtml", true) || it.href.endsWith(".html", true) || it.href.endsWith(".htm", true) }
            .map { it.href }
            .distinct()
        if (chapterPaths.isEmpty()) throw EpubException("这本 EPUB 没有可读的正文。")

        val cssCache = HashMap<String, Css>()
        val chapters = ArrayList<Chapter>()
        for (p in chapterPaths) {
            val html = read(p) ?: continue
            val blocks = XhtmlToBlocks(p, html) { href -> cssCache.getOrPut(href) { read(href)?.let { Css.parse(it) } ?: Css.EMPTY } }.convert()
            chapters.add(Chapter("", blocks, p))
        }
        if (chapters.isEmpty()) throw EpubException("这本 EPUB 没有可读的正文。")

        // Table of contents: EPUB 3 nav first, then the EPUB 2 NCX.
        val navItem = items.values.firstOrNull { it.props.split(' ').contains("nav") }
        var rawToc: List<Triple<String, String, Int>> = navItem?.let { n -> read(n.href)?.let { parseNav(n.href, it) } }.orEmpty()
        if (rawToc.isEmpty()) {
            val ncx = (ncxId?.let { items[it] } ?: items.values.firstOrNull { it.type == "application/x-dtbncx+xml" })
            rawToc = ncx?.let { n -> read(n.href)?.let { parseNcx(n.href, it) } }.orEmpty()
        }
        val chapterIndex = chapters.withIndex().associate { (i, c) -> c.href.lowercase() to i }
        val toc = ArrayList<TocItem>()
        for ((label, href, depth) in rawToc) {
            val path = href.substringBefore('#').lowercase()
            val frag = href.substringAfter('#', "")
            val ci = chapterIndex[path] ?: continue
            val bi = if (frag.isEmpty()) 0 else chapters[ci].blocks.indexOfFirst { frag in it.anchors }.coerceAtLeast(0)
            toc.add(TocItem(label.ifBlank { "第 " + (ci + 1) + " 节" }, ci, bi, depth))
        }
        // Chapter titles: first TOC entry pointing at it, otherwise its first heading.
        val titled = chapters.mapIndexed { i, c ->
            val fromToc = toc.firstOrNull { it.chapter == i }?.title
            val heading = c.blocks.firstOrNull { it is BookBlock.Text && it.heading > 0 } as? BookBlock.Text
            c.copy(title = fromToc ?: heading?.text?.take(40) ?: ("第 " + (i + 1) + " 节"))
        }
        val finalToc = if (toc.isEmpty()) titled.mapIndexed { i, c -> TocItem(c.title, i, 0, 0) } else toc
        return Book(title?.trim()?.ifEmpty { null } ?: "EPUB", author?.trim()?.ifEmpty { null }, titled, finalToc)
    }

    private fun textUntilEnd(toks: List<HTok>, from: Int, name: String): String {
        val sb = StringBuilder()
        var k = from + 1
        while (k < toks.size) {
            val t = toks[k]
            if (t is HTok.End && t.name == name) break
            if (t is HTok.Text) sb.append(t.text)
            k++
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /** EPUB 3 navigation document: the nav with epub:type="toc" (or the first nav). */
    internal fun parseNav(path: String, html: String): List<Triple<String, String, Int>> {
        val base = path.substringBeforeLast('/', "")
        val toks = Html.tokenize(html)
        var start = toks.indexOfFirst { it is HTok.Start && it.local == "nav" && (it.attr("type") ?: "").contains("toc") }
        if (start < 0) start = toks.indexOfFirst { it is HTok.Start && it.local == "nav" }
        if (start < 0) return emptyList()
        val out = ArrayList<Triple<String, String, Int>>()
        var depth = -1
        var k = start + 1
        var navDepth = 1
        while (k < toks.size) {
            val t = toks[k]
            when {
                t is HTok.Start && t.local == "nav" -> navDepth++
                t is HTok.End && t.local == "nav" -> { navDepth--; if (navDepth == 0) break }
                t is HTok.Start && t.local == "ol" -> depth++
                t is HTok.End && t.local == "ol" -> depth--
                t is HTok.Start && t.local == "a" && !t.selfClose -> {
                    val href = t.attr("href")
                    val label = StringBuilder()
                    var j = k + 1
                    while (j < toks.size && !(toks[j] is HTok.End && (toks[j] as HTok.End).local == "a")) {
                        (toks[j] as? HTok.Text)?.let { label.append(it.text) }
                        j++
                    }
                    if (href != null) out.add(Triple(label.toString().replace(Regex("\\s+"), " ").trim(), resolve(base, href), depth.coerceAtLeast(0)))
                    k = j
                }
            }
            k++
        }
        return out
    }

    /** EPUB 2 NCX: nested navPoints with navLabel/text and content@src. */
    internal fun parseNcx(path: String, xml: String): List<Triple<String, String, Int>> {
        val base = path.substringBeforeLast('/', "")
        val toks = Html.tokenize(xml)
        val out = ArrayList<Triple<String, String, Int>>()
        var depth = -1
        var label: String? = null
        var inText = false
        val pendingLabel = StringBuilder()
        for (t in toks) {
            when {
                t is HTok.Start && t.local == "navpoint" -> { depth++; label = null }
                t is HTok.End && t.local == "navpoint" -> depth--
                t is HTok.Start && t.local == "text" -> { inText = true; pendingLabel.setLength(0) }
                t is HTok.End && t.local == "text" -> { inText = false; if (depth >= 0) label = pendingLabel.toString().trim() }
                t is HTok.Text && inText -> pendingLabel.append(t.text)
                t is HTok.Start && t.local == "content" && depth >= 0 -> {
                    val src = t.attr("src") ?: continue
                    out.add(Triple((label ?: "").replace(Regex("\\s+"), " "), resolve(base, src), depth))
                }
            }
        }
        return out
    }

    fun decodePath(p: String): String = try {
        URLDecoder.decode(p.replace("+", "%2B"), "UTF-8")
    } catch (e: IllegalArgumentException) {
        p
    }

    /** Resolves [href] (keeps a #fragment) against [baseDir], inside the zip. */
    fun resolve(baseDir: String, href: String): String {
        val frag = href.substringAfter('#', "")
        val pathPart = decodePath(href.substringBefore('#'))
        val parts = ArrayList<String>()
        if (!pathPart.startsWith("/") && baseDir.isNotEmpty()) parts.addAll(baseDir.split('/').filter { it.isNotEmpty() })
        for (seg in pathPart.split('/')) {
            when (seg) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(seg)
            }
        }
        val p = parts.joinToString("/")
        return if (frag.isEmpty()) p else "$p#$frag"
    }
}

/** Turns one XHTML content document into blocks. */
internal class XhtmlToBlocks(private val path: String, private val html: String, private val cssLoader: (String) -> Css) {
    private val base = path.substringBeforeLast('/', "")
    private val out = ArrayList<BookBlock>()
    private val sb = StringBuilder()
    private val spans = ArrayList<StyleSpan>()
    private var anchors = ArrayList<String>()
    private var heading = 0
    private var align = 0
    private var pre = 0

    private data class Frame(val name: String, val bold: Boolean, val italic: Boolean, val hidden: Boolean, val boldStart: Int, val align: Int?)

    private val blockTags = setOf(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "blockquote", "section", "article", "header", "footer",
        "aside", "figure", "figcaption", "pre", "tr", "dt", "dd", "table", "ul", "ol", "dl", "body", "hr", "center", "nav", "main",
    )
    private val voidTags = setOf("br", "img", "hr", "meta", "link", "input", "col", "area", "base", "wbr", "source", "image")

    fun convert(): List<BookBlock> {
        val toks = Html.tokenize(html)
        // CSS: <style> blocks and linked stylesheets.
        var css = Css.EMPTY
        val cssText = StringBuilder()
        for ((i, t) in toks.withIndex()) {
            if (t is HTok.Start && t.local == "style") (toks.getOrNull(i + 1) as? HTok.Text)?.let { cssText.append(it.text).append('\n') }
        }
        val linked = toks.filterIsInstance<HTok.Start>().filter { it.local == "link" && (it.attr("rel") ?: "").contains("stylesheet") }
            .mapNotNull { it.attr("href") }.map { cssLoader(EpubParser.resolve(base, it).substringBefore('#')) }
        val inlineCss = Css.parse(cssText.toString())
        val stack = ArrayList<Frame>()
        var inBody = toks.none { it is HTok.Start && it.local == "body" }
        var skipDepth = 0
        var i = 0
        while (i < toks.size) {
            val t = toks[i]
            i++
            when (t) {
                is HTok.Start -> {
                    val n = t.local
                    if (n == "body") { inBody = true; continue }
                    if (!inBody) continue
                    if (skipDepth > 0) { if (!t.selfClose && n !in voidTags) skipDepth++; continue }
                    if (n == "head" || n == "script" || n == "style" || n == "title") {
                        if (!t.selfClose) skipDepth = 1
                        continue
                    }
                    val classes = t.attr("class")?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty()
                    var st = CssStyle()
                    for (c in linked) st = st.merge(c.styleFor(n, classes, null))
                    st = st.merge(inlineCss.styleFor(n, classes, t.attr("style")))
                    if (st.hidden == true || (t.attr("hidden") != null) || (t.attr("type") ?: "").contains("pagebreak")) {
                        if (!t.selfClose && n !in voidTags) skipDepth = 1
                        continue
                    }
                    t.attr("id")?.let { anchors.add(it) }
                    t.attr("name")?.takeIf { n == "a" }?.let { anchors.add(it) }
                    when (n) {
                        "br" -> { sb.append('\n'); continue }
                        "img", "image" -> {
                            val src = t.attr("src") ?: t.attr("href") ?: t.attr("xlink:href")
                            if (src != null && !src.startsWith("data:") && !src.contains("://")) {
                                flush()
                                out.add(BookBlock.Image(EpubParser.resolve(base, src).substringBefore('#'), t.attr("alt").orEmpty(), anchors.toList()))
                                anchors = ArrayList()
                            } else {
                                t.attr("alt")?.takeIf { it.isNotBlank() }?.let { sb.append(it) }
                            }
                            continue
                        }
                        "hr" -> { flush(); continue }
                    }
                    if (n in blockTags) flush()
                    if (n.length == 2 && n[0] == 'h' && n[1] in '1'..'6') heading = n[1] - '0'
                    if (n == "pre") pre++
                    if (n == "li" && sb.isEmpty()) sb.append("• ")
                    if (n == "td" || n == "th") { if (sb.isNotEmpty() && !sb.endsWith(" ")) sb.append("  ") }
                    val parent = stack.lastOrNull()
                    val bold = (parent?.bold ?: false) || n == "b" || n == "strong" || (st.bold == true)
                    val italic = (parent?.italic ?: false) || n == "i" || n == "em" || n == "cite" || (st.italic == true)
                    val ownAlign = st.align ?: if (n == "center") 1 else null
                    if (ownAlign != null && n in blockTags) align = ownAlign
                    if (!t.selfClose && n !in voidTags) stack.add(Frame(n, bold && st.bold != false, italic && st.italic != false, false, sb.length, ownAlign))
                }
                is HTok.End -> {
                    val n = t.local
                    if (n == "body") { inBody = false; continue }
                    if (!inBody) continue
                    if (skipDepth > 0) { skipDepth--; continue }
                    val idx = stack.indexOfLast { it.name == n }
                    if (idx < 0) continue
                    // close everything above it too (unclosed tags)
                    while (stack.size > idx) {
                        val f = stack.removeAt(stack.size - 1)
                        val parent = stack.lastOrNull()
                        if ((f.bold && parent?.bold != true) || (f.italic && parent?.italic != true)) {
                            if (sb.length > f.boldStart) spans.add(StyleSpan(f.boldStart, sb.length, f.bold && parent?.bold != true, f.italic && parent?.italic != true))
                        }
                        if (f.name == "pre") pre = (pre - 1).coerceAtLeast(0)
                        if (f.name in blockTags) {
                            flush()
                            if (f.align != null) align = stack.lastOrNull { it.align != null }?.align ?: 0
                        }
                    }
                }
                is HTok.Text -> {
                    if (!inBody || skipDepth > 0) continue
                    if (pre > 0) {
                        sb.append(t.text)
                    } else {
                        val collapsed = t.text.replace(Regex("[ \\t\\r\\n\\f]+"), " ")
                        if (collapsed == " " && (sb.isEmpty() || sb.endsWith(" ") || sb.endsWith("\n"))) continue
                        sb.append(if (sb.isEmpty() || sb.endsWith("\n")) collapsed.trimStart() else collapsed)
                    }
                }
            }
        }
        flush()
        return out
    }

    private fun flush() {
        // Trim, shifting spans accordingly.
        var start = 0
        var end = sb.length
        while (start < end && (sb[start].isWhitespace() || sb[start] == '\u00A0')) start++
        while (end > start && (sb[end - 1].isWhitespace() || sb[end - 1] == '\u00A0')) end--
        if (end > start) {
            val text = sb.substring(start, end)
            val sp = spans.mapNotNull { s ->
                val a = (s.start - start).coerceIn(0, text.length)
                val b = (s.end - start).coerceIn(0, text.length)
                if (b > a) s.copy(start = a, end = b) else null
            }
            out.add(BookBlock.Text(text, sp, heading, align, anchors.toList(), pre > 0))
            anchors = ArrayList()
        }
        sb.setLength(0)
        spans.clear()
        heading = 0
    }
}
