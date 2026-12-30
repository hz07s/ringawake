package app.ringawake.sync.android

import app.ringawake.sync.Push
import java.io.IOException
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Only for development, and only in the debug version: it asks the fake FCM of `tools/` for its messages while the process lives. It
 * does not imitate the permission that a real urgent message gives to start ringing from the background: that is only seen with Google.
 *
 * From the emulator: `FakePush("http://10.0.2.2:8798")`.
 */
class FakePush(private val url: String) : PushReceiver {
    private val http = OkHttpClient.Builder().callTimeout(Duration.ofSeconds(40)).readTimeout(Duration.ofSeconds(40)).build()
    private var working: Job? = null

    override fun start(sync: Sync) {
        if (working?.isActive == true) return
        working = CoroutineScope(Dispatchers.IO).launch {
            val id = sync.address()?.id ?: "fake_${UUID.randomUUID().toString().replace("-", "")}".also { sync.registered(Push("fid", it)) }
            while (isActive) {
                try {
                    for (message in messages(id)) sync.received(message)
                } catch (_: IOException) {
                    delay(2_000)
                }
            }
        }
    }

    override fun stop() {
        working?.cancel()
        working = null
    }

    private fun messages(id: String): List<Map<String, String>> {
        val body = http.newCall(Request.Builder().url("$url/devices/$id/messages?wait=25").build()).execute().use { it.body.string() }
        val all = JSONObject(body).getJSONArray("messages")
        return List(all.length()) { i -> all.getJSONObject(i).getJSONObject("data").let { data -> data.keys().asSequence().associateWith(data::getString) } }
    }
}
