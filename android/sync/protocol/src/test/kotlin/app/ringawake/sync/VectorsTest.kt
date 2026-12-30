package app.ringawake.sync

import java.io.File
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VectorsTest {
    private fun file(name: String) = JSON.parseToJsonElement(File(System.getProperty("contract"), name).readText()).jsonObject
    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.contentOrNull

    @Test fun links() {
        val cases = file("vectors/links.json").getValue("cases").jsonArray
        assertTrue(cases.isNotEmpty())
        for (case in cases.map { it.jsonObject }) {
            val found = Links.read(case.text("text")!!)
            assertEquals(case.text("name"), case.text("kind"), found?.kind?.name?.lowercase())
            assertEquals(case.text("name"), case.text("secret"), found?.secret)
        }
        val secret = "f_AbCdEfGhIjKlMnOpQrSt-_"
        assertEquals(secret, Links.read(Links.invitation("https://ringawake.example/", secret))!!.secret)
    }

    @Test fun approval() {
        val v = file("vectors/approval.json")
        val message = Approval.message(v.text("method")!!, v.text("path")!!, v.text("person")!!, v.text("device")!!, v.text("nonce")!!, v.text("body")!!.toByteArray())
        assertEquals(v.text("message"), message)
        val signature = Base64.getDecoder().decode(v.text("signature_der"))
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(v.text("public_key"))))
        assertTrue(java.security.Signature.getInstance("SHA256withECDSA").run { initVerify(key); update(message.toByteArray()); verify(signature) })
        val (nonce, der) = Approval.header(v.text("nonce")!!, signature).split(".")
        assertEquals(v.text("nonce"), nonce)
        assertTrue("=" !in der && Base64.getUrlDecoder().decode(der).contentEquals(signature))
    }

    /** The same names as the contract: one that is missing here would be shown as unknown. */
    @Test fun `every state is known, and which ones can still be cancelled`() {
        val states = file("generated/states.json")
        val names = states.getValue("states").jsonObject.keys
        val known = names.associateWith { JSON.decodeFromString(AlarmState.serializer(), "\"$it\"") }
        assertEquals(names.size, known.values.toSet().size)
        for ((name, state) in known) assertEquals(name, states.getValue("states").jsonObject.getValue(name).jsonObject.text("finished"), "${state.finished}")
        assertEquals(states.getValue("may_ring_again").jsonArray.map { it.jsonPrimitive.content }.toSet(), known.filterValues { it.mayRingAgain }.keys)
    }
}
