package app.ringawake.sync

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.time.Duration
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** How something that needs the server ended. There is no "maybe": what is not [Done] did not happen, except [Offline.maybeSent]. */
sealed interface Answer<out T> {
    data class Done<T>(val value: T) : Answer<T>

    /** The server said no. `code` as in the contract, or `no_space`: this phone could not save it. */
    data class Refused(val code: String, val retryAfterSeconds: Long? = null, val current: Outgoing? = null) : Answer<Nothing>

    /** Without a network. `maybeSent`: it left and the answer never came. Repeating the same draft is harmless. */
    data class Offline(val maybeSent: Boolean) : Answer<Nothing>

    /** There is no account here, or it was closed from another place. */
    data object SignedOut : Answer<Nothing>

    /** The person did not put the finger or the PIN. */
    data object NotApproved : Answer<Nothing>

    /** Without a screen lock nothing that allows more can be approved: ask for one to be set. */
    data object NeedsScreenLock : Answer<Nothing>

    /** The key was replaced and works from that moment (24 hours). */
    data class KeyNotReady(val worksFrom: Long?) : Answer<Nothing>
}

inline fun <T, R> Answer<T>.map(change: (T) -> R): Answer<R> = when (this) {
    is Answer.Done -> Answer.Done(change(value))
    is Answer.Refused -> this
    is Answer.Offline -> this
    Answer.SignedOut -> Answer.SignedOut
    Answer.NotApproved -> Answer.NotApproved
    Answer.NeedsScreenLock -> Answer.NeedsScreenLock
    is Answer.KeyNotReady -> this
}

/** One request, exactly as the contract says. It neither retries nor remembers. */
internal class Api(server: String, client: OkHttpClient = OkHttpClient()) {
    private val base = server.trimEnd('/')
    private val http = client.newBuilder().callTimeout(Duration.ofSeconds(20)).build()

    class Reply(val status: Int, val body: String, val retryAfter: Long?)

    /** [IOException] if it did not get there or did not come back. */
    suspend fun send(method: String, path: String, search: String, body: ByteArray, token: String?, approval: String?): Reply {
        val request = Request.Builder().url(base + path + search)
        token?.let { request.header("authorization", "Bearer $it") }
        approval?.let { request.header("x-approval", it) }
        val content = if (body.isEmpty()) null else body.toRequestBody(TYPE)
        request.method(method, content ?: if (method in NEEDS_BODY) EMPTY else null)
        return http.newCall(request.build()).await().use { Reply(it.code, it.body.string(), it.header("retry-after")?.toLongOrNull()) }
    }

    fun live(token: String, listener: WebSocketListener): WebSocket {
        // No limit of time: it stays open while the app is on screen.
        val open = http.newBuilder().callTimeout(Duration.ZERO).pingInterval(Duration.ofSeconds(25)).build()
        return open.newWebSocket(Request.Builder().url("$base/v1/live").header("authorization", "Bearer $token").build(), listener)
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { waiting ->
        waiting.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) = waiting.resume(response) { _, late, _ -> late.close() }
        })
    }

    companion object {
        private val TYPE = "application/json".toMediaType()
        private val EMPTY = ByteArray(0).toRequestBody()
        private val NEEDS_BODY = setOf("POST", "PUT", "PATCH")

        /** It never left this phone. */
        fun neverLeft(error: IOException) = error is ConnectException || error is UnknownHostException || error is NoRouteToHostException

        fun <T> read(type: KSerializer<T>, body: String): T = try {
            JSON.decodeFromString(type, body)
        } catch (error: SerializationException) {
            // Without the original: its message has a piece of the answer.
            throw IOException("Unreadable answer: ${error.javaClass.simpleName}")
        } catch (error: IllegalArgumentException) {
            throw IOException("Unreadable answer: ${error.javaClass.simpleName}")
        }

        fun bytes(body: JsonObject?): ByteArray = body?.toString()?.toByteArray() ?: ByteArray(0)
    }
}
