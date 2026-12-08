package space.manus.nacre.ime.input

import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/** Reading-sorted bunsetsu counts. Text and row offsets are packed without per-row objects. */
internal class PhraseFrequencies private constructor(
    private val text: String,
    private val offsets: IntArray,
    private val counts: IntArray,
) {
    val size: Int get() = counts.size

    fun reading(row: Int): String = text.substring(offsets[2 * row], offsets[2 * row + 1])

    fun surface(row: Int): String = text.substring(offsets[2 * row + 1], offsets[2 * row + 2])

    fun forEachExtension(prefix: String, maxExtra: Int, visit: (row: Int, extra: Int, count: Int) -> Unit) {
        var low = 0
        var high = size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (comparePrefix(mid, prefix) < 0) low = mid + 1 else high = mid
        }
        for (row in low until size) {
            if (comparePrefix(row, prefix) != 0) break
            val extra = offsets[2 * row + 1] - offsets[2 * row] - prefix.length
            if (extra in 1..maxExtra) visit(row, extra, counts[row])
        }
    }

    private fun comparePrefix(row: Int, prefix: String): Int {
        val start = offsets[2 * row]
        val length = offsets[2 * row + 1] - start
        for (i in 0 until minOf(length, prefix.length)) {
            val difference = text[start + i] - prefix[i]
            if (difference != 0) return difference
        }
        return minOf(0, length - prefix.length)
    }

    companion object {
        const val ASSET_PATH = "dict/phrase_frequencies.tsv.gz"

        fun load(input: InputStream): PhraseFrequencies {
            val text = StringBuilder()
            var offsets = IntArray(513)
            var counts = IntArray(256)
            var size = 0
            var previousReading = ""
            GZIPInputStream(input).bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (line.isBlank() || line.startsWith('#')) continue
                    val fields = line.split('\t', limit = 3)
                    if (fields.size != 3) continue
                    val (reading, surface, rawCount) = fields
                    val count = rawCount.toLongOrNull() ?: continue
                    if (reading.isEmpty() || surface.isEmpty() || count <= 0) continue
                    if (reading < previousReading) throw IOException("Phrase frequencies must be sorted by reading")
                    previousReading = reading
                    if (size == counts.size) {
                        counts = counts.copyOf(size * 2)
                        offsets = offsets.copyOf(counts.size * 2 + 1)
                    }
                    text.append(reading)
                    offsets[2 * size + 1] = text.length
                    text.append(surface)
                    offsets[2 * size + 2] = text.length
                    counts[size++] = count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                }
            }
            return PhraseFrequencies(text.toString(), offsets.copyOf(2 * size + 1), counts.copyOf(size))
        }
    }
}
