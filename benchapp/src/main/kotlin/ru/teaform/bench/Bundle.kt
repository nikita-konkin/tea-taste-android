package ru.teaform.bench

import org.json.JSONObject
import ru.teaform.llm.sha256
import ru.teaform.speech.SpeechConfig
import java.io.File

internal enum class Step(val wire: String) {
    ASR("asr"), DRY_LEAF("dryLeaf"), BREWING("brewing"), HEADER("header");

    companion object {
        val extractions = listOf(DRY_LEAF, BREWING, HEADER)
    }
}

internal data class Model(
    val id: String, val file: File, val sha256: String, val contextSize: Int,
    val threads: Int, val maxTokens: Map<Step, Int>,
)
internal data class Prompt(val template: String, val grammar: String)
internal data class Note(val id: String, val wav: File, val kind: String, val number: Int?)
internal data class Tasting(val id: String, val notes: List<Note>)

internal data class BenchBundle(
    val sha256: String, val speech: SpeechConfig, val models: List<Model>, val system: String,
    val prompts: Map<Step, Prompt>, val tastings: List<Tasting>, val repetitions: Int,
) {
    companion object {
        fun read(root: File): BenchBundle {
            val file = root.entry("bundle.json").asFile()
            val json = JSONObject(file.readText())
            require(json.getInt("version") == 1) { "Unsupported bundle version" }
            val speech = SpeechConfig.parse(json.getJSONObject("asr"), json.getJSONObject("vad")) {
                root.entry(it).asFile()
            }
            val models = json.objects("llm").map { model ->
                val context = model.getInt("contextSize")
                val limits = model.getJSONObject("maxTokens")
                val threads = model.getInt("threads")
                val hash = model.getString("sha256").lowercase()
                require(context in 256..4096 && threads > 0) { "Invalid LLM context or thread count" }
                require(Regex("[a-f0-9]{64}").matches(hash)) { "Invalid model SHA-256" }
                Model(model.getString("id"), root.entry(model.getString("file")).asFile(), hash, context,
                    threads, Step.extractions.associateWith {
                        limits.getInt(it.wire).also { limit ->
                            require(limit in 1 until context) { "Invalid maxTokens for ${it.wire}" }
                        }
                    })
            }
            require(models.isNotEmpty() && models.map { it.id }.distinct().size == models.size &&
                models.all { it.id.isNotBlank() }) { "Bundle needs unique, nonempty model IDs" }

            val prompt = json.getJSONObject("prompt")
            val system = root.entry(prompt.getString("system")).asFile().readText()
            val kinds = prompt.getJSONObject("kinds")
            val prompts = Step.extractions.associateWith { step ->
                val kind = kinds.getJSONObject(step.wire)
                Prompt(root.entry(kind.getString("template")).asFile().readText(),
                    root.entry(kind.getString("grammar")).asFile().readText().also {
                        require(it.isNotBlank()) { "Empty grammar for ${step.wire}" }
                    })
            }

            val evalset = root.entry(json.getString("evalset"))
            val dirs = requireNotNull(evalset.listFiles()) { "Missing evaluation set: $evalset" }
            val tastings = dirs.filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name }.map { dir ->
                val tasting = evalset.entry(dir.name)
                val notes = JSONObject(tasting.entry("meta.json").asFile().readText()).objects("notes").map { note ->
                    val kind = note.getString("kind")
                    val number = when (kind) {
                        "about" -> null
                        "dryLeaf" -> note.getInt("number").also { require(it == 0) { "Dry leaf number must be 0" } }
                        "brewing" -> note.getInt("number").also { require(it > 0) { "Brewing number must be positive" } }
                        else -> error("Unknown note kind '$kind' in ${dir.name}")
                    }
                    Note(note.getString("id"), tasting.entry(note.getString("file")).asFile(), kind, number)
                }
                require(notes.map { it.id }.distinct().size == notes.size && notes.all { it.id.isNotBlank() }) {
                    "Tasting ${dir.name} needs unique, nonempty note IDs"
                }
                Tasting(dir.name, notes)
            }
            require(tastings.isNotEmpty()) { "Evaluation set has no tastings" }
            val repetitions = json.getInt("repetitions")
            require(repetitions > 0) { "Repetitions must be positive" }
            return BenchBundle(sha256(file), speech, models, system, prompts, tastings, repetitions)
        }
    }
}

private fun JSONObject.objects(name: String): List<JSONObject> {
    val array = getJSONArray(name)
    return List(array.length()) { array.getJSONObject(it) }
}

private fun File.entry(relative: String): File {
    val base = canonicalFile
    require(relative.isNotBlank() && !File(relative).isAbsolute) { "Expected a relative bundle path: $relative" }
    val entry = File(base, relative).canonicalFile
    require(entry.toPath() != base.toPath() && entry.toPath().startsWith(base.toPath())) {
        "Path leaves the bundle directory: $relative"
    }
    return entry
}

private fun File.asFile() = also { require(it.isFile) { "Missing bundle file: $it" } }

private val placeholder = Regex("\\{(transcript|number|about|firstBrewing)\\}")

internal fun fillTemplate(template: String, values: Map<String, String>): String =
    placeholder.replace(template) { match -> values[match.groupValues[1]] ?: match.value }
