package app.ringawake

import app.ringawake.Samples.CLOCK
import app.ringawake.Samples.FULL
import app.ringawake.Samples.account
import app.ringawake.Samples.at
import app.ringawake.core.FOREVER
import app.ringawake.core.Mode
import app.ringawake.logic.Book
import app.ringawake.logic.CanWake
import app.ringawake.logic.Clock
import app.ringawake.logic.Expectation
import app.ringawake.logic.Form
import app.ringawake.logic.Group
import app.ringawake.logic.Next
import app.ringawake.logic.PALETTE
import app.ringawake.logic.Progress
import app.ringawake.logic.Start
import app.ringawake.logic.Step
import app.ringawake.logic.after
import app.ringawake.logic.allowText
import app.ringawake.logic.asksToCall
import app.ringawake.logic.canCancel
import app.ringawake.logic.canEdit
import app.ringawake.logic.canWake
import app.ringawake.logic.colorsOf
import app.ringawake.logic.cut
import app.ringawake.logic.detailText
import app.ringawake.logic.expect
import app.ringawake.logic.faceOf
import app.ringawake.logic.lineOf
import app.ringawake.logic.list
import app.ringawake.logic.next
import app.ringawake.logic.obstacle
import app.ringawake.logic.past
import app.ringawake.logic.points
import app.ringawake.logic.problemText
import app.ringawake.logic.ringsText
import app.ringawake.logic.saveText
import app.ringawake.logic.sectionsOf
import app.ringawake.logic.sentOf
import app.ringawake.logic.span
import app.ringawake.logic.stateText
import app.ringawake.logic.stepsOf
import app.ringawake.logic.weekdays
import app.ringawake.logic.wholeMinute
import app.ringawake.logic.widens
import app.ringawake.logic.worst
import app.ringawake.screens.decodeQr
import app.ringawake.sync.AlarmState
import app.ringawake.sync.Answer
import app.ringawake.sync.News
import app.ringawake.sync.Settings
import app.ringawake.ui.readTime
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.time.LocalDate
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the screens say, without screens. */
class LogicTest {
    private val now = CLOCK.now
    private val tomorrow = LocalDate.parse("2026-12-30")

    // --- Time ---------------------------------------------------------------------------------------------

    @Test fun `hours in 24 and in 12`() {
        val half = CLOCK.copy(hours24 = false)
        assertEquals("22:48", CLOCK.time(now))
        assertEquals("10:48 p. m.", half.time(now))
        assertEquals("12:00 a. m.", half.time("00:00"))
        assertEquals("12:30 p. m.", half.time("12:30"))
    }

    @Test fun `days are said as people do`() {
        assertEquals("Hoy", CLOCK.day(now))
        assertEquals("mañana a las 06:30", CLOCK.moment(at("2026-12-30T06:30")))
        assertEquals("Jueves 31", CLOCK.day(LocalDate.parse("2026-12-31")))
        assertEquals("Lunes 11 de enero", CLOCK.day(LocalDate.parse("2027-01-11")))
        assertEquals("hasta que lo quites", CLOCK.until(FOREVER))
    }

    @Test fun `what is left never reaches zero before its time`() {
        assertEquals("7 h 42 min", span(at("2026-12-30T06:30") - now))
        assertEquals("1 min", span(1))
        assertEquals("1 h", span(3_600_000))
        assertEquals("2 días", span(2 * 86_400_000))
    }

    @Test fun `weekdays and lists of names`() {
        assertEquals("Todos los días", weekdays((1..7).toSet()))
        assertEquals("Lun a vie", weekdays(setOf(1, 2, 3, 4, 5)))
        assertEquals("Lun, mié y vie", weekdays(setOf(5, 1, 3)))
        assertEquals("Ana, Beto e Inés", list(listOf("Ana", "Beto", "Inés")))
    }

    @Test fun `an emoji is one character and is not cut in half`() {
        assertEquals("a\uD83D\uDE00", "a\uD83D\uDE00b".cut(2))
        assertEquals(2, "a\uD83D\uDE00".points())
    }

    @Test fun `an hour can be written in several ways`() {
        assertEquals("06:30", readTime("630"))
        assertEquals("18:45", readTime("18:45"))
        assertEquals("07:00", readTime("7"))
        for (bad in listOf("", "25", "1260", "7:5", ":", "2460")) assertNull(bad, readTime(bad))
    }

