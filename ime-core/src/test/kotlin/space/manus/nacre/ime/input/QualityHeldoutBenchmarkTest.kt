package space.manus.nacre.ime.input

import java.io.File
import java.util.Locale
import org.junit.Test

/** Fixed, sentence-level heldout for the plain JVM dictionary engine. */
class QualityHeldoutBenchmarkTest {
    private data class Row(
        val id: String,
        val category: String,
        val predictionSegment: Int,
        val readings: List<String>,
        val surfaces: List<String>,
    ) {
        val reading = readings.joinToString("")
        val surface = surfaces.joinToString("")
        val prefix = readings[predictionSegment].dropLast(1)
        val completion = surfaces[predictionSegment]
    }

    private val categories = listOf("basic", "homophone", "numeral", "proper", "colloquial", "long")

    private fun rows(root: File): List<Row> {
        val bench = root.resolve("tools/benchmark")
        val data = listOf("quality_authored.tsv", "quality_names.tsv").flatMap { name ->
            bench.resolve(name).readLines().mapIndexedNotNull { index, line ->
                if (line.isBlank() || line.startsWith('#')) return@mapIndexedNotNull null
                val location = "$name:${index + 1}"
                val fields = line.split('\t')
                require(fields.size == 5 && fields.none { it.isBlank() }) { "$location: expected five fields" }
                val (id, category, segment, reading, surface) = fields
                val readings = reading.split('|')
                val surfaces = surface.split('|')
                val target = segment.toInt() - 1
                require(category in categories && readings.size >= 2 && readings.size == surfaces.size &&
                    readings.all { it.matches(Regex("[ぁ-ゖー]+")) } &&
                    surfaces.all { it.isNotBlank() && it.none(Char::isWhitespace) } &&
                    target in readings.indices && readings[target].length >= 4
                ) { "$location: invalid category, segmentation, or prediction target" }
                Row(id, category, target, readings, surfaces)
            }
        }
        require(data.map { it.id }.toSet().size == data.size) { "Duplicate case ID" }
        require(data.map { it.reading }.toSet().size == data.size) { "Duplicate sentence reading" }
        require(data.map { it.prefix to it.completion }.toSet().size == data.size) { "Duplicate completion case" }
        require(data.map { it.category }.toSet() == categories.toSet()) { "Missing category" }
        val legacyReadings = listOf("sentences.tsv", "heldout.tsv", "context_sentences.tsv")
            .flatMap { name ->
                val readingColumn = if (name == "context_sentences.tsv") 1 else 0
                bench.resolve(name).readLines()
                    .filter { it.isNotBlank() && !it.startsWith('#') }
                    .map { it.split('\t')[readingColumn] }
            }.toSet()
        require(data.none { it.reading in legacyReadings }) { "Sentence reused from legacy benchmark" }
        val legacyCompletions = listOf("completions.tsv", "completions_heldout.tsv", "phrases_heldout.tsv")
            .flatMap { bench.resolve(it).readLines() }
            .filter { it.isNotBlank() && !it.startsWith('#') }
            .flatMap { line ->
                val fields = line.split('\t')
                fields[1].split('|').map { fields[0] to it }
            }.toSet()
        require(data.none { (it.prefix to it.completion) in legacyCompletions }) {
            "Completion reused from legacy benchmark"
        }
        return data
    }

    private fun report(task: String, data: List<Row>, ranks: List<Int>) {
        for (category in listOf("overall") + categories) {
            val group = ranks.filterIndexed { index, _ ->
                category == "overall" || data[index].category == category
            }
            val n = group.size
            val hits = group.count { it > 0 }
            val mrr = group.sumOf { if (it > 0) 1.0 / it else 0.0 } / n
            println(String.format(Locale.ROOT,
                "%s %s n=%d top1=%.1f%% top3=%.1f%% MRR=%.3f hits=%d/%d (%.1f%%)",
                task, category, n, 100.0 * group.count { it == 1 } / n,
                100.0 * group.count { it in 1..3 } / n, mrr, hits, n, 100.0 * hits / n))
        }
    }

    private fun rank(
        task: String,
        id: String,
        reading: String,
        expected: String,
        candidates: List<ConversionCandidate>,
    ): Int {
        val position = candidates.indexOfFirst { it.surface == expected } + 1
        println(listOf(task, id, reading, expected, position, candidates.size,
            candidates.take(3).joinToString(" / ") { it.surface }).joinToString("\t"))
        return position
    }

    private fun preservesBoundaries(candidate: ConversionCandidate?, gold: List<String>): Boolean {
        if (candidate == null || candidate.surface != gold.joinToString("") ||
            candidate.segments.joinToString("") != candidate.surface
        ) return false
        val cuts = candidate.segments.runningFold(0) { offset, segment -> offset + segment.length }.toSet()
        return gold.runningFold(0) { offset, segment -> offset + segment.length }.all { it in cuts }
    }

    private fun reportLongCheckpoints(dict: NacreDictionary, data: List<Row>) {
        var total = 0
        var correct = 0
        var preserved = 0
        var continuous = 0
        for (row in data) {
            var allPreserved = true
            for (count in 2..row.readings.size) {
                val gold = row.surfaces.take(count)
                val reading = row.readings.take(count).joinToString("")
                val first = dict.convert(reading).firstOrNull()
                val surfaceMatches = first?.surface == gold.joinToString("")
                val boundariesMatch = preservesBoundaries(first, gold)
                total++
                if (surfaceMatches) correct++
                if (boundariesMatch) preserved++
                allPreserved = allPreserved && boundariesMatch
                println(listOf("checkpoint", row.id, count, reading, gold.joinToString("|"),
                    surfaceMatches, boundariesMatch, first?.segments.orEmpty().joinToString("|"),
                    first?.surface.orEmpty()).joinToString("\t"))
            }
            if (allPreserved) continuous++
        }
        println("long checkpoints correctSurface=$correct/$total preservedBoundaries=$preserved/$total " +
            "allCheckpointsPreserved=$continuous/${data.size}")
    }

    @Test
    fun qualityHeldout() {
        val root = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { it.resolve("tools/benchmark/quality_authored.tsv").isFile }
        val data = rows(root)
        val assets = root.resolve("ime-core/src/main/assets")
        val emptyStore = object : DictionaryKeyValueStore {
            override fun getString(key: String): String? = null
            override fun putString(key: String, value: String) = Unit
            override fun getInt(key: String, defaultValue: Int) = defaultValue
            override fun putInt(key: String, value: Int) = Unit
            override fun getBoolean(key: String, defaultValue: Boolean) = defaultValue
        }
        check(assets.resolve(PhraseFrequencies.ASSET_PATH).isFile) { "Missing bundled phrase table" }
        val dictionary = NacreDictionary(AssetOpener { assets.resolve(it).inputStream() }, { emptyStore }, null)
        dictionary.load()
        check(dictionary.entryCount > 0) { "Dictionary is empty" }

        println("task\tid\treading\texpected\trank (0=miss)\treturned\ttop3")
        val conversion = data.map { row ->
            rank("convert", row.id, row.reading, row.surface, dictionary.convert(row.reading))
        }
        val prediction = data.map { row ->
            rank("predict", row.id, row.prefix, row.completion, dictionary.predict(row.prefix))
        }
        report("convert", data, conversion)
        report("predict", data, prediction)
        println("task\tid\tbunsetsu_count\treading\texpected_segments\ttop1_surface_match\tboundaries_preserved\ttop1_segments\ttop1_surface")
        reportLongCheckpoints(dictionary, data.filter { it.category == "long" })
    }
}
