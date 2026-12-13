package ru.teaform.app.ui

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.delay

@Composable
internal fun rememberStopwatch(base: String, started: Long?, onLimit: (String) -> Unit): String {
    if (started == null) return base
    val view = LocalView.current
    val limit by rememberUpdatedState(onLimit)
    val seconds = brewingSeconds(base) ?: 0L
    var text by remember(started) { mutableStateOf(stopwatchText(seconds, started, SystemClock.elapsedRealtime())) }
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    LaunchedEffect(started) {
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70) }.getOrNull()
        try {
            var lastChime = (SystemClock.elapsedRealtime() - started).coerceAtLeast(0) / 30_000
            while (true) {
                val now = SystemClock.elapsedRealtime()
                val elapsed = (now - started).coerceAtLeast(0)
                text = stopwatchText(seconds, started, now)
                if (elapsed / 30_000 > lastChime) {
                    tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
                    lastChime = elapsed / 30_000
                }
                if (brewingSeconds(text) == MAX_BREWING_SECONDS) {
                    limit(text)
                    break
                }
                delay(1000 - elapsed % 1000)
            }
        } finally {
            tone?.release()
        }
    }
    return text
}
