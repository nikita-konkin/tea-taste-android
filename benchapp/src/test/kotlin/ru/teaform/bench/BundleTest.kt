package ru.teaform.bench

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BundleTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `The bundle keeps notes in recording order`() {
        val root = fixture(folder.newFolder())
        val bundle = BenchBundle.read(root)
        assertEquals(listOf("part-7" to 0, "part-3" to null, "part-5" to 1),
            bundle.tastings.single().notes.map { it.id to it.number })
    }

    @Test
    fun `Sherpa options use the bundle values`() {
        val bundle = BenchBundle.read(fixture(folder.newFolder()))
        val recognizer = bundle.speech.recognizer
        assertEquals(64 to 3, recognizer.featConfig.featureDim to recognizer.modelConfig.numThreads)
    }

    @Test
    fun `Unknown recognizer fields identify the invalid key`() {
        val manifest = File(fixture(folder.newFolder()), "bundle.json")
        val json = JSONObject(manifest.readText())
        json.getJSONObject("asr").put("threadCoutn", 17)
        manifest.writeText(json.toString())
        val message = runCatching { BenchBundle.read(manifest.parentFile!!) }.exceptionOrNull()?.message
        assertEquals("Unknown asr field(s): threadCoutn", message)
    }

    @Test
    fun `Bundle asset paths cannot escape the bundle folder`() {
        val parent = folder.newFolder()
        val manifest = File(fixture(File(parent, "input")), "bundle.json")
        val json = JSONObject(manifest.readText())
        File(parent, "external.txt").writeText("outside")
        json.getJSONObject("prompt").put("system", "../external.txt")
        manifest.writeText(json.toString())
        val message = runCatching { BenchBundle.read(manifest.parentFile!!) }.exceptionOrNull()?.message
        assertEquals("Path leaves the bundle directory: ../external.txt", message)
    }
}
