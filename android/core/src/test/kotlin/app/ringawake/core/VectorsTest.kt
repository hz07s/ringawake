package app.ringawake.core

import java.io.File
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** contract/vectors: the same cases as the server. */
class VectorsTest {
    private fun file(name: String) = Json.parseToJsonElement(File(System.getProperty("vectors"), "$name.json").readText()).jsonObject
    private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.contentOrNull
    private fun millis(text: String) = Instant.parse(text).toEpochMilli()
    private fun end(value: JsonElement?, none: Long): Long =
        value?.jsonPrimitive?.contentOrNull?.let { if (it == "forever") FOREVER else millis(it) } ?: none

    private fun each(name: String, check: (JsonObject) -> Unit) {
        val cases = file(name)["cases"]!!.jsonArray
        assertTrue(cases.isNotEmpty())
        cases.forEach { check(it.jsonObject) }
    }

    @Test fun zones() = each("zones") {
        val zone = ZoneId.of(it.text("zone"))
        assertEquals(it.text("name"), millis(it.text("instant")!!), LocalTimes.instant("${it.text("date")}T${it.text("local_time")}", zone))
    }

    @Test fun repeat() = each("repeat") {
        val zone = ZoneId.of(it.text("zone"))
        val days = it["weekdays"]!!.jsonArray.map { day -> day.jsonPrimitive.int }.toSet()
        val repeat = Repeat(days, it.text("date")!!, millis(it.text("until")!!), it.text("skip"))
        val next = it["next"]!!.jsonArray.map { at -> millis(at.jsonPrimitive.content) }
        val found = LocalTimes.repeats(repeat, LocalTime.parse(it.text("local_time")), millis(it.text("after")!!), zone).take(next.size + 1).map { at -> LocalTimes.instant(at, zone) }.toList()
        assertEquals(it.text("name"), next, found.take(next.size))
        assertEquals(it.text("name"), it["more"]!!.jsonPrimitive.boolean, found.size > next.size)
    }

    @Test fun permission() {
        val defaults = file("permission")["defaults"]!!.jsonObject
        each("permission") { case ->
            fun value(key: String) = (case[key] ?: defaults[key])!!.jsonPrimitive
            val grant = if (case["grant"] is JsonNull) null else JsonObject(defaults["grant"]!!.jsonObject + (case["grant"]?.jsonObject ?: emptyMap()))
            val permission = grant?.let {
                Permission(
                    ask = it.text("mode") == "ask", wakeNow = it["wake_now"]!!.jsonPrimitive.boolean,
                    startMin = it["start_min"]!!.jsonPrimitive.int, endMin = it["end_min"]!!.jsonPrimitive.int,
                    expiresAt = end(it["expires_at"], FOREVER), pausedUntil = end(it["paused_until"], 0), suspended = it["suspended"]!!.jsonPrimitive.boolean,
                )
            }
            val result = Permissions.judge(
                permission, end(grant?.get("all_paused_until"), 0), if (value("kind").content == "now") Kind.NOW else Kind.SCHEDULED,
                millis(case.text("at")!!), value("accepted").boolean, ZoneId.of(value("zone").content),
            )
            assertEquals(case.text("name"), case.text("result"), result.name.lowercase())
        }
    }

    @Test fun states() = each("states") { case ->
        val facts = case["facts"]!!.jsonObject.let {
            SeenState.Facts(it.text("kind") == "now", it.text("status")!!, it["rev"]!!.jsonPrimitive.int, it.time("at"), it.time("expires_at"))
        }
        val events = (case["events"] as JsonArray).mapIndexed { i, item ->
            val it = item.jsonObject
            SeenState.Said(it.text("id") ?: "id$i", it["rev"]?.jsonPrimitive?.int ?: 1, it["n"]!!.jsonPrimitive.int, it.text("type")!!, (it["scheduled_for"] ?: it["until"])?.jsonPrimitive?.content?.toLong()?.times(SECOND), it.text("reason"))
        }
        val random = kotlin.random.Random(1)
        // In any order and with repeats.
        for (said in listOf(events, events.reversed(), events + events) + List(10) { (events + events.shuffled(random).take(2)).shuffled(random) }) {
            for (check in case["checks"]!!.jsonArray) {
                val at = check.jsonObject.time("now")
                assertEquals("${case.text("name")} at $at", check.jsonObject.text("state"), SeenState.of(facts, said, at))
            }
        }
    }

    private fun JsonObject.time(key: String) = this[key]!!.jsonPrimitive.content.toLong() * SECOND
}
