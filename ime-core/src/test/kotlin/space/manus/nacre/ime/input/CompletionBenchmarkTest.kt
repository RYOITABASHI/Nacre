package space.manus.nacre.ime.input

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.zip.GZIPOutputStream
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

    private fun dictionary(assets: AssetOpener): NacreDictionary {
        val stores = HashMap<String, InMemoryStore>()
        return NacreDictionary(assets, { stores.getOrPut(it) { InMemoryStore() } }, null)
            .also { it.load() }
    }

    @Test
    fun phraseCompletionExtendsReadingInPredictionOnly() {
        val assets = FileAssetOpener(locateUpwards("ime-core/src/main/assets"))
        val text = """
            かすたむようだ	カスタム用だ・甲	1
            かすたむように	カスタム用に・乙	1000
        """.trimIndent()
        val fixture = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(text.toByteArray()) }
        }.toByteArray()
        val dict = dictionary(AssetOpener { name ->
            if (name == PhraseFrequencies.ASSET_PATH) fixture.inputStream() else assets.open(name)
        })
        val prefix = "かすたむよう"
        val surfaces = dict.predict(prefix).map { it.surface }
        val frequent = surfaces.indexOf("カスタム用に・乙")
        val rare = surfaces.indexOf("カスタム用だ・甲")
        assertTrue(frequent >= 0 && rare > frequent)
        assertTrue(dict.predict("かすたむように").none { it.surface == "カスタム用に・乙" })
        assertTrue(dict.convert(prefix).none { it.surface == "カスタム用に・乙" })
    }

    private data class Row(val prefix: String, val expected: List<String>)

    private fun measure(
        assets: AssetOpener,
        suites: Map<String, List<Row>>,
    ): Map<String, List<Int>> {
        val dict = dictionary(assets)
        return suites.mapValues { (_, rows) ->
            rows.map { row -> dict.predict(row.prefix).indexOfFirst { it.surface in row.expected } + 1 }
        }
    }

    private fun summary(ranks: List<Int>): String {
        fun pct(range: IntRange) = "%.1f%%".format(100.0 * ranks.count { it in range } / ranks.size)
        val mrr = ranks.sumOf { if (it > 0) 1.0 / it else 0.0 } / ranks.size
        return "n=${ranks.size} top1=${pct(1..1)} top3=${pct(1..3)} " +
            "hits=${ranks.count { it > 0 }} MRR=${"%.3f".format(mrr)}"
    }

    private fun reportTableHeap(table: File) {
        // Isolate retained table heap from dictionary loading and prediction caches.
        // GC-based readings are approximate, especially for tiny tables.
        val runtime = Runtime.getRuntime()
        fun usedHeap(): Long {
            runtime.gc()
            return runtime.totalMemory() - runtime.freeMemory()
        }
        val before = usedHeap()
        val parsed = table.inputStream().use { PhraseFrequencies.load(it) }
        check(parsed.size > 0) { "No valid phrase rows in $table" }
        val after = usedHeap()
        println("phrase table rows=${parsed.size} retained heap delta=${after - before} bytes")
    }

    @Test
    fun completionBenchmark() {
        val root = locateUpwards("ime-core/src/main/assets")
        val assets = FileAssetOpener(root)
        val tableOverride = System.getenv("NACRE_PHRASE_TABLE")?.let { File(it).absoluteFile }
        val table = tableOverride ?: File(root, PhraseFrequencies.ASSET_PATH)
        check(tableOverride == null || table.isFile) { "Missing phrase table: $table" }
        val suites = listOf("completions.tsv", "completions_heldout.tsv", "phrases_heldout.tsv")
            .associateWith { name ->
                locateUpwards("tools/benchmark/$name").readLines().mapNotNull { line ->
                    if (line.isBlank() || line.startsWith('#')) return@mapNotNull null
                    val parts = line.split('\t')
                    Row(parts[0], parts[1].split('|'))
                }
            }
        fun assertSentinels(ranks: Map<String, List<Int>>) {
            val rows = suites.getValue("completions.tsv")
            for (prefix in listOf("ありが", "ほんと")) {
                assertEquals(prefix, 1, ranks.getValue("completions.tsv")[rows.indexOfFirst { it.prefix == prefix }])
            }
        }

        val baseline = measure(AssetOpener { name ->
            if (name == PhraseFrequencies.ASSET_PATH) throw FileNotFoundException(name)
            assets.open(name)
        }, suites)
        for ((name, ranks) in baseline) println("$name baseline ${summary(ranks)}")
        if (!table.isFile) {
            println("Phrase table unavailable. Set NACRE_PHRASE_TABLE or install the asset for A/B.")
            assertSentinels(baseline)
            return
        }

        reportTableHeap(table)

        val withPhrases = measure(AssetOpener { name ->
            if (name == PhraseFrequencies.ASSET_PATH) table.inputStream() else assets.open(name)
        }, suites)
        for ((name, rows) in suites) {
            val oldRanks = baseline.getValue(name)
            val newRanks = withPhrases.getValue(name)
            println("$name with phrases ${summary(newRanks)}")
            for ((i, row) in rows.withIndex()) {
                if (name == "phrases_heldout.tsv" || oldRanks[i] != newRanks[i]) {
                    fun rank(value: Int) = if (value == 0) "miss" else value.toString()
                    println("${row.prefix}\t${row.expected.joinToString("|")}\t${rank(oldRanks[i])} -> ${rank(newRanks[i])}")
                }
            }
        }
        assertSentinels(baseline)
        assertSentinels(withPhrases)
    }
}
