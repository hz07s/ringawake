package app.ringawake

import android.app.KeyguardManager
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.ringawake.core.Alarm
import app.ringawake.core.AlarmEngine
import app.ringawake.core.MINUTE
import app.ringawake.core.OwnAlarm
import app.ringawake.core.PutResult
import app.ringawake.core.SECOND
import app.ringawake.core.Style
import app.ringawake.core.Wake
import app.ringawake.logic.Book
import app.ringawake.logic.Clock
import app.ringawake.logic.Form
import app.ringawake.logic.Looking
import app.ringawake.logic.Remote
import app.ringawake.logic.Said
import app.ringawake.logic.TEST
import app.ringawake.logic.Waking
import app.ringawake.logic.World
import app.ringawake.logic.dayOf
import app.ringawake.logic.list
import app.ringawake.logic.nextRing
import app.ringawake.logic.obstacle
import app.ringawake.logic.problemText
import app.ringawake.logic.reasonText
import app.ringawake.logic.small
import app.ringawake.logic.wholeMinute
import app.ringawake.ring.DeviceGuide
import app.ringawake.ring.Diagnosis
import app.ringawake.ring.RingController
import app.ringawake.ring.Screen
import app.ringawake.ring.Tone
import app.ringawake.sync.Account
import app.ringawake.sync.Answer
import app.ringawake.sync.Connection
import app.ringawake.sync.Draft
import app.ringawake.sync.Links
import app.ringawake.sync.Stage
import app.ringawake.sync.State
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** What only an activity can do. */
sealed interface Effect {
    data object AskNotifications : Effect
    data class OpenSettings(val screen: Screen) : Effect
    data object OpenLockSettings : Effect
    data object PickTone : Effect

    /** Null: silence. */
    data class Sample(val style: Style?) : Effect
    data object PickPhone : Effect
    data class Share(val text: String) : Effect
    data class Copy(val text: String) : Effect
    data class Dial(val number: String) : Effect
}

fun encode(route: Route): String = Json.encodeToString(Route.serializer(), route)
fun decode(text: String?): Route? = try {
    text?.let { Json.decodeFromString(Route.serializer(), it) }
} catch (_: SerializationException) {
    null
} catch (_: IllegalArgumentException) {
    null
}

/** From the first screen, going back leaves the app, and that is of the system. From another tab one goes first to the alarms. */
fun canGoBack(stack: List<Route>) = stack.size > 1 || stack.last() != Route.Alarms && stack.last() != Route.Welcome

/**
 * Joins the screens with `RingController` and `Account`, and nothing else: whether something rings is decided there. What restricts
 * goes to `ring`, at once; what asks or allows more goes to the account.
 */
class Model(application: android.app.Application, private val saved: SavedStateHandle) : AndroidViewModel(application) {
    private val app = application as App
    private val ring = RingController.of(app)
    private val account: Account? = app.sync?.account
    private val _stack = MutableStateFlow(restore())

    /** The last one is the one on screen. */
    val stack: StateFlow<List<Route>> = _stack.asStateFlow()

    private val _world = MutableStateFlow(
        World(
            clock = clock(), taste = app.prefs.taste.value, book = app.prefs.book, account = account?.state?.value ?: State(Stage.NONE), hasServer = account != null, web = BuildConfig.WEB, push = app.hasPush,
            guide = DeviceGuide.of(Build.MANUFACTURER, "RingAwake"), screenLock = lock(), scene = ring.scene.value, form = draft(),
        ),
    )
    val world: StateFlow<World> = _world.asStateFlow()

    private val _effects = Channel<Effect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    /** The last own alarm that was deleted, while it can come back. */
    private var deleted: Pair<OwnAlarm, String?>? = null

    /** What left without an answer: repeating the same one does not do it twice. Only while one stays where it was sent from. */
    private class Doubt(val from: Route, val key: Any, val draft: Draft)
    private var doubtful: Doubt? = null

    /** How many forms were opened: an answer that arrives late must not close another one. */
    private var forms = 0
    private var login: Job? = null

