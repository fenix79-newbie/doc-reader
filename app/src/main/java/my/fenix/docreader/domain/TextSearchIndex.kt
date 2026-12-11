package my.fenix.docreader.domain

/** Case-insensitive match positions of a query in a text, for the plain-text viewer. */
class TextSearchIndex(val positions: IntArray) {
    val count: Int get() = positions.size

    /** Matches whose start lies in [from, to). */
    fun inRange(from: Int, to: Int): List<Int> {
        var i = java.util.Arrays.binarySearch(positions, from)
        if (i < 0) i = -i - 1
        val out = ArrayList<Int>()
        while (i < positions.size && positions[i] < to) {
            out.add(positions[i])
            i++
        }
        return out
    }

    companion object {
        const val MAX_MATCHES = 20_000

        fun build(text: String, query: String): TextSearchIndex {
            if (query.isEmpty()) return TextSearchIndex(IntArray(0))
            val out = ArrayList<Int>()
            var i = 0
            while (i <= text.length - query.length && out.size < MAX_MATCHES) {
                if (text.regionMatches(i, query, 0, query.length, ignoreCase = true)) {
                    out.add(i)
                    i += query.length
                } else {
                    i++
                }
            }
            return TextSearchIndex(out.toIntArray())
        }
    }
}