    // --- States -------------------------------------------------------------------------------------------------

    /** Word for word as in docs/decisiones.md. */
    @Test fun `texts of the states`() {
        val texts = mapOf(
            AlarmState.SENT to "Enviando", AlarmState.AWAITING_APPROVAL to "Esperando que la acepte", AlarmState.STORED to "Lista en su celular", AlarmState.RINGING to "Sonando",
            AlarmState.PAUSED_BETWEEN_ROUNDS to "Nadie la apagó todavía. Volverá a sonar", AlarmState.STOPPED to "La apagó. Aún no ha confirmado que despertó", AlarmState.AWAKE to "Confirmó que despertó",
            AlarmState.NO_ANSWER to "Sonó y nadie la apagó. Llámale", AlarmState.LATE to "No ha llegado. Llámale", AlarmState.NOT_DELIVERED to "No llegó. Ya no sonará",
            AlarmState.UNCONFIRMED to "Debió sonar, pero su celular no lo confirma. Llámale", AlarmState.NOT_RUNG to "No sonó. Llámale", AlarmState.CANCEL_PENDING to "Cancelación pendiente: aún puede sonar",
            AlarmState.CANCELLED to "Cancelada", AlarmState.UNAVAILABLE to "No disponible ahora",
        )
        for ((state, text) in texts) assertEquals(text, stateText(state, repeats = false))
        assertEquals(AlarmState.entries.toSet() - AlarmState.UNKNOWN, texts.keys)
        assertEquals("Programada", stateText(AlarmState.STORED, repeats = true))
        for (state in AlarmState.entries) assertEquals(state.name, asksToCall(state), "Llámale" in stateText(state, false))
    }

    /** It would give away whoever used "Silenciar" (D29). */
    @Test fun `under stopped nothing says that the phone will ask again`() {
        val text = detailText(Samples.sent("a", "beto", AlarmState.STOPPED), CLOCK).lowercase()
        for (word in listOf("pregunt", "minuto", "volver")) assertFalse(word, word in text)
    }

    @Test fun `a cut path has no steps, and an unknown state does not pass for a good one`() {
        assertNull(stepsOf(AlarmState.NOT_DELIVERED))
        assertNull(stepsOf(AlarmState.UNKNOWN))
        assertEquals(Progress.CURRENT, stepsOf(AlarmState.RINGING)!!.first { it.first == Step.RINGING }.second)
        assertTrue(stepsOf(AlarmState.AWAKE)!!.all { it.second == Progress.DONE })
        assertTrue("Actualiza" in stateText(AlarmState.UNKNOWN, false))
    }

    @Test fun `after stopping it can be cancelled while it may ring again`() {
        val stopped = Samples.sent("a", "beto", AlarmState.STOPPED)
        assertTrue(stopped.canCancel(now))
        assertFalse(stopped.canCancel(now + 3 * 3_600_000))
        assertFalse(Samples.sent("a", "beto", AlarmState.CANCEL_PENDING).canCancel(now))
        assertFalse(Samples.sent("a", "beto", AlarmState.AWAKE).canCancel(now))
    }

    @Test fun `an accepted one that repeats is not edited`() {
        assertFalse(Samples.sent("a", "beto", AlarmState.STORED, "07:00", days = listOf(1)).canEdit(now))
        assertTrue(Samples.sent("a", "beto", AlarmState.AWAITING_APPROVAL, "07:00", days = listOf(1)).canEdit(now))
        assertTrue(Samples.sent("a", "beto", AlarmState.STORED, "07:00").canEdit(now))
        assertFalse(Samples.sent("a", "beto", AlarmState.STORED).canEdit(now))
    }

    @Test fun `the worst of a group is what is shown`() {
        val group = sentOf(listOf(Samples.sent("a", "ana", AlarmState.AWAKE, "07:00", group = "g"), Samples.sent("b", "beto", AlarmState.NO_ANSWER, "07:00", group = "g"))).single()
        assertEquals(AlarmState.NO_ANSWER, group.state)
        assertEquals(1, group.same)
        val sections = sectionsOf(FULL.account.outgoing + Samples.sent("n", "ana", AlarmState.RINGING), now)
        assertEquals(1, sections.now.size)
        assertEquals(3, sections.next.size)
    }

