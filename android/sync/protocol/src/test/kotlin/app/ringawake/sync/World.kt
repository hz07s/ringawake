package app.ringawake.sync

import app.ringawake.core.HOUR
import app.ringawake.core.LIMA
import app.ringawake.core.Phone
import app.ringawake.core.at
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.time.ZoneId
import java.util.Base64
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The key of Keystore, without a phone. */
class TestApprover : Approver {
    var lock = true
    var next: Signature? = null
    var asked = 0
    var unavailable = false
    private var pair = make()
    private fun make() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    fun lose() { pair = make() }

    override suspend fun publicKey(): String? = if (unavailable) throw KeyUnavailable() else if (lock) Base64.getEncoder().encodeToString(pair.public.encoded) else null
    override suspend fun sign(message: ByteArray, why: String): Signature {
        asked++
        next?.let { next = null; return it }
        return Signature.Done(java.security.Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(message); sign() })
    }
    override fun forget() = Unit
}

/** Two or more phones with the real server of `server/` in Node, and a clock that only moves by hand. */
class World(start: String = "2026-12-29T18:00", seed: Int = 1) : AutoCloseable {
    enum class Net { ON, OFF, LOSES_ANSWERS }

    private val http = OkHttpClient()
    private val process = ProcessBuilder("node", "src/test/node/world.ts", at(start).toString(), seed.toString()).redirectError(ProcessBuilder.Redirect.INHERIT).start()
    private val addresses = JSON.parseToJsonElement(process.inputStream.bufferedReader().readLine() ?: error("The server did not start")).jsonObject
    private fun address(name: String) = addresses.getValue(name).jsonPrimitive.content
    private val folder: File = Files.createTempDirectory("ringawake").toFile()
    var time = at(start)
        private set
    val sides = mutableListOf<Side>()

    /** A phone with the app. `skew`: how wrong its clock is. */
    inner class Side(val name: String, val zone: ZoneId, skew: Long) : Here {
        val phone = Phone(time + skew, zone)
        val push = "fake_${name}_${sides.size}_0123456789"
        val approver = TestApprover()
        val vaultFile = File(folder, push)
        val vault = Vault(vaultFile)
        val news = mutableListOf<News>()
        var net = Net.ON
        var ready = true

        /** Its messages wait at Google. */
        var asleep = false
        private var wants = false
        private var nextSync = time + 6 * HOUR
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            if (net == Net.OFF) throw ConnectException("no network")
            val response = chain.proceed(chain.request())
            if (net == Net.LOSES_ANSWERS) { response.close(); throw SocketTimeoutException("lost") }
            response
        }.retryOnConnectionFailure(false).build()
        val account = Account(phone.engine, vault, address("server"), approver, this, phone::now, client, doubtMs = 5_000, io = EmptyCoroutineContext, news = news::add)

        /** The process starts again with what is on disk. */
        fun again(news: (News) -> Unit) = Account(phone.engine, Vault(vaultFile), address("server"), approver, this, phone::now, client, doubtMs = 5_000, io = EmptyCoroutineContext, news = news)
        val state get() = account.also { it.refresh() }.state.value
        val person get() = vault.read().session!!.person
        val engine get() = phone.engine

        init { phone.told = { wants = true } }

        override fun zone() = zone.id
        override fun label() = "Test phone"
        override fun ready() = ready
        override fun push() = Push("fid", push)

        fun friend(other: Side) = state.friends.first { it.person == other.person }
        fun outgoing(id: String) = state.outgoing.firstOrNull { it.alarm == id }

        internal fun due() = minOf(nextSync, phone.next?.let { time + it - phone.now() } ?: Long.MAX_VALUE)

        /** What the Android side does. True if something moved. */
        internal fun work(): Boolean = runBlocking {
            phone.pass(0)
            if (net == Net.OFF) return@runBlocking false
            var moved = false
            if (!asleep) for (message in messages()) {
                account.receive(message)
                phone.pass(0)
                moved = true
            }
            if (time >= nextSync) { account.synchronize(); nextSync = time + 6 * HOUR }
            if (wants) { wants = false; account.tell(); moved = true }
            moved
        }

