package my.fenix.docreader.domain

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** The text encodings the reader offers. GB18030 is a superset of GBK and GB2312. */
enum class TextEncoding(val label: String, val charsetName: String) {
    UTF8("UTF-8", "UTF-8"),
    GBK("GBK（简体）", "GB18030"),
    BIG5("Big5（繁体）", "Big5"),
    UTF16LE("UTF-16 LE", "UTF-16LE"),
    UTF16BE("UTF-16 BE", "UTF-16BE"),
    LATIN1("ISO-8859-1", "ISO-8859-1"),
    ;

    val charset: Charset get() = Charset.forName(charsetName)
}

enum class Bom(val bytes: ByteArray) {
    NONE(ByteArray(0)),
    UTF8(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())),
    UTF16LE(byteArrayOf(0xFF.toByte(), 0xFE.toByte())),
    UTF16BE(byteArrayOf(0xFE.toByte(), 0xFF.toByte())),
}

data class Detection(val encoding: TextEncoding, val bom: Bom, val confident: Boolean)

object EncodingDetector {
    /** How much of the file is sampled. Enough for a few thousand Chinese characters. */
    const val SAMPLE_BYTES = 256 * 1024

    fun bomOf(bytes: ByteArray): Bom = when {
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> Bom.UTF8
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Bom.UTF16LE
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Bom.UTF16BE
        else -> Bom.NONE
    }

    fun detect(sample: ByteArray, truncated: Boolean = false): Detection {
        when (bomOf(sample)) {
            Bom.UTF8 -> return Detection(TextEncoding.UTF8, Bom.UTF8, true)
            Bom.UTF16LE -> return Detection(TextEncoding.UTF16LE, Bom.UTF16LE, true)
            Bom.UTF16BE -> return Detection(TextEncoding.UTF16BE, Bom.UTF16BE, true)
            Bom.NONE -> Unit
        }
        utf16WithoutBom(sample)?.let { return Detection(it, Bom.NONE, false) }
        if (sample.all { it >= 0 }) return Detection(TextEncoding.UTF8, Bom.NONE, true)
        if (isValidUtf8(sample, allowTruncatedEnd = truncated)) return Detection(TextEncoding.UTF8, Bom.NONE, true)

        val gbErrors = decodeErrors(sample, TextEncoding.GBK, truncated)
        val big5Errors = decodeErrors(sample, TextEncoding.BIG5, truncated)
        if (gbErrors > 0 && big5Errors > 0) {
            // Neither decodes cleanly: pick the one with fewer errors, falling back to GBK.
            return Detection(if (big5Errors < gbErrors) TextEncoding.BIG5 else TextEncoding.GBK, Bom.NONE, false)
        }
        if (gbErrors == 0 && big5Errors > 0) return Detection(TextEncoding.GBK, Bom.NONE, true)
        if (big5Errors == 0 && gbErrors > 0) return Detection(TextEncoding.BIG5, Bom.NONE, true)

        // Both decode. Score each reading by how much it looks like common Chinese text.
        val gbText = String(sample, TextEncoding.GBK.charset)
        val big5Text = String(sample, TextEncoding.BIG5.charset)
        val gbScore = ChineseScore.score(gbText)
        val big5Score = ChineseScore.score(big5Text)
        return if (big5Score > gbScore) {
            Detection(TextEncoding.BIG5, Bom.NONE, big5Score > gbScore * 2)
        } else {
            Detection(TextEncoding.GBK, Bom.NONE, gbScore > big5Score * 2)
        }
    }

    /** Text without a BOM that has NULs in every other byte is UTF-16. */
    private fun utf16WithoutBom(sample: ByteArray): TextEncoding? {
        val n = minOf(sample.size, 4096) and 1.inv()
        if (n < 8) return null
        var evenZeros = 0
        var oddZeros = 0
        for (i in 0 until n) {
            if (sample[i].toInt() == 0) {
                if (i % 2 == 0) evenZeros++ else oddZeros++
            }
        }
        val half = n / 2
        return when {
            oddZeros > half * 0.3 && evenZeros < half * 0.05 -> TextEncoding.UTF16LE
            evenZeros > half * 0.3 && oddZeros < half * 0.05 -> TextEncoding.UTF16BE
            else -> null
        }
    }