    // --- Friends ----------------------------------------------------------------------------------------------------

    @Test fun `who can be woken up`() {
        assertEquals(CanWake.NONE, canWake(null))
        assertEquals(CanWake.NOW, canWake(Samples.terms()))
        assertEquals(CanWake.ASK, canWake(Samples.terms(ask = true)))
        assertEquals(CanWake.ASK, canWake(Samples.terms(wakeNow = false)))
    }

    @Test fun `what can be expected before sending`() {
        fun of(time: String, days: Set<Int> = emptySet(), text: Boolean = false, terms: app.ringawake.sync.Terms? = Samples.terms(), mine: List<app.ringawake.sync.Outgoing> = emptyList()) =
            expect(terms, tomorrow, time, days, text, mine, CLOCK)
        assertEquals(listOf(Expectation.Rings), of("06:30"))
        assertEquals(listOf(Expectation.Outside), of("23:00"))
        // The end is not included.
        assertEquals(listOf(Expectation.Outside), of("22:00"))
        assertEquals(listOf(Expectation.Asks), of("06:30", terms = Samples.terms(ask = true)))
        assertEquals(listOf(Expectation.Repeats), of("06:30", setOf(1)))
        assertEquals(listOf(Expectation.NoPermission), of("06:30", terms = null))
        assertTrue(Expectation.NoText in of("06:30", text = true, terms = Samples.terms(text = false)))
        assertTrue(Expectation.TooClose("06:25") in of("06:30", mine = listOf(Samples.sent("a", "beto", AlarmState.STORED, "06:25"))))
        assertTrue(Expectation.DayFull(3) in of("12:00", mine = listOf("06:00", "07:00", "08:00").map { Samples.sent(it, "beto", AlarmState.STORED, it) }))
    }

    @Test fun `nobody repeats a color while there is one free, and newcomers change nobody's`() {
        val people = List(PALETTE) { "person$it" }
        val colors = colorsOf(people)
        assertEquals(PALETTE, colors.values.toSet().size)
        assertEquals(colors, colorsOf(people + "later").filterKeys { it != "later" })
    }

    @Test fun `the book survives the disk, and a broken one is empty`() {
        val book = Book().rename("ana", " Anita ").phone("ana", "999").save(Group("g", "Clase", listOf("ana", "beto")))
        assertEquals(book, Book.decode(book.encode()))
        assertEquals("Anita", book.names["ana"])
        assertEquals(Book(), Book.decode("{broken"))
        assertEquals(listOf("beto"), book.forget("ana").groups.single().people)
        assertTrue(book.forget("ana").run { names.isEmpty() && phones.isEmpty() })
    }

    @Test fun `only what allows more asks for the finger`() {
        val usual = Settings()
        assertTrue(widens(null, usual))
        assertFalse(widens(usual, usual.copy(startMin = 360, nowPerDay = 1, wakeNow = false)))
        assertTrue(widens(usual, usual.copy(startMin = 240)))
        assertTrue(widens(usual, usual.copy(speakText = true)))
        assertTrue(widens(usual.copy(mode = app.ringawake.sync.Mode.ASK), usual))
        // Crossing midnight: it is not a smaller range.
        assertTrue(widens(usual, usual.copy(startMin = 1320, endMin = 300)))
    }

    @Test fun `what a friend may do, in one line`() {
        assertEquals("Ahora y a una hora, 05:00 a 22:00", allowText(Samples.ANA, CLOCK, 0))
        assertEquals("Sin permiso", allowText(Samples.BETO, CLOCK, 0))
        assertEquals("En pausa", allowText(Samples.ANA, CLOCK, FOREVER))
        assertTrue("celular nuevo" in allowText(Samples.ANA.copy(suspended = true), CLOCK, 0))
    }

    // --- Own alarms --------------------------------------------------------------------------------------------------

    @Test fun `the next one`() {
        val next = FULL.next()!!
        assertEquals("Clase de Redes", next.name)
        assertEquals(Next.Kind.REPEATED, next.kind)
        assertEquals("Clase de Redes, lun a vie", FULL.lineOf(Samples.NETWORKS))
        assertNull(Samples.EMPTY.next())
    }

