package my.fenix.docreader.book

/** A token of tolerant (X)HTML / XML: start tag, end tag or text. Names are lower-case. */
sealed class HTok {
    data class Start(val name: String, val attrs: Map<String, String>, val selfClose: Boolean) : HTok() {
        val local: String get() = name.substringAfter(':')
        fun attr(n: String): String? = attrs[n] ?: attrs.entries.firstOrNull { it.key.substringAfter(':') == n }?.value
    }
    data class End(val name: String) : HTok() {
        val local: String get() = name.substringAfter(':')
    }
    data class Text(val text: String) : HTok()
}

/**
 * A forgiving tokenizer for EPUB XHTML, OPF, NCX and container files. It never throws on bad markup
 * (unclosed tags, HTML entities, stray '<'), which real-world EPUBs are full of. No DTDs or external
 * entities are ever loaded.
 */
object Html {
    fun tokenize(s: String): List<HTok> {
        val out = ArrayList<HTok>()
        val text = StringBuilder()
        fun flush() {
            if (text.isNotEmpty()) {
                out.add(HTok.Text(decode(text.toString())))
                text.setLength(0)
            }
        }
        var i = 0
        val n = s.length
        while (i < n) {
            val c = s[i]
            if (c != '<') {
                text.append(c); i++; continue
            }
            when {
                s.startsWith("<!--", i) -> {
                    val e = s.indexOf("-->", i + 4)
                    i = if (e < 0) n else e + 3
                }
                s.startsWith("<![CDATA[", i) -> {
                    val e = s.indexOf("]]>", i + 9)
                    text.append(s, i + 9, if (e < 0) n else e)
                    i = if (e < 0) n else e + 3
                }
                s.startsWith("<?", i) || s.startsWith("<!", i) -> {
                    val e = s.indexOf('>', i)
                    i = if (e < 0) n else e + 1
                }
                i + 1 < n && s[i + 1] == '/' -> {
                    val e = s.indexOf('>', i)
                    if (e < 0) { text.append(c); i++; continue }
                    flush()
                    out.add(HTok.End(s.substring(i + 2, e).trim().lowercase()))
                    i = e + 1
                }
                i + 1 < n && (s[i + 1].isLetter() || s[i + 1] == '_') -> {
                    val e = tagEnd(s, i + 1)
                    if (e < 0) { text.append(c); i++; continue }
                    flush()
                    val tag = parseTag(s.substring(i + 1, e))
                    out.add(tag)
                    i = e + 1
                    // Raw text elements: take everything up to the matching end tag as text.
                    if (!tag.selfClose && (tag.name == "script" || tag.name == "style")) {
                        val close = s.indexOf("</" + tag.name, i, ignoreCase = true)
                        val end = if (close < 0) n else close
                        if (tag.name == "style") out.add(HTok.Text(s.substring(i, end)))
                        i = end
                    }
                }
                else -> { text.append(c); i++ }
            }
        }
        flush()
        return out
    }

    /** Finds the '>' closing a tag, skipping quoted attribute values. */
    private fun tagEnd(s: String, from: Int): Int {
        var q = 0.toChar()
        var i = from
        while (i < s.length) {
            val c = s[i]
            if (q != 0.toChar()) {
                if (c == q) q = 0.toChar()
            } else if (c == '"' || c == '\'') {
                q = c
            } else if (c == '>') {
                return i
            }
            i++
        }
        return -1
    }

    private fun parseTag(body: String): HTok.Start {
        var b = body.trim()
        val self = b.endsWith("/")
        if (self) b = b.dropLast(1).trimEnd()
        var i = 0
        while (i < b.length && !b[i].isWhitespace()) i++
        val name = b.substring(0, i).lowercase()
        val attrs = LinkedHashMap<String, String>()
        while (i < b.length) {
            while (i < b.length && b[i].isWhitespace()) i++
            val ks = i
            while (i < b.length && !b[i].isWhitespace() && b[i] != '=') i++
            if (ks == i) { i++; continue }
            val key = b.substring(ks, i).lowercase()
            while (i < b.length && b[i].isWhitespace()) i++
            var value = ""
            if (i < b.length && b[i] == '=') {
                i++
                while (i < b.length && b[i].isWhitespace()) i++
                if (i < b.length && (b[i] == '"' || b[i] == '\'')) {
                    val q = b[i]
                    val e = b.indexOf(q, i + 1).let { if (it < 0) b.length else it }
                    value = b.substring(i + 1, e)
                    i = e + 1
                } else {
                    val vs = i
                    while (i < b.length && !b[i].isWhitespace()) i++
                    value = b.substring(vs, i)
                }
            }
            attrs[key] = decode(value)
        }
        return HTok.Start(name, attrs, self)
    }

