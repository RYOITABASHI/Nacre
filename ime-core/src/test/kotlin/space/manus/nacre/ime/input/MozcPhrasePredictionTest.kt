package space.manus.nacre.ime.input

import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MozcPhrasePredictionTest {
    private val kana = "かめら"
    private val mozc = listOf(
        ConversionCandidate("カメラ", "kamera"),
        ConversionCandidate("写真機", "kamera"),
        ConversionCandidate("📷", "kamera"),
    )

    private fun dictionary(vararg phrases: Pair<String, Int>): NacreDictionary {
        val table = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { gzip ->
                phrases.forEachIndexed { index, (surface, count) ->
                    gzip.write("$kana${'あ' + index}\t$surface\t$count\n".toByteArray())
                }
            }
        }.toByteArray()
        val assets = AssetOpener { name ->
            when (name) {
                PhraseFrequencies.ASSET_PATH ->
                    if (phrases.isEmpty()) throw FileNotFoundException(name) else table.inputStream()
                "dict/loanwords_en.tsv" -> "$kana\tcamera\n".byteInputStream()
                else -> throw FileNotFoundException(name)
            }
        }
        val store = object : DictionaryKeyValueStore {
            override fun getString(key: String): String? = null
            override fun putString(key: String, value: String) = Unit
            override fun getInt(key: String, defaultValue: Int): Int = defaultValue
            override fun putInt(key: String, value: Int) = Unit
            override fun getBoolean(key: String, defaultValue: Boolean): Boolean = defaultValue
        }
        return NacreDictionary(assets, { store }, null).also { it.load() }
    }

    private fun NacreDictionary.predictWithMozc() =
        predictInternal(kana, "kamera") { mozc }

    @Test
    fun insertsTwoCheapestPhrasesAfterMozcLeaderAndAppendsTheRestInPriceOrder() {
        val dict = dictionary("末尾二" to 1, "上位二" to 100, "末尾一" to 10, "上位一" to 1000)
        assertEquals(
            listOf("カメラ", "上位一", "上位二", "camera", "写真機", "📷", "末尾一", "末尾二"),
            dict.predictWithMozc().map { it.surface },
        )
    }

    @Test
    fun preservesHistoryAndDropsPhrasesDuplicatingHistoryMozcOrEnglish() {
        val dict = dictionary("履歴" to 1000, "写真機" to 900, "camera" to 800, "文節" to 100, "文節" to 10)
        dict.recordSelection(ConversionCandidate("履歴", kana))
        assertEquals(
            listOf("履歴", "カメラ", "文節", "写真機", "📷", "camera"),
            dict.predictWithMozc().map { it.surface },
        )
    }

    @Test
    fun usesFirstSurvivingMozcCandidateWhenHistoryContainsTheLeader() {
        val dict = dictionary("文節" to 100)
        dict.recordSelection(ConversionCandidate("カメラ", kana))
        assertEquals(
            listOf("カメラ", "camera", "写真機", "文節", "📷"),
            dict.predictWithMozc().map { it.surface },
        )
    }

    @Test
    fun keepsExistingCandidatesAndReadingNormalizationWhenThereAreNoPhrases() {
        assertEquals(
            listOf(
                mozc[0].copy(reading = kana),
                ConversionCandidate("camera", kana, 2300),
                mozc[1].copy(reading = kana),
                mozc[2].copy(reading = kana),
            ),
            dictionary().predictWithMozc(),
        )
    }

    @Test
    fun emptyMozcResultUsesKotlinPrediction() {
        val dict = dictionary("文節" to 100)
        val fallback = dict.predict(kana, "kamera")
        assertTrue(fallback.any { it.surface == "文節" })
        assertEquals(fallback, dict.predictInternal(kana, "kamera") { emptyList() })
    }
}
