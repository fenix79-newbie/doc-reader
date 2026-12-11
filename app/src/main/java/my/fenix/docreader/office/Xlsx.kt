package my.fenix.docreader.office

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class SheetInfo(val name: String, val part: String, val hidden: Boolean)

data class Merge(val firstRow: Int, val firstCol: Int, val lastRow: Int, val lastCol: Int)

/** One row of a sheet: sorted column indexes and their display strings. */
class SheetRow(val index: Int, val cols: IntArray, val values: Array<String>) {
    fun valueAt(col: Int): String? {
        val i = cols.binarySearch(col)
        return if (i >= 0) values[i] else null
    }
}

class SheetData(
    val rows: List<SheetRow>,
    val maxRow: Int,
    val maxCol: Int,
    val colWidthsChars: Map<Int, Float>,
    val hiddenCols: Set<Int>,
    val merges: List<Merge>,
    val truncated: Boolean,
    val cellCount: Int,
) {
    private val byIndex: Map<Int, SheetRow> = rows.associateBy { it.index }
    fun row(index: Int): SheetRow? = byIndex[index]
}

class Workbook(val sheets: List<SheetInfo>, internal val shared: List<String>, internal val styles: List<NumFormat>, internal val date1904: Boolean)

enum class NumKind { GENERAL, DATE, TIME, DATETIME, PERCENT, TEXT }

data class NumFormat(val kind: NumKind, val decimals: Int = -1)

object CellRef {
    /** "AB12" -> (row 11, col 27), zero based. */
    fun parse(ref: String): Pair<Int, Int>? {
        var i = 0
        var col = 0
        val s = ref.trim().replace("$", "")
        while (i < s.length && s[i].isLetter()) {
            col = col * 26 + (s[i].uppercaseChar() - 'A' + 1)
            i++
        }
        if (i == 0 || i == s.length) return null
        val row = s.substring(i).toIntOrNull() ?: return null
        return (row - 1) to (col - 1)
    }

    fun columnName(col: Int): String {
        var x = col + 1
        val sb = StringBuilder()
        while (x > 0) {
            val r = (x - 1) % 26
            sb.insert(0, 'A' + r)
            x = (x - 1) / 26
        }
        return sb.toString()
    }

    fun parseRange(ref: String): Merge? {
        val parts = ref.split(':')
        val a = parse(parts[0]) ?: return null
        val b = if (parts.size > 1) parse(parts[1]) ?: return null else a
        return Merge(minOf(a.first, b.first), minOf(a.second, b.second), maxOf(a.first, b.first), maxOf(a.second, b.second))
    }
}

object XlsxParser {
    const val MAX_CELLS = 600_000
    const val MAX_COLS = 16_384
    const val MAX_SHARED_CHARS = 60_000_000L

