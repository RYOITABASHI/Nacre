package space.manus.nacre.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Gates for the issue #98 saved-voice-model list/delete.
 *
 * The acceptance bar is structural: the scan is a whitelist of known
 * voice-model entry names, so conversion models (KenLM / zenz) can
 * never be listed — and therefore never deleted — through this path,
 * even if a caller asks for them by name.
 */
class SavedVoiceModelTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun write(file: File, size: Int): File {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(size))
        return file
    }

    private fun modelsDir(name: String = "models"): File = tmp.newFolder(name)

    @Test
    fun `scan lists voice models with recursive sizes and skips everything else`() {
        val dir = modelsDir()
        // Voice models: an ASR directory (size is the recursive total),
        // the VAD, and the refinement LLM.
        write(File(dir, "${ModelDownloader.SENSEVOICE_DIR}/model.int8.onnx"), 100)
        write(File(dir, "${ModelDownloader.SENSEVOICE_DIR}/tokens.txt"), 10)
        write(File(dir, ModelDownloader.VAD_V6_FILENAME), 50)
        write(File(dir, ModelDownloader.QWEN_LLM_FILENAME), 200)
        // Never listable: conversion models, the retired Gemma file,
        // partial downloads, and unknown files.
        write(File(dir, ModelDownloader.KENLM_FILENAME), 999)
        write(File(dir, ModelDownloader.COMPACT_KENLM_FILENAME), 888)
        write(File(dir, ModelDownloader.ZENZ_FILENAME), 777)
        write(File(dir, ModelDownloader.LLM_FILENAME), 666)
        write(File(dir, "${ModelDownloader.QWEN_LLM_FILENAME}.tmp"), 555)
        write(File(dir, "random.bin"), 444)

        val found = ModelDownloader.scanVoiceModels(listOf(dir))

        assertEquals(listOf("sensevoice", "vad_v6", "llm_qwen"), found.map { it.id })
        assertEquals(110L, found[0].sizeBytes)
        assertEquals(50L, found[1].sizeBytes)
        assertEquals(200L, found[2].sizeBytes)
    }

    @Test
    fun `scan skips empty dirs and zero length files`() {
        val dir = modelsDir()
        File(dir, ModelDownloader.REAZONSPEECH_DIR).mkdirs()
        File(dir, ModelDownloader.VAD_FILENAME).writeBytes(ByteArray(0))

        assertTrue(ModelDownloader.scanVoiceModels(listOf(dir)).isEmpty())
    }

    @Test
    fun `scan merges copies of the same model across roots`() {
        val internal = modelsDir("internal")
        val external = modelsDir("external")
        write(File(internal, ModelDownloader.QWEN3_LLM_FILENAME), 300)
        write(File(external, ModelDownloader.QWEN3_LLM_FILENAME), 120)
        write(File(external, ModelDownloader.VAD_FILENAME), 40)

        val found = ModelDownloader.scanVoiceModels(listOf(internal, external))

        assertEquals(listOf("vad", "llm_qwen3"), found.map { it.id })
        val qwen3 = found.first { it.id == "llm_qwen3" }
        assertEquals(420L, qwen3.sizeBytes)
        assertEquals(2, qwen3.targets.size)
    }

    @Test
    fun `delete removes only the chosen voice model, recursively`() {
        val dir = modelsDir()
        val senseVoiceModel = write(File(dir, "${ModelDownloader.SENSEVOICE_DIR}/model.int8.onnx"), 100)
        val qwen = write(File(dir, ModelDownloader.QWEN_LLM_FILENAME), 200)
        val kenlm = write(File(dir, ModelDownloader.KENLM_FILENAME), 999)
        val zenz = write(File(dir, ModelDownloader.ZENZ_FILENAME), 777)

        assertTrue(ModelDownloader.deleteVoiceModel(listOf(dir), "llm_qwen"))
        assertFalse(qwen.exists())
        assertTrue(senseVoiceModel.exists())
        assertTrue(kenlm.exists())
        assertTrue(zenz.exists())

        assertTrue(ModelDownloader.deleteVoiceModel(listOf(dir), "sensevoice"))
        assertFalse(File(dir, ModelDownloader.SENSEVOICE_DIR).exists())
        assertTrue(kenlm.exists())
        assertTrue(zenz.exists())
        assertTrue(ModelDownloader.scanVoiceModels(listOf(dir)).isEmpty())
    }

    @Test
    fun `delete cannot remove a conversion model even when asked by name`() {
        val dir = modelsDir()
        val kenlm = write(File(dir, ModelDownloader.KENLM_FILENAME), 999)
        val zenz = write(File(dir, ModelDownloader.ZENZ_FILENAME), 777)

        // "kenlm" / "zenz" are not whitelist ids, so nothing is deleted;
        // the call still reports success because no such voice model
        // remains (it never existed as one).
        assertTrue(ModelDownloader.deleteVoiceModel(listOf(dir), "kenlm"))
        assertTrue(ModelDownloader.deleteVoiceModel(listOf(dir), "zenz"))
        assertTrue(kenlm.exists())
        assertTrue(zenz.exists())
    }

    @Test
    fun `delete of an absent model is a no-op success`() {
        val dir = modelsDir()
        assertTrue(ModelDownloader.deleteVoiceModel(listOf(dir), "parakeet"))
    }
}