    init {
        viewModelScope.launch { app.prefs.taste.collect { taste -> _world.update { it.copy(taste = taste, clock = clock()) } } }
        viewModelScope.launch { ring.scene.collect { scene -> _world.update { it.copy(scene = scene, clock = clock()) } } }
        viewModelScope.launch { ring.changes.collect { readRing() } }
        if (account != null) {
            viewModelScope.launch { account.state.collect(::accountChanged) }
            viewModelScope.launch { account.connection.collect { now -> _world.update { it.copy(online = now != Connection.OFFLINE) } } }
        }
        // What is being written comes back if the system closes the app meanwhile.
        viewModelScope.launch { _world.map { it.form }.distinctUntilChanged().collect { form -> saved[FORM] = form?.let { Json.encodeToString(Form.serializer(), it) } } }
        viewModelScope.launch {
            _stack.collect {
                saved[STACK] = Json.encodeToString(ListSerializer(Route.serializer()), it)
                app.notify.looked(it.last())
                if (doubtful?.from !in it) doubtful = null
            }
        }
        if (!app.prefs.taste.value.welcomed && _stack.value.size == 1) _stack.value = listOf(Route.Welcome)
    }

    private fun clock() = Clock(ring.state.now(), ring.state.zone(), app.prefs.taste.value.hours24)
    private fun lock() = app.getSystemService(KeyguardManager::class.java).isDeviceSecure