    fun isValidUtf8(bytes: ByteArray, allowTruncatedEnd: Boolean): Boolean {
        var i = 0
        val n = bytes.size
        while (i < n) {
            val b = bytes[i].toInt() and 0xFF
            val need = when {
                b < 0x80 -> 0
                b in 0xC2..0xDF -> 1
                b in 0xE0..0xEF -> 2
                b in 0xF0..0xF4 -> 3
                else -> return false
            }
            if (i + need >= n && need > 0) {
                // A multi-byte sequence cut at the end of a sample.
                if (!allowTruncatedEnd) return false
                for (k in i + 1 until n) if ((bytes[k].toInt() and 0xC0) != 0x80) return false
                return true
            }
            for (k in 1..need) {
                if ((bytes[i + k].toInt() and 0xC0) != 0x80) return false
            }
            if (need == 2) {
                val b1 = bytes[i + 1].toInt() and 0xFF
                if (b == 0xE0 && b1 < 0xA0) return false
                if (b == 0xED && b1 >= 0xA0) return false
            }
            if (need == 3) {
                val b1 = bytes[i + 1].toInt() and 0xFF
                if (b == 0xF0 && b1 < 0x90) return false
                if (b == 0xF4 && b1 >= 0x90) return false
            }
            i += need + 1
        }
        return true
    }

    private fun decodeErrors(sample: ByteArray, encoding: TextEncoding, truncated: Boolean): Int {
        val decoder = encoding.charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val input = ByteBuffer.wrap(sample)
        val out = CharBuffer.allocate(1024)
        var errors = 0
        while (true) {
            val result = decoder.decode(input, out, true)
            if (result.isError) {
                // A cut multi-byte character at the very end of a sample is not an error.
                if (truncated && input.remaining() <= 2) break
                errors++
                input.position(input.position() + result.length())
                if (errors > 1000) break
                continue
            }
            if (result.isOverflow) {
                out.clear()
                continue
            }
            break
        }
        // Private use area characters are what GB18030 maps garbage to; count them too.
        return errors
    }
}

/**
 * Scores how much a string reads like real Chinese. Common characters count positively, the
 * rare ones that mis-decoding produces count against. Simplified-only and traditional-only
 * high-frequency characters help separate GBK from Big5 when both decode cleanly.
 */
object ChineseScore {
    private const val COMMON =
        "的一是不了在人有我他这个们中来上大为和国地到以说时要就出会可也你对生能而子那得于着下自之年过发后作里用道行所然家种事成方多经么去法学如都同现当没动面起看定天分还进好小部其些主样理心她本前开但因只从想实日军者意无力它与长把机十民第公此已工使情明性知全三又关点正业外将两高间由问很最重并物手应战向头文体政美相见被利什二等产或新己制身果加西斯月话合回特代内信表化老给世位次度门任常先海通教儿原东声提立及比员解水名真论处走义各入几口认条平系气题活尔更别打女变四神总何电数安少报才结反受目太量再感建务做接必场件计管期市直德资命山金指克许统区保至队形社便空决治展马科司五基眼书非则听白却界达光放强即像难且权思王象完设式色路记南品住告类求据程北边死张该交规万取拉格望觉术领共确传师观清今切院让识候带导争运笑飞风步改收根干造言联持组每济车亲极林服快办议往元英士证近失转夫令准布始怎呢存未远叫台单影具罗字爱击流备兵连调深商算质团集百需价花党华城石级整府离况亚请技际约示复病息究线似官火断精满支视消越器容照须九增研写称企八功吗包片史委乎查轻易早曾除农找装广显吧阿李标谈吃图念六引历首医局突专费号尽另周较注语仅考落青随选列武红响虽推势参希古众构房半节土投某案黑维革划敌致陈律足态护七兴派孩验责营星够章音跟志底站严巴例防族供效续施留讲型料终答紧黄绝奇察母京段依批群项故按河米围江织害斗双境客纪采举杀攻父苏密低朝友诉止细愿千值仍男钱破网热助倒育属坐帝限船脸职速刻乐否刚威毛状率甚独球般普怕弹校苦创假久错承印晚兰试股拿脑预谁益阳若哪微尼继送急血惊伤素药适波夜省初喜卫源食险待述陆习置居劳财环排福纳欢雷警获模充负云停木游龙树疑层冷洲冲射略范竟句室异激汉村哈策演简卡罪判担州静退既衣您宗积余痛检差富灵协角占配征修皮挥胜降阶审沉坚善妈刘读啊超免压银买皇养伊怀执副乱抗犯追帮宣佛岁航优怪香著田铁控税左右份穿艺背阵草脚概恶块顿敢守酒岛托央户烈洋哥索胡款靠评版宝座释景顾弟登货互付伯慢欧换闻危忙核暗姐介坏讨丽良序升监临亮露永呼味野架域沙掉括舰鱼杂误湖钟奥"
    private const val TRAD_ONLY = "們這個來為國說時會對發經過後動麼學現當沒長開門問間關體點機實與從還進種裡樣頭聽見話讓幾邊東車書無覺應總電結條變業員義親請邊歡寫雙區據當數燈議專將導師專號務醫線變愛殺語調離際藝聲難辦輕給統鐵記營態護紀計團係陽隊價網號說戰處術風顯傳證歷該帶標認樂達續陳術爾漢區農衛買濟島處聯"