        fun messages(): List<Map<String, String>> = get("${address("fcm")}/devices/$push/messages?wait=0").jsonObject.getValue("messages").jsonArray
            .map { m -> m.jsonObject.getValue("data").jsonObject.mapValues { it.value.jsonPrimitive.content } }
    }

    fun phone(name: String, zone: ZoneId = LIMA, skew: Long = 0) = Side(name, zone, skew).also(sides::add)
    fun person(name: String, zone: ZoneId = LIMA, skew: Long = 0) = phone(name, zone, skew).also { runBlocking { it.account.create(name).done() } }

    /** `waker` will be able to wake `sleeper`. */
    fun link(waker: Side, sleeper: Side, allow: Settings = ALWAYS, back: Settings? = null) = runBlocking {
        val invite = waker.account.invite().done()
        val match = sleeper.account.acceptInvite(invite.link.secret, allow).done().match!!
        waker.account.synchronize()
        waker.account.confirm(sleeper.person, match, back).done()
        settle()
    }

    fun trouble(lose: Double = 0.0, repeat: Double = 0.0, delayMs: LongRange = 0L..0L) {
        send("PUT", "${address("fcm")}/trouble", """{"lose":$lose,"repeat":$repeat,"delayMs":[${delayMs.first},${delayMs.last}]}""")
    }

    private fun next(answer: JsonElement) = answer.jsonObject["next"]?.jsonPrimitive?.longOrNull ?: Long.MAX_VALUE

    /** Everything that is due now, until nothing moves. It gives when something else happens. */
    fun settle(): Long {
        repeat(60) {
            val next = next(control("POST", "/settle"))
            if (sides.map { it.work() }.none { it }) return next
        }
        error("It never settles")
    }

    fun pass(ms: Long) {
        val end = time + ms
        while (true) {
            val next = minOf(settle(), sides.minOfOrNull { it.due() } ?: Long.MAX_VALUE)
            if (next > end) break
            go(maxOf(time, next))
        }
        go(end)
        settle()
    }

    fun until(local: String) = pass(at(local) - time)

    private fun go(to: Long) {
        for (side in sides) side.phone.pass(to - time)
        time = to
        control("PUT", "/time") { put("to", to) }
    }

    /** A browser with the account of a phone. */
    inner class Browser(private val number: Int) {
        fun call(name: String, vararg params: Pair<String, String>, body: JsonObject? = null) = control("POST", "/browser/$number") {
            put("name", name)
            putJsonObject("params") { params.forEach { put(it.first, it.second) } }
            body?.let { put("body", it) }
        }.jsonObject
    }

    fun browserOf(side: Side): Browser {
        val asked = control("POST", "/browser").jsonObject
        val number = asked.getValue("browser").jsonPrimitive.int
        runBlocking { side.account.approveLogin(asked.getValue("code").jsonPrimitive.contentOrNull!!).done() }
        control("POST", "/browser/$number") { put("claim", true) }
        return Browser(number)
    }

    private fun control(method: String, path: String, body: JsonObjectBuilder.() -> Unit = {}) = send(method, address("control") + path, buildJsonObject(body).toString())
    private fun get(url: String) = answer(Request.Builder().url(url).build())
    private fun send(method: String, url: String, body: String) = answer(Request.Builder().url(url).method(method, body.toRequestBody("application/json".toMediaType())).build())
    private fun answer(request: Request): JsonElement = http.newCall(request).execute().use {
        val text = it.body.string()
        check(it.isSuccessful) { text }
        JSON.parseToJsonElement(text)
    }

    override fun close() {
        process.outputStream.close()
        process.waitFor()
        folder.deleteRecursively()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    companion object {
        val ALWAYS = Settings(startMin = 0, endMin = 24 * 60)
    }
}

fun <T> Answer<T>.done(): T = (this as? Answer.Done<T>)?.value ?: throw AssertionError("It was $this")
