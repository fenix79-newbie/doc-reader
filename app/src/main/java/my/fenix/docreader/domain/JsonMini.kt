package my.fenix.docreader.domain

/** A small JSON reader/writer so screening tests do not depend on Android's org.json stubs. */
object JsonMini {
    fun parseObject(text: String): Map<String, Any?>? {
        val value = parse(text) ?: return null
        @Suppress("UNCHECKED_CAST")
        return value as? Map<String, Any?>
    }

    fun parse(text: String): Any? {
        return try {
            val parser = Parser(text.trim())
            val value = parser.parseValue()
            parser.skip()
            if (!parser.eof()) null else value
        } catch (_: Exception) {
            null
        }
    }

    fun str(map: Map<String, Any?>, key: String): String? {
        val value = map[key] ?: return null
        val text = value as? String ?: return null
        return text.takeIf { it.isNotBlank() }
    }

    fun bool(map: Map<String, Any?>, key: String): Boolean = when (val value = map[key]) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        is String -> value.equals("true", ignoreCase = true) || value == "1"
        else -> false
    }

    fun int(map: Map<String, Any?>, key: String): Int? = when (val value = map[key]) {
        is Number -> value.toInt()
        is String -> value.trim().toIntOrNull()
        else -> null
    }

    fun long(map: Map<String, Any?>, key: String): Long? = when (val value = map[key]) {
        is Number -> value.toLong()
        is String -> value.trim().toLongOrNull()
        else -> null
    }

    @Suppress("UNCHECKED_CAST")
    fun obj(map: Map<String, Any?>, key: String): Map<String, Any?>? = map[key] as? Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    fun array(map: Map<String, Any?>, key: String): List<Any?>? = map[key] as? List<Any?>

    fun encode(value: Any?): String = when (value) {
        null -> "null"
        is Boolean -> if (value) "true" else "false"
        is Int, is Long -> value.toString()
        is Double -> if (value % 1.0 == 0.0 && value.isFinite()) value.toLong().toString() else value.toString()
        is Float -> encode(value.toDouble())
        is Number -> value.toString()
        is String -> "\"" + escape(value) + "\""
        is Map<*, *> -> value.entries.joinToString(prefix = "{", postfix = "}") { (key, item) ->
            encode(key.toString()) + ":" + encode(item)
        }
        is Iterable<*> -> value.joinToString(prefix = "[", postfix = "]") { encode(it) }
        else -> encode(value.toString())
    }

    private fun escape(value: String): String = buildString {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private class Parser(private val text: String) {
        private var index = 0

        fun eof(): Boolean = index >= text.length

        fun skip() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        fun parseValue(): Any? {
            skip()
            if (index >= text.length) error("eof")
            return when (val ch = text[index]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> error("bad $ch")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = linkedMapOf<String, Any?>()
            skip()
            if (peek('}')) {
                index++
                return map
            }
            while (index < text.length) {
                skip()
                val key = parseString()
                skip()
                expect(':')
                val value = parseValue()
                map[key] = value
                skip()
                when {
                    peek(',') -> index++
                    peek('}') -> {
                        index++
                        return map
                    }
                    else -> error("object")
                }
            }
            error("object eof")
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = mutableListOf<Any?>()
            skip()
            if (peek(']')) {
                index++
                return list
            }
            while (index < text.length) {
                list.add(parseValue())
                skip()
                when {
                    peek(',') -> index++
                    peek(']') -> {
                        index++
                        return list
                    }
                    else -> error("array")
                }
            }
            error("array eof")
        }

        private fun parseString(): String {
            expect('"')
            val out = StringBuilder()
            while (index < text.length) {
                val ch = text[index++]
                when (ch) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (index >= text.length) error("escape")
                        when (val esc = text[index++]) {
                            '"', '\\', '/' -> out.append(esc)
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (index + 4 > text.length) error("unicode")
                                val hex = text.substring(index, index + 4)
                                out.append(hex.toInt(16).toChar())
                                index += 4
                            }
                            else -> error("escape $esc")
                        }
                    }
                    else -> out.append(ch)
                }
            }
            error("string eof")
        }

        private fun parseNumber(): Number {
            val start = index
            if (peek('-')) index++
            while (index < text.length && text[index].isDigit()) index++
            var float = false
            if (peek('.')) {
                float = true
                index++
                while (index < text.length && text[index].isDigit()) index++
            }
            if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
                float = true
                index++
                if (peek('+') || peek('-')) index++
                while (index < text.length && text[index].isDigit()) index++
            }
            val raw = text.substring(start, index)
            if (!float) {
                val asLong = raw.toLong()
                if (asLong in Int.MIN_VALUE..Int.MAX_VALUE) return asLong.toInt()
                return asLong
            }
            return raw.toDouble()
        }

        private fun literal(token: String, value: Any?): Any? {
            if (!text.startsWith(token, index)) error(token)
            index += token.length
            return value
        }

        private fun expect(ch: Char) {
            if (index >= text.length || text[index] != ch) error("expected $ch")
            index++
        }

        private fun peek(ch: Char): Boolean = index < text.length && text[index] == ch
    }
}
