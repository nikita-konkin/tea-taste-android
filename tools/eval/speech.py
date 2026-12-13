import time
import wave

from common import ASR, VAD


def waveform(path):
    import numpy as np

    with wave.open(str(path), "rb") as wav:
        if wav.getparams()[:3] != (1, 2, ASR["sampleRate"]):
            raise ValueError(f"{path}: expected 16 kHz mono 16-bit PCM WAV")
        return np.frombuffer(wav.readframes(wav.getnframes()), dtype="<i2").astype(np.float32) / 32768


def transcribe(cache, path):
    import sherpa_onnx as sherpa

    samples = waveform(path)
    start = time.perf_counter()
    recognizer = sherpa.OfflineRecognizer.from_nemo_ctc(
        model=str(cache / ASR["model"]), tokens=str(cache / ASR["tokens"]),
        sample_rate=ASR["sampleRate"], feature_dim=ASR["featureDim"],
        decoding_method=ASR["decodingMethod"], num_threads=ASR["numThreads"],
        provider=ASR["provider"])
    vad = sherpa.VadModelConfig()
    vad.sample_rate = ASR["sampleRate"]
    vad.provider = ASR["provider"]
    vad.num_threads = 1
    vad.silero_vad.model = str(cache / VAD["model"])
    vad.silero_vad.threshold = VAD["threshold"]
    vad.silero_vad.min_silence_duration = VAD["minSilenceDuration"]
    vad.silero_vad.min_speech_duration = VAD["minSpeechDuration"]
    vad.silero_vad.max_speech_duration = VAD["maxSpeechDuration"]
    if not vad.validate():
        raise ValueError("Invalid Silero configuration")
    detector = sherpa.VoiceActivityDetector(vad, buffer_size_in_seconds=60)
    loaded = time.perf_counter()
    texts = []

    def drain():
        while not detector.empty():
            segment = detector.front.samples
            for offset in range(0, len(segment), 30 * vad.sample_rate):
                stream = recognizer.create_stream()
                stream.accept_waveform(vad.sample_rate, segment[offset:offset + 30 * vad.sample_rate])
                recognizer.decode_stream(stream)
                texts.append(stream.result.text.strip())
            detector.pop()

    window = vad.silero_vad.window_size
    for offset in range(0, len(samples), window):
        detector.accept_waveform(samples[offset:offset + window])
        drain()
    detector.flush()
    drain()
    end = time.perf_counter()
    return dict(text=" ".join(filter(None, texts)), cold=True, loadMs=(loaded - start) * 1000,
                totalMs=(end - start) * 1000, generateMs=(end - loaded) * 1000)
