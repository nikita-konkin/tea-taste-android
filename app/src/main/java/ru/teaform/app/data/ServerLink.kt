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

/** Remembers whether the server answered the latest request of the app. */
class ServerLink(private val host: String) : EventListener() {
    private val heard = MutableStateFlow<Boolean?>(null)
    val answering: StateFlow<Boolean?> = heard

    override fun responseHeadersEnd(call: Call, response: Response) {
        if (call.request().url.host == host) heard.value = response.code !in 502..504
    }

    override fun callFailed(call: Call, ioe: IOException) {
        val abandoned = call.isCanceled() && ioe !is InterruptedIOException
        if (call.request().url.host == host && !abandoned) heard.value = false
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
