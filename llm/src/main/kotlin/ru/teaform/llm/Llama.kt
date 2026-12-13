package ru.teaform.llm

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class Extraction(
    val text: String,
    val tokensIn: Int,
    val tokensOut: Int,
    val prefillMs: Double,
    val generateMs: Double,
    val prefixCache: String,
    val error: String?,
)

fun sha256(file: File, checkActive: () -> Unit = {}): String = file.inputStream().use { input ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(1024 * 1024)
    while (true) {
        checkActive()
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    digest.digest().hex()
}

internal fun prefixCacheKey(modelHash: String, build: String, template: ByteArray,
                            context: Int, threads: Int, prefix: IntArray): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (bytes in listOf(modelHash.encodeToByteArray(), build.encodeToByteArray(), template)) {
        digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    digest.update(ByteBuffer.allocate(8).putInt(context).putInt(threads).array())
    val prefixBytes = ByteBuffer.allocate(prefix.size * Int.SIZE_BYTES)
    prefix.forEach { prefixBytes.putInt(it) }
    digest.update(MessageDigest.getInstance("SHA-256").digest(prefixBytes.array()))
    return digest.digest().hex()
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
private fun elapsed(since: Long) = (System.nanoTime() - since) / 1_000_000.0

class Llama : Closeable {
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "llama-benchmark") }
    private var handle = 0L
    private var closed = false

    private fun <T> onWorker(action: () -> T): T {
        try {
            return worker.submit(Callable(action)).get()
        } catch (failure: ExecutionException) {
            throw failure.cause ?: failure
        }
    }

    @Synchronized
    fun load(file: File, context: Int, threads: Int) = onWorker {
        check(handle == 0L)
        handle = Native.load(file.path.encodeToByteArray(), context, threads)
    }

    @Synchronized
    fun unload() = onWorker {
        if (handle != 0L) Native.release(handle)
        handle = 0
    }

    @Synchronized
    fun extract(
        modelHash: String, context: Int, threads: Int, system: String, user: String,
        grammar: String, limit: Int, cache: File, stop: AtomicBoolean,
    ): Extraction = onWorker {
        check(handle != 0L)
        val prefillStart = System.nanoTime()
        val systemBytes = system.encodeToByteArray()
        fun render(content: String) = Native.chatTokens(handle, systemBytes, content.encodeToByteArray())
        val input = render(user)
        require(input.size + limit <= context) {
            "Prompt (${input.size} tokens) and generation limit ($limit) exceed context $context"
        }
        // Divergent user messages expose the stable template prefix, including tokenization at
        // its boundary. The real prompt must match it before any cached state can be restored.
        val a = render("Alpha marker 189")
        val b = render("Жук marker 642")
        val prefixSize = (0 until minOf(a.size, b.size, input.size - 1))
            .takeWhile { a[it] == b[it] && a[it] == input[it] }.size
        var cacheStatus = "off"
        Native.reset(handle)
        if (prefixSize > 0) {
            val prefix = input.copyOf(prefixSize)
            val key = prefixCacheKey(modelHash, Native.buildId().decodeToString(), Native.templateSource(handle),
                context, threads, prefix)
            val state = File(cache, "$key.state")
            if (state.isFile && Native.loadPrefix(handle, state.path.encodeToByteArray(), prefix)) {
                cacheStatus = "hit"
            } else {
                cacheStatus = "miss"
                Native.reset(handle)
                Native.evaluate(handle, prefix, stop)
                try {
                    cache.mkdirs()
                    val temporary = File.createTempFile("prefix-", ".tmp", cache)
                    try {
                        if (Native.savePrefix(handle, temporary.path.encodeToByteArray(), prefix)) {
                            Files.move(temporary.toPath(), state.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                        }
                    } finally {
                        temporary.delete()
                    }
                } catch (_: IOException) {
                    // The decoded prefix is still usable for this extraction.
                }
            }
        }
        Native.evaluate(handle, input.copyOfRange(prefixSize, input.size), stop)
        val prefillMs = elapsed(prefillStart)
        val generationStart = System.nanoTime()
        val stats = IntArray(2)
        val text = Native.generate(handle, grammar.encodeToByteArray(), limit, stop, stats).decodeToString()
        val error = when {
            stop.get() -> "Stopped"
            stats[1] < 0 -> "GBNF permits no next token"
            stats[1] == 0 -> "Generation reached maxTokens"
            else -> null
        }
        Extraction(text, input.size, stats[0], prefillMs, elapsed(generationStart), cacheStatus, error)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        try {
            unload()
        } finally {
            worker.shutdown()
        }
    }
}

private object Native {
    init { System.loadLibrary("tea-llm") }

    external fun load(path: ByteArray, context: Int, threads: Int): Long
    external fun release(handle: Long)
    external fun buildId(): ByteArray
    external fun templateSource(handle: Long): ByteArray
    external fun chatTokens(handle: Long, system: ByteArray, user: ByteArray): IntArray
    external fun reset(handle: Long)
    external fun loadPrefix(handle: Long, path: ByteArray, prefix: IntArray): Boolean
    external fun savePrefix(handle: Long, path: ByteArray, prefix: IntArray): Boolean
    external fun evaluate(handle: Long, input: IntArray, stop: AtomicBoolean)
    external fun generate(handle: Long, grammar: ByteArray, limit: Int, stop: AtomicBoolean, stats: IntArray): ByteArray
}