    private val named = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0",
        "mdash" to "—", "ndash" to "–", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“",
        "rdquo" to "”", "middot" to "·", "copy" to "©", "reg" to "®", "trade" to "™", "times" to "×",
        "divide" to "÷", "laquo" to "«", "raquo" to "»", "bull" to "•", "deg" to "°", "ensp" to "\u2002",
        "emsp" to "\u2003", "thinsp" to "\u2009", "shy" to "", "zwj" to "", "zwnj" to "", "eacute" to "é",
        "egrave" to "è", "agrave" to "à", "ccedil" to "ç", "uuml" to "ü", "ouml" to "ö", "auml" to "ä",
    )

    fun decode(s: String): String {
        if (s.indexOf('&') < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val semi = s.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 10)) {
                    val ent = s.substring(i + 1, semi)
                    val rep = when {
                        ent.startsWith("#x") || ent.startsWith("#X") -> ent.substring(2).toIntOrNull(16)?.let { cp(it) }
                        ent.startsWith("#") -> ent.substring(1).toIntOrNull()?.let { cp(it) }
                        else -> named[ent] ?: named[ent.lowercase()]
                    }
                    if (rep != null) { sb.append(rep); i = semi + 1; continue }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    private fun cp(v: Int): String? = if (v in 1..0x10FFFF && v !in 0xD800..0xDFFF) String(Character.toChars(v)) else null
}

/** Style facts the reader understands. Null = not set. */
data class CssStyle(val bold: Boolean? = null, val italic: Boolean? = null, val align: Int? = null, val hidden: Boolean? = null) {
    fun merge(o: CssStyle) = CssStyle(o.bold ?: bold, o.italic ?: italic, o.align ?: align, o.hidden ?: hidden)
}

/** Very small CSS: element, .class and element.class selectors (last part of a compound selector). */
class Css(private val rules: List<Pair<String, CssStyle>>) {
    fun styleFor(tag: String, classes: List<String>, inline: String?): CssStyle {
        var s = CssStyle()
        for ((sel, st) in rules) {
            val el = sel.substringBefore('.').ifEmpty { null }
            val cls = sel.split('.').drop(1)
            if (el != null && el != "*" && el != tag) continue
            if (cls.any { it !in classes }) continue
            if (el == null && cls.isEmpty()) continue
            s = s.merge(st)
        }
        if (!inline.isNullOrBlank()) s = s.merge(parseDecls(inline))
        return s
    }

    companion object {
        val EMPTY = Css(emptyList())

        fun parse(text: String): Css {
            val rules = ArrayList<Pair<String, CssStyle>>()
            val noComments = text.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), " ")
            val re = Regex("([^{}@]+)\\{([^{}]*)\\}")
            for (m in re.findAll(noComments)) {
                val st = parseDecls(m.groupValues[2])
                if (st == CssStyle()) continue
                for (raw in m.groupValues[1].split(',')) {
                    val last = raw.trim().split(Regex("[\\s>+~]+")).lastOrNull()?.substringBefore(':')?.substringBefore('[')?.lowercase() ?: continue
                    if (last.isNotEmpty() && !last.contains('#')) rules.add(last to st)
                }
            }
            return Css(rules)
        }

        fun parseDecls(d: String): CssStyle {
            var s = CssStyle()
            for (decl in d.split(';')) {
                val k = decl.substringBefore(':').trim().lowercase()
                val v = decl.substringAfter(':', "").trim().lowercase().removeSuffix("!important").trim()
                when (k) {
                    "font-weight" -> s = s.copy(bold = v == "bold" || v == "bolder" || (v.toIntOrNull() ?: 0) >= 600)
                    "font-style" -> s = s.copy(italic = v == "italic" || v == "oblique")
                    "text-align" -> s = s.copy(align = when (v) { "center" -> 1; "right", "end" -> 2; "left", "start", "justify" -> 0; else -> null })
                    "display" -> s = s.copy(hidden = v == "none")
                }
            }
            return s
        }
    }
}