    fun openWorkbook(pkg: OoxmlPackage): Workbook {
        val root = pkg.rels("")
        val wbPath = root.values.firstOrNull { it.type.endsWith("/officeDocument") && !it.external }?.target
            ?.takeIf { pkg.has(it) } ?: "xl/workbook.xml"
        if (!pkg.has(wbPath)) throw OfficeFormatException("这不是 Excel 工作簿（缺少 xl/workbook.xml）。")
        val rels = pkg.rels(wbPath)
        val sheets = ArrayList<SheetInfo>()
        var date1904 = false
        pkg.stream(wbPath)!!.use {
            Sax.parse(it, object : DefaultHandler() {
                override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
                    when (Sax.name(localName, qName)) {
                        "sheet" -> {
                            val name = Sax.attr(a, "name") ?: "Sheet"
                            val id = Sax.relAttr(a, "id") ?: return
                            val part = rels[id]?.takeIf { !it.external }?.target ?: return
                            val state = Sax.attr(a, "state")
                            sheets.add(SheetInfo(name, part, state == "hidden" || state == "veryHidden"))
                        }
                        "workbookPr" -> date1904 = Sax.attr(a, "date1904").let { v -> v == "1" || v == "true" }
                    }
                }
            })
        }
        val sharedPath = rels.values.firstOrNull { it.type.endsWith("/sharedStrings") }?.target ?: "xl/sharedStrings.xml"
        val stylesPath = rels.values.firstOrNull { it.type.endsWith("/styles") }?.target ?: "xl/styles.xml"
        return Workbook(sheets, readShared(pkg, sharedPath), readStyles(pkg, stylesPath), date1904)
    }

    private fun readShared(pkg: OoxmlPackage, path: String): List<String> {
        val input = pkg.stream(path) ?: return emptyList()
        val out = ArrayList<String>()
        input.use {
            Sax.parse(it, object : DefaultHandler() {
                val sb = StringBuilder()
                var inT = false
                var skip = 0
                var total = 0L
                override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
                    when (Sax.name(localName, qName)) {
                        "si" -> sb.setLength(0)
                        "t" -> inT = true
                        "rPh", "phoneticPr" -> skip++
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inT && skip == 0) sb.append(ch, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    when (Sax.name(localName, qName)) {
                        "t" -> inT = false
                        "rPh", "phoneticPr" -> skip = (skip - 1).coerceAtLeast(0)
                        "si" -> {
                            total += sb.length
                            if (total > MAX_SHARED_CHARS) throw OfficeFormatException("共享字符串太多，表格太大，无法打开。")
                            out.add(sb.toString())
                        }
                    }
                }
            })
        }
        return out
    }

    private fun readStyles(pkg: OoxmlPackage, path: String): List<NumFormat> {
        val input = pkg.stream(path) ?: return emptyList()
        val custom = HashMap<Int, String>()
        val xfFmt = ArrayList<Int>()
        input.use {
            Sax.parse(it, object : DefaultHandler() {
                var inCellXfs = false
                override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
                    when (Sax.name(localName, qName)) {
                        "numFmt" -> {
                            val id = Sax.attr(a, "numFmtId")?.toIntOrNull() ?: return
                            custom[id] = Sax.attr(a, "formatCode").orEmpty()
                        }
                        "cellXfs" -> inCellXfs = true
                        "xf" -> if (inCellXfs) xfFmt.add(Sax.attr(a, "numFmtId")?.toIntOrNull() ?: 0)
                    }
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    if (Sax.name(localName, qName) == "cellXfs") inCellXfs = false
                }
            })
        }
        return xfFmt.map { id -> classify(id, custom[id]) }
    }

    fun classify(id: Int, code: String?): NumFormat {
        if (code == null) {
            return when (id) {
                14, 15, 16, 17, in 27..31, in 34..36, in 50..58 -> NumFormat(NumKind.DATE)
                18, 19, 20, 21, 45, 46, 47, 32, 33 -> NumFormat(NumKind.TIME)
                22 -> NumFormat(NumKind.DATETIME)
                9 -> NumFormat(NumKind.PERCENT, 0)
                10 -> NumFormat(NumKind.PERCENT, 2)
                49 -> NumFormat(NumKind.TEXT)
                2, 4, 40, 39 -> NumFormat(NumKind.GENERAL, 2)
                1, 3, 37, 38 -> NumFormat(NumKind.GENERAL, 0)
                else -> NumFormat(NumKind.GENERAL)
            }
        }
        val section = code.split(';').first()
        val stripped = section
            .replace(Regex("\"[^\"]*\""), "")
            .replace(Regex("""\\."""), "")
            .replace(Regex("""\[(?!h\]|hh\]|m\]|mm\]|s\]|ss\])[^\]]*\]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("_."), "")
        val lower = stripped.lowercase()
        if (lower == "general" || lower.isBlank()) return NumFormat(NumKind.GENERAL)
        if (lower == "@") return NumFormat(NumKind.TEXT)
        val hasDate = lower.contains('y') || lower.contains('d') || (lower.contains('m') && !lower.contains('h') && !lower.contains('s'))
        val hasTime = lower.contains('h') || lower.contains('s') || lower.contains("am/pm")
        if (hasDate && hasTime) return NumFormat(NumKind.DATETIME)
        if (hasDate) return NumFormat(NumKind.DATE)
        if (hasTime) return NumFormat(NumKind.TIME)
        val decimals = Regex("""\.([0#?]+)""").find(lower)?.groupValues?.get(1)?.length ?: if (lower.contains('0') || lower.contains('#')) 0 else -1
        if (lower.contains('%')) return NumFormat(NumKind.PERCENT, maxOf(decimals, 0))
        return NumFormat(NumKind.GENERAL, decimals)
    }

    private val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val dateTimeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun formatNumber(raw: String, fmt: NumFormat?, date1904: Boolean): String {
        val d = raw.trim().toDoubleOrNull() ?: return raw
        return when (fmt?.kind) {
            NumKind.DATE, NumKind.TIME, NumKind.DATETIME -> serialToText(d, fmt.kind, date1904) ?: general(d, -1)
            NumKind.PERCENT -> general(d * 100, fmt.decimals) + "%"
            NumKind.TEXT -> raw
            else -> general(d, fmt?.decimals ?: -1)
        }
    }

    fun serialToText(serial: Double, kind: NumKind, date1904: Boolean): String? {
        if (serial < 0 || serial > 2_958_465) return null
        val base = if (date1904) LocalDate.of(1904, 1, 1) else LocalDate.of(1899, 12, 30)
        var days = Math.floor(serial).toLong()
        var seconds = Math.round((serial - Math.floor(serial)) * 86400.0)
        if (seconds >= 86400) {
            days += 1
            seconds -= 86400
        }
        val dt = LocalDateTime.of(base.plusDays(days), java.time.LocalTime.ofSecondOfDay(seconds))
        return when (kind) {
            NumKind.DATE -> if (seconds == 0L) dt.format(dateFmt) else dt.format(dateTimeFmt)
            NumKind.TIME -> if (serial >= 1.0) dt.format(dateTimeFmt) else dt.format(timeFmt)
            else -> dt.format(dateTimeFmt)
        }
    }

    /** Excel-like general format: up to 11 significant digits, no trailing zeros. */
    fun general(d: Double, decimals: Int): String {
        if (d.isNaN() || d.isInfinite()) return d.toString()
        if (decimals >= 0) {
            return BigDecimal(d).setScale(decimals, java.math.RoundingMode.HALF_UP).toPlainString()
        }
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return d.toLong().toString()
        val abs = Math.abs(d)
        if (abs >= 1e15 || abs < 1e-9) return String.format(java.util.Locale.ROOT, "%.5E", d)
        val bd = BigDecimal(d).round(MathContext(11)).stripTrailingZeros()
        return bd.toPlainString()
    }

    fun readSheet(pkg: OoxmlPackage, wb: Workbook, sheet: SheetInfo): SheetData {
        val input = pkg.stream(sheet.part) ?: throw OfficeFormatException("找不到工作表「${sheet.name}」。")
        val rows = ArrayList<SheetRow>()
        val widths = HashMap<Int, Float>()
        val hidden = HashSet<Int>()
        val merges = ArrayList<Merge>()
        var maxRow = -1
        var maxCol = -1
        var cells = 0
        var truncated = false
        input.use {
            Sax.parse(it, object : DefaultHandler() {
                var rowIndex = -1
                var nextRow = 0
                var nextCol = 0
                val rowCols = ArrayList<Int>()
                val rowVals = ArrayList<String>()
                var col = -1
                var type: String? = null
                var style = 0
                val value = StringBuilder()
                val inline = StringBuilder()
                var inV = false
                var inT = false
                var inIs = false
                var skip = 0

                override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
                    when (Sax.name(localName, qName)) {
                        "col" -> {
                            val min = (Sax.attr(a, "min")?.toIntOrNull() ?: return) - 1
                            val max = ((Sax.attr(a, "max")?.toIntOrNull() ?: (min + 1)) - 1).coerceAtMost(min + 2000)
                            val width = Sax.attr(a, "width")?.toFloatOrNull()
                            val isHidden = Sax.attr(a, "hidden").let { v -> v == "1" || v == "true" }
                            for (c in min..max) {
                                if (width != null) widths[c] = width
                                if (isHidden) hidden.add(c)
                            }
                        }
                        "row" -> {
                            rowIndex = (Sax.attr(a, "r")?.toIntOrNull()?.minus(1)) ?: nextRow
                            nextRow = rowIndex + 1
                            nextCol = 0
                            rowCols.clear()
                            rowVals.clear()
                        }
                        "c" -> {
                            val ref = Sax.attr(a, "r")
                            col = ref?.let { r -> CellRef.parse(r)?.second } ?: nextCol
                            nextCol = col + 1
                            type = Sax.attr(a, "t")
                            style = Sax.attr(a, "s")?.toIntOrNull() ?: 0
                            value.setLength(0)
                            inline.setLength(0)
                        }
                        "v" -> inV = true
                        "is" -> inIs = true
                        "t" -> if (inIs) inT = true
                        "rPh" -> skip++
                        "mergeCell" -> Sax.attr(a, "ref")?.let { r -> CellRef.parseRange(r)?.let { m -> merges.add(m) } }
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (skip > 0) return
                    if (inV) value.append(ch, start, length)
                    if (inT) inline.append(ch, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    when (Sax.name(localName, qName)) {
                        "v" -> inV = false
                        "t" -> inT = false
                        "is" -> inIs = false
                        "rPh" -> skip = (skip - 1).coerceAtLeast(0)
                        "c" -> {
                            if (col < 0 || col >= MAX_COLS) return
                            val text = when (type) {
                                "s" -> value.toString().trim().toIntOrNull()?.let { i -> wb.shared.getOrNull(i) } ?: ""
                                "inlineStr" -> inline.toString()
                                "str" -> value.toString()
                                "b" -> if (value.toString().trim() == "1") "TRUE" else "FALSE"
                                "e" -> value.toString()
                                "d" -> value.toString().replace('T', ' ').removeSuffix("Z")
                                else -> if (value.isEmpty()) "" else formatNumber(value.toString(), wb.styles.getOrNull(style), wb.date1904)
                            }
                            if (text.isNotEmpty()) {
                                rowCols.add(col)
                                rowVals.add(text)
                                if (col > maxCol) maxCol = col
                                cells++
                                if (cells >= MAX_CELLS) {
                                    truncated = true
                                    finishRow()
                                    throw StopParsing()
                                }
                            }
                        }
                        "row" -> finishRow()
                    }
                }

                fun finishRow() {
                    if (rowCols.isEmpty() || rowIndex < 0) return
                    val order = rowCols.indices.sortedBy { rowCols[it] }
                    rows.add(SheetRow(rowIndex, IntArray(order.size) { rowCols[order[it]] }, Array(order.size) { rowVals[order[it]] }))
                    if (rowIndex > maxRow) maxRow = rowIndex
                    rowCols.clear()
                    rowVals.clear()
                }
            })
        }
        for (m in merges) {
            if (m.lastRow > maxRow) maxRow = minOf(m.lastRow, maxRow + 200)
            if (m.lastCol > maxCol) maxCol = minOf(m.lastCol, maxCol + 50)
        }
        rows.sortBy { it.index }
        return SheetData(rows, maxRow, maxCol, widths, hidden, merges, truncated, cells)
    }

    fun open(file: File): Pair<OoxmlPackage, Workbook> {
        val pkg = OoxmlPackage(file)
        return try {
            pkg to openWorkbook(pkg)
        } catch (e: Exception) {
            pkg.close()
            throw e
        }
    }
}
