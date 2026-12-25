package ru.teaform.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ModelManagerTest {
    @get:Rule val tempDir = TemporaryFolder()

    @Test fun `ModelManager fetches manifest, resumes HTTP Range download, verifies SHA-256, and deletes cleanly`() = runBlocking {
        withTimeout(30_000) {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val root = tempDir.newFolder("models")
            val fullPayload = "0123456789ABCDEF-model-weights-data".encodeToByteArray()
            val expectedFile = tempDir.newFile("ref.bin").apply { writeBytes(fullPayload) }
            val sha = ModelManager.sha256Hex(expectedFile)

            // Pre-seed a partial download of the first 10 bytes to verify HTTP Range resume.
            val speechDir = File(root, "speech").apply { mkdirs() }
            File(speechDir, "asr.json.part").writeBytes(fullPayload.copyOfRange(0, 10))

            MockWebServer().use { server ->
                server.start()
                val manifestJson = """
                    {
                      "version": 1,
                      "runtime": {"speech": "sherpa-onnx-2.0.4"},
                      "models": [{
                        "id": "gigaam-test",
                        "kind": "speech",
                        "name": "GigaAM Test",
                        "license": "MIT",
                        "minRamGb": 6,
                        "sizeBytes": ${fullPayload.size},
                        "available": true,
                        "files": [{
                          "name": "asr.json",
                          "url": "/models/files/asr.json",
                          "sha256": "$sha",
                          "sizeBytes": ${fullPayload.size}
                        }]
                      }]
                    }
                """.trimIndent()
                server.enqueue(MockResponse(body = manifestJson))
                server.enqueue(
                    MockResponse.Builder()
                        .code(206)
                        .body(fullPayload.copyOfRange(10, fullPayload.size).decodeToString())
                        .build(),
                )

                val http = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()
                val manager = ModelManager(context, server.url("/"), http, rootDir = root)
                val manifest = manager.fetchManifest()
                assertEquals(1, manifest.models.size)

                val spec = manifest.models.single()
                manager.download(spec, skipWifiCheck = true)

                server.takeRequest(2, TimeUnit.SECONDS) // manifest
                val downloadReq = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertEquals("bytes=10-", downloadReq.headers["Range"])
                assertTrue(manager.isInstalled(spec))
                assertEquals(ModelInstallState.INSTALLED, manager.statuses.value[spec.id]?.state)
                assertEquals(fullPayload.decodeToString(), File(speechDir, "asr.json").readText())

                manager.deleteModel(spec)
                assertFalse(manager.isInstalled(spec))
                assertEquals(ModelInstallState.NOT_INSTALLED, manager.statuses.value[spec.id]?.state)
            }
        }
    }

    @Test fun `ModelManager rejects corrupt SHA-256 and deletes temporary file`() = runBlocking {
        withTimeout(30_000) {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val root = tempDir.newFolder("models-corrupt")
            MockWebServer().use { server ->
                server.start()
                server.enqueue(MockResponse(body = "corrupted-bytes"))
                val http = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()
                val manager = ModelManager(context, server.url("/"), http, rootDir = root)
                val spec = ModelSpec(
                    id = "bad-model",
                    kind = "speech",
                    name = "Bad",
                    available = true,
                    files = listOf(ModelFileSpec("asr.json", "/models/files/asr.json", "0".repeat(64), 15)),
                )
                manager.download(spec, skipWifiCheck = true)
                assertEquals(ModelInstallState.ERROR, manager.statuses.value["bad-model"]?.state)
                assertFalse(File(root, "speech/asr.json").exists())
                assertFalse(File(root, "speech/asr.json.part").exists())
            }
        }
    }
}
