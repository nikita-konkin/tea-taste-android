package ru.teaform.app.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicLong

/** Remembers whether the server answers; a late failure cannot hide a newer answer. */
class ServerLink(private val host: String) : EventListener.Factory {
    private val heard = MutableStateFlow<Boolean?>(null)
    private val calls = AtomicLong()
    private var answered = 0L
    val answering: StateFlow<Boolean?> = heard

    override fun create(call: Call): EventListener =
        if (call.request().url.host == host) Fate(calls.incrementAndGet()) else EventListener.NONE

    @Synchronized
    private fun hear(number: Long, answer: Boolean) {
        if (answer) answered = maxOf(answered, number)
        if (answer || number > answered) heard.value = answer
    }

    /** Follows one request until the server answers it or it fails. */
    private inner class Fate(private val number: Long) : EventListener() {
        private var replied = false

        override fun responseHeadersEnd(call: Call, response: Response) {
            replied = true
            hear(number, response.code !in 502..504)
        }

        override fun callFailed(call: Call, ioe: IOException) {
            val abandoned = call.isCanceled() && ioe !is InterruptedIOException
            if (!replied && !abandoned) hear(number, false)
        }
    }

    suspend fun watch(pause: Long = 30_000, check: suspend () -> Unit) {
        check()
        heard.collectLatest { answered ->
            while (answered == false) {
                delay(pause)
                check()
            }
        }
    }
}
