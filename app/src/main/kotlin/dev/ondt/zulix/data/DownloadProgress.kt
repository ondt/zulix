package dev.ondt.zulix.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.util.concurrent.ConcurrentHashMap

/**
 * How far the downloads of watched images are, for the media viewer to say how much of a full
 * picture has arrived. Only the addresses someone [watch]es are counted, so avatars and emoji
 * cost nothing. [interceptor] goes into the image loader's HTTP client.
 */
object DownloadProgress {
    /** [received] bytes of [total], when the server said how many. */
    data class Bytes(val received: Long, val total: Long?)

    private val watchers = ConcurrentHashMap<String, Int>()
    private val calls = ConcurrentHashMap<String, Set<Call>>()
    private val progress = MutableStateFlow<Map<String, Bytes>>(emptyMap())

    /** The download of [url] while it runs, null before it starts and after it ends. */
    fun watch(url: String): Flow<Bytes?> {
        val key = key(url)
        return progress.map { it[key] }
            .distinctUntilChanged()
            .onStart { watchers.merge(key, 1, Int::plus) }
            .onCompletion { watchers.computeIfPresent(key) { _, count -> (count - 1).takeIf { it > 0 } } }
    }

    /** Ends the watched downloads of [url]. Coil itself no longer stops one once its first bytes are here, even if nobody wants it. */
    fun cancel(url: String) {
        calls[key(url)]?.forEach(Call::cancel)
    }

    val interceptor = Interceptor { chain ->
        val response = chain.proceed(chain.request())
        val key = chain.request().url.toString()
        if (!watchers.containsKey(key) || !response.isSuccessful) return@Interceptor response
        response.newBuilder().body(CountingBody(response.body, key, chain.call())).build()
    }

    private fun key(url: String) = url.toHttpUrlOrNull()?.toString() ?: url

    private fun report(key: String, bytes: Bytes?) = progress.update { if (bytes == null) it - key else it + (key to bytes) }

    private class CountingBody(private val body: ResponseBody, private val key: String, private val call: Call) : ResponseBody() {
        init {
            calls.merge(key, setOf(call), Set<Call>::plus)
        }

        private val total = body.contentLength().takeIf { it >= 0 }
        private val counted: BufferedSource by lazy { Counting(body.source()).buffer() }

        override fun contentType(): MediaType? = body.contentType()
        override fun contentLength() = body.contentLength()
        override fun source() = counted
        override fun close() {
            calls.computeIfPresent(key) { _, open -> (open - call).takeIf { it.isNotEmpty() } }
            report(key, null)
            body.close()
        }

        private inner class Counting(source: BufferedSource) : ForwardingSource(source) {
            private var received = 0L
            private var reported = -1L

            init {
                report(key, Bytes(0, total))
            }

            override fun read(sink: Buffer, byteCount: Long): Long {
                val read = super.read(sink, byteCount)
                if (read == -1L) {
                    report(key, null)
                } else {
                    received += read
                    // Not for every few kilobytes: a tenth of a megabyte is fine for the line.
                    if (received - reported >= REPORT_STEP) {
                        reported = received
                        report(key, Bytes(received, total))
                    }
                }
                return read
            }
        }
    }

    private const val REPORT_STEP = 64 * 1024L
}