    @Test fun `a day that passed cannot be chosen, and one that comes can`() {
        val form = Form(time = "06:30")
        assertNull(FULL.obstacle(form))
        assertNull(FULL.obstacle(form.copy(date = "2027-01-05")))
        assertEquals("Sonará el martes 5 de enero a las 06:30, en 6 días", FULL.ringsText(form.copy(date = "2027-01-05")))
        assertEquals("Elige para quién es.", FULL.obstacle(form.copy(me = false)))
        for (who in listOf(form, form.copy(me = false, friends = listOf("beto")))) assertEquals("Ese día y hora ya pasaron. Elige otro día.", FULL.obstacle(who.copy(date = "2026-12-29")))
        // The first day of one that repeats may be long ago.
        assertNull(FULL.obstacle(form.copy(date = "2026-12-01", weekdays = setOf(1))))
    }

    @Test fun `the line of an own alarm says its day`() {
        val own = app.ringawake.core.OwnAlarm("x", "07:00", date = "2027-01-04")
        assertEquals("Solo el lunes 4 de enero", FULL.lineOf(own))
        assertEquals("Una vez", FULL.lineOf(own.copy(enabled = false, date = "2026-12-01")))
        assertEquals("Cada lunes, desde el lunes 4 de enero", FULL.lineOf(own.copy(weekdays = setOf(1))))
    }

    @Test fun `what was being written survives the process`() {
        val form = Samples.FORM.copy(outgoing = Samples.sent("a", "beto", AlarmState.STORED, "07:00"), date = "2027-01-05", style = app.ringawake.core.Style(tone = "bells", volume = 60))
        assertEquals(form, Json.decodeFromString(Form.serializer(), Json.encodeToString(Form.serializer(), form)))
    }

    @Test fun `the button says what it will do`() {
        val form = Form(time = "06:30")
        assertEquals("Guardar", FULL.saveText(form))
        assertEquals("Guardar para los dos", FULL.saveText(form.copy(friends = listOf("beto"))))
        assertEquals("Enviar a Beto", FULL.saveText(form.copy(me = false, friends = listOf("beto"))))
        assertEquals("Proponer a Lucía", FULL.saveText(form.copy(me = false, friends = listOf("lucia"))))
        assertEquals("Proponer a Beto", FULL.saveText(form.copy(me = false, friends = listOf("beto"), weekdays = setOf(1))))
    }

    @Test fun `the log says what happened and why not`() {
        val lines = FULL.past().flatMap { it.second }
        assertEquals("Ana te despertó", lines[0].title)
        assertTrue("sonó a su hora" in lines[1].text)
        assertEquals("Diego quiso despertarte", lines[2].title)
        assertTrue(lines[3].missed && "apagado" in lines[3].text)
    }

    // --- Alarm screen ---------------------------------------------------------------------------------------------------

    @Test fun `an alarm of a friend is said with its whole minute`() {
        val seven = java.time.Instant.parse("2026-12-30T12:00:00Z").toEpochMilli()
        for (off in listOf(-29_000L, -604L, 0L, 604L, 29_000L)) assertEquals("07:00", Clock(now, Samples.ZONE).time(wholeMinute(seven + off)))
    }

    @Test fun `less than three days are told with their hours`() {
        val hour = 3_600_000L
        assertEquals(listOf("23 h 30 min", "1 día", "1 día 15 h", "2 días", "2 días 1 h", "3 días"), listOf(23 * hour + hour / 2, 24 * hour, 39 * hour - 1, 48 * hour, 49 * hour, 72 * hour).map(::span))
    }

    private fun face(mode: Mode, sender: String? = "ana", locked: Boolean = true, known: Boolean = true, until: Long? = now + 300_000) = faceOf(
        Samples.scene(mode, sender, until), Clock(now, Samples.ZONE), locked, { if (known) "Ana" else null }, { if (known) if (sender == null) "Clase de Redes" else "secreto" else null }, { 0 },
    )

    @Test fun `without the first unlock there is no name and no message`() {
        val face = face(Mode.RINGING, known = false)
        assertEquals("Alguien de tus amigos quiere despertarte", face.title)
        assertNull(face.text)
        assertEquals("Silenciar a esta persona hasta mañana", face.mute)
        assertEquals("Alarma", face(Mode.RINGING, null, known = false).title)
    }