    private fun draft(): Form? = try {
        saved.get<String>(FORM)?.let { Json.decodeFromString(Form.serializer(), it) }
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun restore(): List<Route> = try {
        saved.get<String>(STACK)?.let { Json.decodeFromString(ListSerializer(Route.serializer()), it) }
            ?.takeWhile { it != Route.Alarm || saved.contains(FORM) }?.ifEmpty { null }
    } catch (_: IllegalArgumentException) {
        null
    } ?: listOf(Route.Alarms)

    /** While the app is on screen. */
    suspend fun live() {
        val sync = app.sync ?: return
        sync.account.state.map { it.stage }.distinctUntilChanged().collectLatest { if (it == Stage.OPEN) sync.watch() }
    }

    /** The hours that are left, and what is about to expire. Enough for minutes; the countdown of an alarm has its own screen. */
    suspend fun tick() {
        while (true) {
            _world.update { it.copy(clock = clock()) }
            delay(TICK)
        }
    }

    /** On coming back, perhaps from the settings of the phone. */
    fun resumed(asksNotifications: Boolean) {
        _world.update { it.copy(asksNotifications = asksNotifications, screenLock = lock(), clock = clock()) }
        app.sync?.opened()
        ring.post {
            ring.boots.opened()
            // Whatever the system or the brand lost while the app was closed is set again now, and not in an hour.
            ring.tick(Wake.APP)
        }
        readRing()
        check()
    }

    private fun check() {
        viewModelScope.launch(Dispatchers.IO) {
            val checks = Diagnosis.run(app)
            _world.update { it.copy(checks = checks) }
        }
    }

    private fun readRing() = ring.post {
        val owns = ring.owns()
        val names = owns.mapNotNull { own -> ring.nameOf(own.id)?.let { own.id to it } }.toMap()
        val rows = ring.rows().map { if (it.alarm.local != null) it.copy(alarm = it.alarm.copy(at = wholeMinute(it.alarm.at))) else it }
        val old = rows.map { it.alarm.id.substringBefore('@') }.distinct().mapNotNull { id -> ring.nameOf(id)?.let { id to it } }
        val friends = ring.friendRings()
        val reachable = app.sync?.address() != null
        _world.update { it.copy(reachable = reachable, owns = owns, ownNames = names + old, rows = rows, friendRings = friends ?: it.friendRings, clock = clock()) }
    }

    private fun accountChanged(fresh: State) {
        val state = fresh.copy(incoming = fresh.incoming.map { if (it.now) it else it.copy(at = wholeMinute(it.at)) })
        val known = _world.value.account
        _world.update { it.copy(account = state, clock = clock()) }
        // Somebody took the invitation that is being shown: the number is what comes next.
        if (_stack.value.last() == Route.Invite) {
            state.linking.firstOrNull { link -> known.linking.none { it.person == link.person } }?.let { confirm(it.person) }
        }
        if (state.stage != Stage.OPEN) _world.update { it.copy(invite = Remote(), devices = Remote(), cards = emptyMap()) }
    }

    // --- Moving around ------------------------------------------------------------------------------------

    fun go(to: Route) {
        clean()
        _stack.update { if (to.isTab) listOf(to) else if (it.last() == to) it else it + to }
        if (to == Route.Checkup) check()
    }

    fun back() {
        val now = _stack.value
        if (!canGoBack(now)) return
        if (now.last() == Route.SignIn) login?.cancel()
        clean()
        _stack.value = if (now.size > 1) now.dropLast(1) else listOf(Route.Alarms)
    }

    /** Something ended there. If one is no longer there, nobody is moved. */
    private fun leave(from: Route) {
        val rest = _stack.value.takeWhile { it != from }
        if (rest.size == _stack.value.size) return
        clean()
        _stack.value = rest.ifEmpty { listOf(Route.Alarms) }
    }

    private fun leaveForm(number: Int) { if (number == forms) leave(Route.Alarm) }

    private fun openForm(form: Form) {
        forms++
        _world.update { it.copy(form = form) }
        go(Route.Alarm)
    }

    private fun replace(to: Route) {
        clean()
        _stack.update { it.dropLast(1) + to }
    }

    /** The invitation is used up: going back does not return to it nor to its code. */
    private fun confirm(person: String) {
        clean()
        _stack.update { now -> now.dropLastWhile { it is Route.Invitation || it == Route.EnterCode || it == Route.Scan || it == Route.Invite }.ifEmpty { listOf(Route.Friends) } + Route.Confirm(person) }
    }

    private fun clean() {
        hush()
        _world.update { it.copy(problem = null, waking = Waking()) }
    }

    private fun say(text: String, undo: Boolean = false) = _world.update { it.copy(said = Said(text, System.nanoTime(), undo)) }

    // --- Doing -----------------------------------------------------------------------------------------------

    fun act(what: Do) {
        val now = _world.value
        val prefs = app.prefs
        when (what) {
            is Do.Go -> go(what.to)
            Do.Back -> back()
            is Do.Heard -> _world.update { if (it.said?.id == what.id) it.copy(said = null) else it }
            Do.ClearProblem -> _world.update { it.copy(problem = null) }

            is Do.SetTaste -> {
                prefs.save(what.taste)
                if (what.taste.welcomed && _stack.value.last() == Route.Welcome) _stack.value = listOf(Route.Alarms)
            }
            Do.AskNotifications -> { prefs.askedNotifications = true; send(Effect.AskNotifications) }
            is Do.OpenSettings -> send(Effect.OpenSettings(what.screen))
            Do.OpenLockSettings -> send(Effect.OpenLockSettings)
            Do.CheckAgain -> check()
            Do.TryRinging -> disk({
                val at = ring.state.now() + 10 * SECOND
                ring.put(Alarm("$TEST$at", at, group = AlarmEngine.NAP, style = now.taste.style.copy(rampMs = 0), insistence = now.taste.insistence.copy(rounds = 1, checks = 0, snoozeMs = 0)))
            })
            is Do.Sample -> sample(what.style)
            Do.PickTone -> { hush(); send(Effect.PickTone) }

            Do.StopRinging -> ring.stop()
            Do.ImAwake -> ring.awake()

            is Do.NewAlarm -> {
                openForm(Form(time = "07:00", me = what.me, friends = what.friends, style = now.taste.style, insistence = now.taste.insistence))
            }
            is Do.EditOwn -> {
                val own = now.owns?.firstOrNull { it.id == what.id } ?: return
                openForm(Form(own = own.id, time = own.time, weekdays = own.weekdays, date = own.date, name = now.ownNames[own.id].orEmpty(), style = own.style, insistence = own.insistence))
            }
            is Do.EditSent -> {
                val alarm = now.outgoing(what.alarm) ?: return
                openForm(
                    Form(
                        outgoing = alarm, time = alarm.localTime ?: return, weekdays = alarm.repeat?.weekdays?.toSet().orEmpty(), date = alarm.date, me = false, friends = listOf(alarm.to),
                        text = alarm.text.orEmpty(), keepsText = alarm.hasText && alarm.text == null,
                    ),
                )
            }
            is Do.Change -> _world.update { it.copy(form = what.form, problem = null) }
            Do.SaveForm -> saveForm()
            is Do.Enable -> now.owns?.firstOrNull { it.id == what.id }?.let { own ->
                disk({ keep(own.copy(enabled = what.on, skip = null), now.ownNames[own.id]) }) { kept ->
                    if (kept == Kept.PASSED) act(Do.EditOwn(own.id))
                    if (kept == Kept.PASSED) say("Ese día y hora ya pasaron: elige otro día") else if (what.on) sayKept(kept, own)
                }
            }
            is Do.Skip, is Do.SkipFriend -> disk({ ring.skipNext(if (what is Do.Skip) what.id else (what as Do.SkipFriend).alarm) })
            is Do.Unskip -> disk({ ring.unskip(what.id) })
            is Do.Delete -> delete(what.id)
            Do.UndoDelete -> deleted?.let { (own, name) ->
                deleted = null
                _world.update { it.copy(said = null) }
                disk({ ring.save(own, name) })
            }
            is Do.Nap -> {
                if (now.busy) return
                val at = ring.state.now() + what.minutes * MINUTE
                diskOnce({ ring.nap(what.minutes * MINUTE, now.taste.style, now.taste.insistence) }) { put ->
                    leave(Route.Nap)
                    say(if (put == PutResult.NOT_SCHEDULED) NOT_ALLOWED else "Sonará a las ${now.clock.time(at)}")
                }
            }
            is Do.EndNap -> disk({ ring.delete(what.id) })
            is Do.SetSound -> when (what.of) {
                Route.Sound.Of.FORM -> _world.update { it.copy(form = it.form?.copy(style = what.style, insistence = what.insistence)) }
                Route.Sound.Of.MINE -> prefs.save(now.taste.copy(style = what.style, insistence = what.insistence))
                Route.Sound.Of.FRIENDS -> {
                    _world.update { it.copy(friendRings = what.style to what.insistence) }
                    disk({ ring.setFriendRings(what.style, what.insistence) })
                }
            }

            is Do.TryTone -> viewModelScope.launch(Dispatchers.IO) {
                val works = Tone.works(app, what.tone)
                _world.update { it.copy(lostTone = if (works) null else what.tone) }
            }

            is Do.Accept -> ask { accept(what.alarm).done { leave(Route.Incoming(what.alarm)); say("Aceptada. Sonará en este celular") } }
            is Do.Decline -> disk({ ring.decline(what.alarm) }) { leave(Route.Incoming(what.alarm)); say("Quitada de este celular") }
            is Do.UnskipFriend -> ask { unskip(what.alarm) }

            is Do.LookAt -> look(what.people)
            is Do.WakeNow -> wake(what.people, what.text)
            is Do.Cancel -> cancel(what.alarms)
            is Do.Call -> now.book.phones[what.person].let { if (it != null) send(Effect.Dial(it)) else _world.update { w -> w.copy(calling = what.person) } }
            Do.EndCall -> _world.update { it.copy(calling = null) }
            is Do.SetPhone -> book { phone(what.person, what.number) }
            is Do.PickPhone -> { saved[PICKING] = what.person; send(Effect.PickPhone) }

            is Do.SignUp -> ask { create(what.name).done { leaveEntry(); say("Cuenta creada") } }
            Do.StartSignIn -> startSignIn()
            is Do.Rename -> ask { rename(what.name) }
            Do.SignOut -> ask { signOut().done { say("Sesión cerrada en este celular") } }
            Do.DeleteAccount -> ask { delete().done { book { Book() }; say("Cuenta borrada") } }
            Do.UnderstoodClosed -> { viewModelScope.launch { account?.understood() } }
            Do.Refresh -> app.sync?.opened()
            Do.LoadDevices -> loadDevices()
            is Do.CloseDevice -> ask { closeDevice(what.device).done { say("Sesión cerrada"); loadDevices() } }
            is Do.Read -> read(what.text)
            Do.ApproveLogin -> now.approving?.let { looking -> ask { approveLogin(looking.secret).done { act(Do.ForgetLogin); say("Cuenta abierta en el otro aparato") } } }
            Do.ForgetLogin -> _world.update { it.copy(approving = null, problem = null) }
            is Do.SetRepeatChanges -> ask { setRepeatChanges(what.value) }
            is Do.SetNowTotal -> ask { setNowTotalPerDay(what.most) }

            is Do.MakeInvite -> makeInvite(what.again)
            Do.RenewQr -> renewQr()
            is Do.CancelInvite -> ask { cancelInvite(what.invite).done { _world.update { if (it.invite.value?.invite == what.invite) it.copy(invite = Remote()) else it } } }
            is Do.Share -> send(Effect.Share(what.text))
            is Do.Copy -> send(Effect.Copy(what.text))
            is Do.LookInvitation -> lookInvitation(what.secret)
            is Do.AcceptInvitation -> ask { acceptInvite(what.secret, what.allow).done { confirm(it.person) } }
            is Do.Confirm -> ask { confirm(what.person, what.number, what.allow) }

            is Do.Allow -> {
                val limits = now.friend(what.person)?.iAllow?.let(what.settings::limitsFrom)
                if (limits == null) ask { allow(what.person, what.settings).done { leave(Route.Allow(what.person)); say("Permiso guardado") } }
                // Only less: it rules here from now on, also without a network.
                else disk({ ring.limit(what.person, limits) }) { leave(Route.Allow(what.person)); say("Permiso reducido en este celular") }
            }
            is Do.Renew -> ask { renew(what.person).done { say("Permiso renovado") } }
            is Do.Trust -> ask { trust(what.person) }
            is Do.Resume -> ask { resume(what.person) }
            Do.ResumeAll -> ask { resumeAll() }

            is Do.Pause -> disk({ ring.pause(what.person, what.until) })
            is Do.PauseAll -> disk({ ring.pauseAll(what.until) })
            Do.CutAll -> disk({ ring.cutAll() }) { say("Nadie puede despertarte hasta que quites la pausa") }
            is Do.Revoke -> disk({ ring.revoke(what.person) }) { say("${now.nameOf(what.person)} ya no puede despertarte") }
            is Do.Unlink -> disk({ ring.unlink(what.person) }) { gone(what.person) }
            is Do.Block -> disk({ ring.block(what.person) }) { gone(what.person) }
            is Do.Unblock -> ask { unblock(what.person) }

            is Do.Nickname -> book { rename(what.person, what.name) }
            is Do.SaveGroup -> { book { save(what.group) }; back() }
            is Do.RemoveGroup -> { book { remove(what.id) }; back() }
            is Do.ReadNotice -> ask { readNotice(what.notice) }
        }
    }

    private fun send(effect: Effect) { _effects.trySend(effect) }

    private fun book(change: Book.() -> Book) {
        app.prefs.book = app.prefs.book.change()
        _world.update { it.copy(book = app.prefs.book) }
    }

    private fun gone(person: String) {
        book { forget(person) }
        if (_stack.value.last() == Route.Person(person)) go(Route.Friends)
    }

    /** One thing at a time with the server, and what goes wrong is said where one is looking. */
    private fun ask(block: suspend Account.() -> Answer<*>) {
        val account = account ?: return
        if (_world.value.busy) return
        _world.update { it.copy(busy = true, problem = null) }
        viewModelScope.launch {
            try {
                val problem = problemText(account.block(), clock())
                if (problem != null) _world.update { it.copy(problem = problem) }
            } finally {
                _world.update { it.copy(busy = false) }
            }
        }
    }

    private inline fun <T> Answer<T>.done(then: (T) -> Unit): Answer<T> = also { if (it is Answer.Done) then(it.value) }

    private fun sample(style: Style?) {
        send(Effect.Sample(style))
    }

    private fun hush() { if (_world.value.sampling != null) send(Effect.Sample(null)) }

    /** Null: it went quiet. */
    fun sampled(tone: String?) = _world.update { it.copy(sampling = tone) }
    fun unheard() = say("Ahora no se puede escuchar ese tono")

    /** On the disk of this phone. Nothing is taken as done before it is, and if it cannot be done it is said. */
    private fun <T> disk(block: () -> T, then: (T) -> Unit = {}) = disk(block, {}, then)

    private fun <T> disk(block: () -> T, always: () -> Unit, then: (T) -> Unit) = ring.post {
        val result = runCatching(block)
        viewModelScope.launch {
            always()
            result.fold(then) { if (_stack.value.last() == Route.Alarm) _world.update { it.copy(problem = NOT_SAVED) } else say(NOT_SAVED) }
        }
    }

    /** The button waits meanwhile: two quick presses would do it twice. */
    private fun <T> diskOnce(block: () -> T, then: (T) -> Unit) {
        _world.update { it.copy(busy = true, problem = null) }
        disk(block, { _world.update { it.copy(busy = false) } }, then)
    }

    private enum class Kept { RINGS, PASSED, NOT_ALLOWED }

    private fun keep(own: OwnAlarm, name: String?): Kept = when {
        !ring.save(own, name) -> Kept.PASSED
        own.enabled && ring.rows().any { it.alarm.id == own.id && it.trace.scheduledAt == null } -> Kept.NOT_ALLOWED
        else -> Kept.RINGS
    }

    private fun sayKept(kept: Kept, own: OwnAlarm) {
        val clock = clock()
        say(if (kept == Kept.NOT_ALLOWED) NOT_ALLOWED else "Sonará ${clock.moment(clock.nextRing(own.time, own.weekdays, own.date))}")
    }

    private fun delete(id: String) {
        val own = _world.value.owns?.firstOrNull { it.id == id } ?: return
        val name = _world.value.ownNames[id]
        val number = forms
        disk({ ring.delete(id) }) {
            deleted = own to name
            leaveForm(number)
            say("Alarma borrada", undo = true)
        }
    }

    private fun saveForm() {
        val now = _world.value
        val form = now.form ?: return
        if (now.busy || now.obstacle(form) != null) return
        if (form.outgoing != null) return edit(form)
        if (!form.me) return sendForm(form, mine = false)
        val old = now.owns?.firstOrNull { it.id == form.own }
        // Changed: a day that was skipped may no longer be the next one.
        val own = OwnAlarm(form.own ?: UUID.randomUUID().toString(), form.time, form.weekdays, true, form.style, form.insistence, old?.skip?.takeIf { old.time == form.time && old.weekdays == form.weekdays }, form.date)
        val number = forms
        diskOnce({ keep(own, form.name) }) { kept ->
            if (kept == Kept.PASSED) {
                // Trying again must not make another one.
                if (number == forms) _world.update { it.copy(form = it.form?.copy(own = own.id), problem = "Tu alarma quedó guardada, pero apagada: ese día y hora ya pasaron.") }
            } else if (form.friends.isEmpty()) {
                leaveForm(number)
                sayKept(kept, own)
            } else sendForm(form, mine = true)
        }
    }

    /** `mine`: one's own was just saved, so trying again with friends must not make another one. */
    private fun sendForm(form: Form, mine: Boolean) {
        val now = _world.value
        val number = forms
        val rest = form.copy(me = false)
        _world.update { it.copy(form = rest) }
        val text = form.text.trim()
        val key = listOf(form.friends, now.dayOf(form), form.time, form.weekdays, text)
        val draft = doubtful?.takeIf { it.key == key }?.draft
            ?: Draft.at(form.friends, now.dayOf(form).toString(), form.time, text.ifEmpty { null }, form.weekdays.ifEmpty { null })
        ask {
            val answer = send(draft)
            doubtful = if (answer is Answer.Offline && answer.maybeSent && number == forms) Doubt(Route.Alarm, key, draft) else null
            if (answer is Answer.Done) {
                val refused = answer.value.filter { it.alarm == null }.associate { it.to to reasonText(it.reason, now = false) }
                if (refused.isEmpty()) {
                    leaveForm(number)
                    say(if (mine) "La tuya está guardada, y la de ${list(form.friends.map(now::nameOf))} se envió" else "Alarma enviada")
                } else {
                    val left = form.friends.filter { it in refused }
                    if (number == forms) _world.update { it.copy(form = rest.copy(friends = left, refused = refused)) }
                }
            } else if (mine) say("La tuya está guardada")
            answer
        }
    }

    private fun edit(form: Form) {
        val now = _world.value
        val alarm = form.outgoing ?: return
        val number = forms
        val text = if (form.keepsText) null else form.text.trim()
        ask {
            val answer = edit(alarm, now.dayOf(form).toString(), form.time, text, form.weekdays.ifEmpty { null })
            if (answer is Answer.Done) {
                leaveForm(number)
                say("Cambio enviado. Hasta que su celular lo confirme, puede sonar a la hora anterior")
            }
            // It changed meanwhile: the next try starts from how it is now.
            if (answer is Answer.Refused && answer.current != null && number == forms) _world.update { it.copy(form = form.copy(outgoing = answer.current)) }
            answer
        }
    }

    private fun wake(people: List<String>, text: String) {
        val key = people to text
        val here = _stack.value.last()
        val draft = doubtful?.takeIf { it.key == key }?.draft ?: Draft.now(people, text.ifEmpty { null })
        val account = account ?: return
        if (_world.value.busy) return
        _world.update { it.copy(busy = true, waking = Waking()) }
        viewModelScope.launch {
            val answer = account.send(draft)
            val unsure = answer is Answer.Offline && answer.maybeSent
            val stayed = _stack.value.last() == here
            doubtful = if (unsure && stayed) Doubt(here, key, draft) else null
            if (answer is Answer.Done) {
                val sent = answer.value.mapNotNull { it.alarm }
                val refused = answer.value.filter { it.alarm == null }.associate { it.to to reasonText(it.reason, now = true) }
                _world.update { it.copy(waking = if (stayed) Waking(refused) else it.waking, busy = false) }
                val group = sent.firstOrNull()?.group
                if (sent.isNotEmpty() && !stayed) say("Enviada a ${list(sent.map { _world.value.nameOf(it.to) })}")
                else if (sent.isNotEmpty()) {
                    replace(if (sent.size > 1 && group != null) Route.TrackGroup(group) else Route.Track(sent[0].alarm))
                    if (refused.isNotEmpty()) say("No se envió a ${list(refused.keys.map(_world.value::nameOf))}: ${refused.values.first().small()}")
                }
            } else {
                // On the screen of somebody else it would be read as theirs.
                _world.update { it.copy(waking = if (stayed) Waking(problem = problemText(answer, clock()), maybeSent = unsure) else it.waking, busy = false) }
                if (!stayed) say("A ${list(people.map(_world.value::nameOf))}: ${problemText(answer, clock()).orEmpty().small()}")
            }
        }
    }

    private fun cancel(alarms: List<String>) {
        val account = account ?: return
        _world.update { it.copy(cancelling = it.cancelling + alarms, problem = null) }
        viewModelScope.launch {
            for (alarm in alarms) {
                val problem = problemText(account.cancel(alarm), clock())
                _world.update { it.copy(cancelling = it.cancelling - alarm, problem = problem ?: it.problem) }
            }
        }
    }

    private fun look(people: List<String>) {
        val account = account ?: return
        _world.update { it.copy(cards = it.cards.filterValues { card -> card != null }) }
        for (person in people) viewModelScope.launch {
            // Without an answer nothing is said of that phone, not what it said before.
            val card = (account.card(person) as? Answer.Done)?.value
            _world.update { it.copy(cards = it.cards + (person to card)) }
        }
    }

    // --- Linking and sessions ------------------------------------------------------------------------------------

    private fun leaveEntry() {
        val rest = _stack.value.dropLastWhile { it == Route.SignIn || it == Route.SignUp }
        _stack.value = if (rest.isEmpty() || rest == listOf(Route.Alarms)) listOf(Route.Friends) else rest
    }

    private fun startSignIn() {
        val account = account ?: return
        login?.cancel()
        _world.update { it.copy(login = Remote(loading = true)) }
        login = viewModelScope.launch {
            val started = account.startLogin()
            if (started !is Answer.Done) return@launch _world.update { it.copy(login = Remote(problem = problemText(started, clock()))) }
            _world.update { it.copy(login = Remote(started.value)) }
            val answer = account.waitLogin(started.value)
            _world.update { it.copy(login = Remote(problem = problemText(answer, clock()))) }
            if (answer is Answer.Done) { leaveEntry(); say("Cuenta abierta en este celular") }
        }
    }

    private fun loadDevices() {
        val account = account ?: return
        _world.update { it.copy(devices = it.devices.copy(loading = true, problem = null)) }
        viewModelScope.launch {
            val answer = account.devices()
            _world.update { it.copy(devices = Remote((answer as? Answer.Done)?.value ?: it.devices.value, problem = problemText(answer, clock()))) }
        }
    }

    private fun makeInvite(again: Boolean) {
        val account = account ?: return
        val old = _world.value.invite
        // The one that is there is still good while no one takes it.
        val usable = old.value?.takeIf { invite -> invite.expiresAt > ring.state.now() && _world.value.account.invites.any { it.invite == invite.invite } }
        if (old.loading || usable != null && !again) return
        _world.update { it.copy(invite = Remote(loading = true)) }
        viewModelScope.launch {
            val answer = account.invite()
            _world.update { it.copy(invite = Remote((answer as? Answer.Done)?.value, problem = problemText(answer, clock()))) }
        }
    }

    private fun renewQr() {
        val account = account ?: return
        val invite = _world.value.invite.value ?: return
        viewModelScope.launch {
            val answer = account.renewQr(invite.invite)
            _world.update {
                if (answer is Answer.Done) it.copy(invite = Remote(it.invite.value?.copy(qr = answer.value))) else it.copy(invite = Remote(problem = problemText(answer, clock())))
            }
        }
    }

    private fun lookInvitation(secret: String) {
        val account = account ?: return
        _world.update { it.copy(invitation = Looking(secret, Remote(loading = true)), problem = null) }
        viewModelScope.launch {
            val answer = account.openInvite(secret)
            _world.update { it.copy(invitation = Looking(secret, Remote((answer as? Answer.Done)?.value?.name, problem = problemText(answer, clock())))) }
        }
    }

    /** From the camera, the keyboard or the clipboard. */
    private fun read(text: String) {
        val found = Links.read(text)
        when {
            found == null -> _world.update { it.copy(problem = "Ese código no es de RingAwake.") }
            found.kind == Links.Kind.FRIEND -> if (_stack.value.any { it == Route.Elsewhere }) _world.update { it.copy(problem = "Ese código es para vincularse, no para abrir una cuenta.") } else replace(Route.Invitation(found.secret))
            // Only from the screen that explains what it means: a code to open the account never enters through the door of the invitations.
            _stack.value.none { it == Route.Elsewhere } -> _world.update { it.copy(problem = "Ese código es para abrir una cuenta, no para vincularse. Está en Ajustes, «Abrir en otro aparato».") }
            else -> inspectLogin(found.secret)
        }
    }

    private fun inspectLogin(secret: String) {
        val account = account ?: return
        while (_stack.value.last() != Route.Elsewhere) _stack.update { it.dropLast(1) }
        _world.update { it.copy(approving = Looking(secret, Remote(loading = true)), problem = null) }
        viewModelScope.launch {
            val answer = account.inspectLogin(secret)
            _world.update { it.copy(approving = Looking(secret, Remote((answer as? Answer.Done)?.value, problem = problemText(answer, clock())))) }
        }
    }

    // --- From outside ------------------------------------------------------------------------------------------------

    /** A link that was opened. One that opens accounts is not taken from outside: whoever sends it could want to enter in this one. */
    fun opened(link: String) {
        val found = Links.read(link) ?: return say("Ese enlace no es una invitación válida")
        if (found.kind == Links.Kind.FRIEND && account != null) go(Route.Invitation(found.secret))
    }

    fun picked(tone: String?) {
        val top = _stack.value.last() as? Route.Sound ?: return
        if (tone == null) return
        val now = _world.value
        val (style, insistence) = when (top.of) {
            Route.Sound.Of.FORM -> now.form?.let { it.style to it.insistence } ?: return
            Route.Sound.Of.MINE -> now.taste.style to now.taste.insistence
            Route.Sound.Of.FRIENDS -> now.friendRings
        }
        act(Do.SetSound(top.of, style.copy(tone = tone), insistence))
    }

    fun pickedPhone(number: String?) {
        val person = saved.remove<String>(PICKING) ?: return
        if (number == null) return
        act(Do.SetPhone(person, number))
        // It was to call.
        if (_world.value.calling == person) { act(Do.EndCall); send(Effect.Dial(number)) }
    }

    private companion object {
        const val STACK = "stack"
        const val FORM = "form"
        const val PICKING = "picking"
        const val TICK = 5_000L
        const val NOT_SAVED = "No se pudo guardar en este celular. Revisa que tenga espacio libre e inténtalo otra vez."
        const val NOT_ALLOWED = "Guardada, pero puede sonar tarde: falta permitir las alarmas exactas a RingAwake"
    }
}