    private val common: Set<Char> = (COMMON + TRAD_ONLY).toSet()
    private val traditional: Set<Char> = TRAD_ONLY.toSet()

    fun score(text: String): Double {
        var good = 0.0
        var bad = 0.0
        var han = 0
        for (c in text) {
            when {
                c in common -> good += if (c in traditional) 1.2 else 1.0
                c in '\uE000'..'\uF8FF' -> bad += 3.0
                c == '\uFFFD' -> bad += 3.0
                Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN -> han++
                // Odd symbols and half-width katakana are typical of the wrong decoder.
                c in '\uFF61'..'\uFF9F' || c in '\u2500'..'\u25FF' -> bad += 0.5
            }
        }
        return good - bad + han * 0.05
    }
}

data class DecodedText(val text: String, val detection: Detection, val lineEnding: String)

data class EncodeResult(val bytes: ByteArray?, val firstUnmappable: Int)

object TextCodec {
    fun decode(bytes: ByteArray, encoding: TextEncoding?, bom: Bom? = null): DecodedText {
        val detection = if (encoding == null) {
            val sample = if (bytes.size > EncodingDetector.SAMPLE_BYTES) bytes.copyOf(EncodingDetector.SAMPLE_BYTES) else bytes
            EncodingDetector.detect(sample, truncated = bytes.size > EncodingDetector.SAMPLE_BYTES)
        } else {
            val found = EncodingDetector.bomOf(bytes)
            val matching = when (encoding) {
                TextEncoding.UTF8 -> if (found == Bom.UTF8) Bom.UTF8 else Bom.NONE
                TextEncoding.UTF16LE -> if (found == Bom.UTF16LE) Bom.UTF16LE else Bom.NONE
                TextEncoding.UTF16BE -> if (found == Bom.UTF16BE) Bom.UTF16BE else Bom.NONE
                else -> Bom.NONE
            }
            Detection(encoding, bom ?: matching, true)
        }
        val skip = detection.bom.bytes.size
        val raw = String(bytes, skip, bytes.size - skip, detection.encoding.charset)
        val ending = lineEndingOf(raw)
        val normalized = if (ending == "\n") raw else raw.replace("\r\n", "\n").replace('\r', '\n')
        return DecodedText(normalized, detection, ending)
    }

    fun lineEndingOf(text: String): String {
        var crlf = 0
        var lf = 0
        var cr = 0
        var i = 0
        val n = minOf(text.length, 200_000)
        while (i < n) {
            val c = text[i]
            if (c == '\r') {
                if (i + 1 < text.length && text[i + 1] == '\n') {
                    crlf++
                    i++
                } else {
                    cr++
                }
            } else if (c == '\n') {
                lf++
            }
            i++
        }
        return when {
            crlf >= lf && crlf >= cr && crlf > 0 -> "\r\n"
            cr > lf && cr > crlf -> "\r"
            else -> "\n"
        }
    }

    /** Encodes for saving. Returns null bytes and the first index that cannot be written in [encoding]. */
    fun encode(text: String, encoding: TextEncoding, bom: Bom, lineEnding: String): EncodeResult {
        val withEndings = if (lineEnding == "\n") text else text.replace("\n", lineEnding)
        val encoder = encoding.charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val body = try {
            encoder.encode(CharBuffer.wrap(withEndings))
        } catch (_: CharacterCodingException) {
            return EncodeResult(null, firstUnmappable(text, encoding))
        }
        val bytes = ByteArray(bom.bytes.size + body.remaining())
        System.arraycopy(bom.bytes, 0, bytes, 0, bom.bytes.size)
        body.get(bytes, bom.bytes.size, body.remaining())
        return EncodeResult(bytes, -1)
    }

    fun firstUnmappable(text: String, encoding: TextEncoding): Int {
        val encoder = encoding.charset.newEncoder()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val s = String(Character.toChars(cp))
            if (!encoder.canEncode(s)) return i
            i += Character.charCount(cp)
        }
        return -1
    }
}