    @Test fun `on the locked phone one sees who it is, but not what they wrote`() {
        val locked = face(Mode.RINGING)
        assertEquals("Ana quiere despertarte", locked.title)
        assertEquals(listOf<String?>("Ana"), locked.people.map { it.first })
        assertFalse("secreto" in locked.toString())
    }

    @Test fun `in a call it says when it will sound`() {
        assertEquals("Estás en una llamada. Sonará en 2 min aunque siga", face(Mode.HELD, until = now + 120_000).foot)
        assertNull(face(Mode.HELD, null).snooze)
    }

    @Test fun `the message waits until the phone is unlocked`() {
        assertFalse("secreto" in face(Mode.RINGING).text!!)
        assertEquals("«secreto»", face(Mode.RINGING, locked = false).text)
    }

    @Test fun `snoozing is only for one's own`() {
        assertNull(face(Mode.RINGING).snooze)
        assertEquals(10, face(Mode.RINGING, null).snooze)
        assertNull(face(Mode.RINGING, null).mute)
        assertEquals("Clase de Redes", face(Mode.RINGING, null).title)
    }

    @Test fun `after turning it off it says when it will ask`() {
        assertEquals("Si no confirmas, te preguntaremos en 5 min", face(Mode.WAITING).foot)
        assertEquals("Si no respondes en 60 s, volverá a sonar", face(Mode.CHECKING, until = now + 60_000).foot)
    }

    // --- The rest ---------------------------------------------------------------------------------------------------------

    @Test fun `an answer that did not come is never taken as sent or as not sent`() {
        assertTrue("no sabemos" in problemText(Answer.Offline(true), CLOCK)!!)
        assertTrue("no se envió nada" in problemText(Answer.Offline(false), CLOCK)!!)
        assertNull(problemText(Answer.Done(Unit), CLOCK))
        assertTrue("no entiende" in problemText(Answer.Refused("from_the_future"), CLOCK)!!)
    }

    @Test fun `what is already right is not asked for`() {
        val world = Samples.ALONE.copy(checks = Samples.BROKEN)
        assertEquals(Start.NOTIFICATIONS, world.after(Start.HELLO))
        assertEquals(Start.BATTERY, world.after(Start.NOTIFICATIONS))
        assertEquals(Start.BRAND, world.after(Start.BATTERY))
        assertEquals("Notificaciones", world.worst()!!.name)
        assertEquals(Start.BRAND, Samples.ALONE.after(Start.HELLO))
    }

    @Test fun `only what matters interrupts`() {
        assertNull(toldOf(News.Status("a", "ana", "Ana", AlarmState.RINGING), { null }))
        val late = toldOf(News.Status("a", "ana", "Ana", AlarmState.LATE), { "Anita" })!!
        assertTrue(late.urgent)
        assertEquals("Anita", late.title)
        assertEquals(Route.Track("a"), late.to)
    }

    @Test fun `whoever invited is told that the number is missing`() {
        val told = toldOf(News.Confirm("ines", "Inés"), { null })!!
        assertEquals("Inés aceptó tu invitación", told.title)
        assertEquals("Confirma el número que te diga.", told.text)
        assertEquals(Route.Confirm("ines"), told.to)
    }

    @Test fun `a route goes to a notification and comes back`() {
        for ((route, _) in Samples.SCREENS.values) assertEquals(route, decode(encode(route)))
        assertNull(decode("{}"))
        assertNull(decode("nothing"))
    }

    @Test fun `a QR is read back`() {
        val text = "https://ringawake.example/i#f_AAAAAAAAAAAAAAAAAAAAAA"
        val size = 240
        val stride = 256
        val cells = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        val bytes = ByteArray(stride * size) { i -> if (i % stride < size && cells[i % stride, i / stride]) 0 else -1 }
        assertEquals(text, decodeQr(bytes, stride, size, size))
        assertNull(decodeQr(ByteArray(stride * size), stride, size, size))
        assertNull(decodeQr(ByteArray(10), stride, size, size))
    }

    @Test fun `without a friend the rest of the world still has a name for them`() {
        assertEquals("Alguien que ya no está en tu lista", FULL.nameOf("nobody"))
        assertEquals("Anita", FULL.copy(book = Book(mapOf("ana" to "Anita"))).nameOf("ana"))
        assertEquals(emptyList<Any>(), FULL.account { copy(friends = emptyList()) }.account.friends)
    }
}
