package space.manus.nacre.ime.input

import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Completion benchmark with empty learning and no KenLM. */
class CompletionBenchmarkTest {
    private class FileAssetOpener(private val root: File) : AssetOpener {
        override fun open(name: String): InputStream = FileInputStream(File(root, name))
    }

    private class InMemoryStore : DictionaryKeyValueStore {
        private val strings = HashMap<String, String>()
        private val ints = HashMap<String, Int>()
        private val bools = HashMap<String, Boolean>()
        override fun getString(key: String): String? = strings[key]
        override fun putString(key: String, value: String) { strings[key] = value }
        override fun getInt(key: String, defaultValue: Int): Int = ints[key] ?: defaultValue
        override fun putInt(key: String, value: Int) { ints[key] = value }
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = bools[key] ?: defaultValue
    }

    private fun locateUpwards(relPath: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relPath).takeIf { it.exists() }?.let { return it }
            dir = dir.parentFile
        }
        error("Could not locate $relPath")
    }

    @Test
    fun completionBenchmark() {
        val assets = locateUpwards("ime-core/src/main/assets")
        val stores = HashMap<String, InMemoryStore>()
        val dict = NacreDictionary(
            FileAssetOpener(assets),
            { stores.getOrPut(it) { InMemoryStore() } },
            null,
        )
        dict.load()

        assertEquals("ありがとう", dict.predict("ありが").first().surface)
        assertEquals("本当", dict.predict("ほんと").first().surface)

        val report = buildString {
            for (name in listOf("completions.tsv", "completions_heldout.tsv")) {
                val rows = locateUpwards("tools/benchmark/$name").readLines()
                    .filter { it.isNotBlank() && !it.startsWith('#') }
                var top1 = 0
                var top3 = 0
                var reciprocalRankSum = 0.0
                for (row in rows) {
                    val parts = row.split('\t')
                    val accepted = parts[1].split('|')
                    val rank = dict.predict(parts[0]).indexOfFirst { it.surface in accepted }
                    if (rank == 0) top1++
                    if (rank in 0..2) top3++
                    if (rank >= 0) reciprocalRankSum += 1.0 / (rank + 1)
                }
                fun pct(value: Int) = "%.1f%%".format(100.0 * value / rows.size)
                appendLine(
                    "$name n=${rows.size} top1=${pct(top1)} top3=${pct(top3)} " +
                        "MRR=${"%.3f".format(reciprocalRankSum / rows.size)}"
                )
            }
        }
        assertTrue(report.isNotBlank())
        println(report)
    }
}
