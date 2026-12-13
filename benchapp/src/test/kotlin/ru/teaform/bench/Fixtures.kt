package ru.teaform.bench

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder.LITTLE_ENDIAN

internal fun fixture(root: File): File {
    fun write(path: String, bytes: ByteArray) = File(root, path).apply {
        parentFile?.mkdirs()
        writeBytes(bytes)
    }
    fun writeText(path: String, text: String) = write(path, text.encodeToByteArray())

    writeText("bundle.json", """
        {
          "version": 1,
          "asr": {"kind":"nemo_ctc","model":"asr/model.onnx","tokens":"asr/tokens.txt",
            "sampleRate":16000,"featureDim":64,"decodingMethod":"greedy_search","numThreads":3},
          "vad": {"model":"vad/silero_vad.onnx","threshold":0.58,
            "minSilenceDuration":0.47,"minSpeechDuration":0.21,"maxSpeechDuration":27},
          "llm": [{"id":"ёж-test","file":"llm/fixture.gguf","sha256":"${"a1".repeat(32)}",
            "contextSize":1536,"threads":5,"maxTokens":{"dryLeaf":17,"brewing":31,"header":53}}],
          "prompt": {"system":"prompt/system.txt","kinds":{
            "dryLeaf":{"template":"prompt/dry.txt","grammar":"prompt/dry.gbnf"},
            "brewing":{"template":"prompt/brew.txt","grammar":"prompt/brew.gbnf"},
            "header":{"template":"prompt/header.txt","grammar":"prompt/header.gbnf"}}},
          "evalset":"evalset","repetitions":7
        }
    """.trimIndent())
    listOf("asr/model.onnx", "asr/tokens.txt", "vad/silero_vad.onnx", "llm/fixture.gguf")
        .forEach { writeText(it, "Fixture for fake engines") }
    writeText("prompt/system.txt", "Записи о чае")
    writeText("prompt/dry.txt", "Dry {number}: {transcript}")
    writeText("prompt/brew.txt", "Brew {number}: {transcript}")
    writeText("prompt/header.txt", "Header {about} and {firstBrewing}")
    listOf("dry", "brew", "header").forEach { writeText("prompt/$it.gbnf", """root ::= "{}"""") }
    writeText("evalset/tea-ё/meta.json", """
        {"notes":[
          {"id":"part-7","kind":"dryLeaf","number":0,"file":"notes/dry.wav"},
          {"id":"part-3","kind":"about","file":"notes/basic.wav"},
          {"id":"part-5","kind":"brewing","number":1,"file":"notes/first.wav"}
        ]}
    """.trimIndent())
    writeText("evalset/tea-ё/truth.json", "The Android parser ignores this file")
    val wav = ByteBuffer.allocate(44 + 4).order(LITTLE_ENDIAN)
        .put("RIFF".encodeToByteArray()).putInt(40).put("WAVEfmt ".encodeToByteArray()).putInt(16)
        .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
        .put("data".encodeToByteArray()).putInt(4).putShort(123).putShort(-234).array()
    listOf("dry", "basic", "first").forEach { write("evalset/tea-ё/notes/$it.wav", wav) }
    return root
}
