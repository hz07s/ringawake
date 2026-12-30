package app.ringawake.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.abs

/**
 * Decides what rings and when. Without Android on purpose: it is tested with a fake clock.
 *
 * Everything goes through [tick]: it moves forward what is due and programs what comes next. Calling it too often is
 * harmless, so whoever suspects that something changed (reboot, clock, time zone, update, a dead process, opening the
 * app) just calls it. The order never changes: save, program, show.
 *
 * Two clocks. One's own alarms follow that of the phone, right or wrong, because it is the one that is seen. Those of the
 * server follow the time of the server. On disk each alarm has the times of its own clock; what comes out of here for the
 * phone ([scene], [rows], what is programmed) is always in that of the phone.
 */
class AlarmEngine(
    private val store: AlarmStore,
    private val scheduler: AlarmScheduler,
    private val display: Display,
    private val env: Environment,
    private val aside: Aside = Aside.NONE,
) : Remote {
    /** Server minus phone. Only valid inside [change] and [read]. */
    private var offset = 0L
    private var news = false

    private fun Alarm.clock() = if (reported || sender != null) offset else 0L
    private fun nowOf(alarm: Alarm) = env.now() + alarm.clock()

    // --- What arrives ------------------------------------------------------------------------------

    /** Creates or edits. The same version twice, or an old one, does nothing. */
    override fun put(alarm: Alarm, wake: Wake, sure: Boolean, serverTime: Long): PutResult {
        val early = change { missed -> place(alarm, wake, sure, serverTime, missed) }
        if (early != null) return early
        val row = store.row(alarm.id)
        return if (row?.phase == Phase.PENDING && row.trace.scheduledAt == null) PutResult.NOT_SCHEDULED else PutResult.STORED
    }

    /** Null: saved. */
    private fun place(arrived: Alarm, wake: Wake, sure: Boolean, serverTime: Long, missed: MutableList<Row>): PutResult? {
        val alarm = arrived.mine()
        val known = store.row(alarm.id)
        if (known != null && (known.alarm.rev > alarm.rev || known.alarm.rev == alarm.rev && known.phase != Phase.PROPOSED)) return PutResult.DUPLICATE
        val now = maxOf(nowOf(alarm), serverTime)
        if (serverTime > 0) renew(alarm.sender, now, serverTime)
        val repeat = alarm.repeat
        val placed = if (repeat == null) alarm.placed() else alarm.next(now)
        val n = known?.n ?: 0
        if (placed == null || now >= placed.expiresAt) {
            missed += finish(Row(placed ?: alarm, n = n), Outcome.REFUSED, Reason.EXPIRED)
            return PutResult.EXPIRED
        }
        val refusal = refusal(placed, maxOf(now, placed.at)).takeIf { repeat == null || it == Reason.NO_PERMISSION }
        if (refusal != null) {
            if (!sure) return PutResult.DOUBTFUL
            finish(Row(placed, n = n), Outcome.REFUSED, refusal)
            return PutResult.REFUSED
        }
        store.put(Row(placed, n = n))
        advance(wake, missed)
        return null
    }

    /** What one sets for oneself from the web comes with a sender, like any other. */
    private fun Alarm.mine() = if (sender != null && sender == store.value(ME)) copy(sender = null) else this

    /** Using it renews one that ends when it is not used. The next answer of the server will bring the same. */
    private fun renew(sender: String?, now: Long, serverTime: Long) {
        val permission = store.permissions()[sender ?: return] ?: return
        if (permission.idle && now < permission.expiresAt) {
            store.setPermission(sender, permission.copy(expiresAt = maxOf(permission.expiresAt, serverTime + Permission.IDLE_LASTS)))
        }
    }

    private fun refusal(alarm: Alarm, at: Long): Reason? {
        val sender = alarm.sender ?: return null
        return when (Permissions.judge(store.permissions()[sender], paused(), alarm.kind, at, alarm.accepted, env.zone())) {
            Permissions.Verdict.RING -> null
            Permissions.Verdict.ASK, Permissions.Verdict.NO_PERMISSION -> Reason.NO_PERMISSION
            Permissions.Verdict.EXPIRED -> Reason.PERMISSION_ENDED
            Permissions.Verdict.PAUSED -> Reason.MUTED
            Permissions.Verdict.OUTSIDE_SCHEDULE -> Reason.OUTSIDE_SCHEDULE
        }
    }

    private fun propose(arrived: Alarm) {
        val alarm = arrived.mine()
        val known = store.row(alarm.id)
        if (known == null || alarm.rev > known.alarm.rev) store.put(Row(alarm.placed(), Phase.PROPOSED, nextAt = null, n = known?.n ?: 0))
    }

    /** It also remembers what it never knew: a creation that arrives after its cancellation must not ring. */
    override fun cancel(id: String, rev: Int) = change { _ -> remove(id, rev) }

    private fun remove(id: String, rev: Int) {
        val known = store.row(id)
        if (known != null && (rev < known.alarm.rev || rev == known.alarm.rev && known.phase == Phase.CLOSED)) return
        val row = known ?: Row(Alarm(id, env.now() + offset, reported = true), nextAt = null)
        finish(row.copy(alarm = row.alarm.copy(rev = rev)), Outcome.CANCELLED)
    }

    fun cancelGroup(group: String) = change { _ ->
        for (row in store.open()) if (row.alarm.group == group) finish(row, Outcome.CANCELLED)
    }

    // --- The state of the server -------------------------------------------------------------------

    override fun apply(state: RemoteState): Boolean = change { missed ->
        setClock(state.serverTime)
        if (state.seq < seqSaved()) return@change false
        state.me?.let { store.setValue(ME, it) }
        val settled = store.orders().isEmpty()
        if (settled) {
            for (sender in store.permissions().keys - state.permissions.keys) store.setPermission(sender, null)
            for ((sender, permission) in state.permissions) store.setPermission(sender, permission)
            store.setValue(PAUSED, state.allPausedUntil.takeIf { it > 0 }?.toString())
        }
        for ((action, alarm) in state.alarms) when (action) {
            RemoteAlarm.Action.REMOVE -> remove(alarm.id, alarm.rev)
            RemoteAlarm.Action.ASK -> propose(alarm)
            RemoteAlarm.Action.RING -> {
                if (settled) skipAsTold(alarm)
                place(alarm, Wake.MESSAGE, sure = true, serverTime = 0, missed)
            }
        }
        forget(state)
        obey()
        store.setValue(SEQ, state.seq.toString())
        true
    }

    /** The day that is skipped can change without a new version. */
    private fun skipAsTold(alarm: Alarm) {
        val row = store.row(alarm.id) ?: return
        val repeat = row.alarm.repeat ?: return
        val skip = alarm.repeat?.skip
        if (row.phase != Phase.PENDING || row.held || row.alarm.rev != alarm.rev || repeat.skip == skip) return
        val changed = row.alarm.copy(repeat = repeat.copy(skip = skip))
        store.put(row.at(changed.next(minOf(nowOf(alarm), changed.at - 1)) ?: changed))
    }

    /** What is not in the list no longer exists, unless it came in between or it has already started. */
    private fun forget(state: RemoteState) {
        val here = state.alarms.mapTo(HashSet()) { it.alarm.id }
        for (row in store.rows()) {
            if (!row.alarm.reported || row.alarm.id in here || row.alarm.seq > state.seq) continue
            val waits = row.phase == Phase.PROPOSED || row.phase == Phase.PENDING && !row.held && nowOf(row.alarm) < row.alarm.at
            if (waits) finish(row, Outcome.CANCELLED)
        }
    }

    /** Revoked or paused from another place, for example the web: what rings goes quiet, and it will not ask either (D44). */
    private fun obey() {
        val permissions = store.permissions()
        for (row in store.open()) {
            val sender = row.alarm.sender ?: continue
            if (!row.started) continue
            val permission = permissions[sender]
            if (permission == null || nowOf(row.alarm) < maxOf(permission.pausedUntil, paused())) end(row.stopped(), Outcome.STOPPED)
        }
    }

    override fun seq(): Long = seqSaved()
    private fun seqSaved() = store.value(SEQ)?.toLong() ?: 0

    override fun permissions(): Map<String, Permission> = store.permissions()
    override fun allPausedUntil(): Long = paused()
    private fun paused() = store.value(PAUSED)?.toLong() ?: 0

    /** Without a server that says it: the laboratory and the tests. */
    fun allow(sender: String, permission: Permission?) = change { _ -> store.setPermission(sender, permission) }

    override fun signedOut() = change { _ ->
        for (row in store.rows()) when {
            row.alarm.sender != null -> store.remove(row.alarm.id)
            // Set by oneself from the web: it still rings, and there is nobody to tell.
            row.alarm.reported -> store.put(row.moved(-row.alarm.clock()).let { it.copy(alarm = it.alarm.copy(reported = false)) })
        }
        for (sender in store.permissions().keys) store.setPermission(sender, null)
        store.removeEvents(store.events().map { it.seq })
        for (order in store.orders()) store.removeOrder(order.seq)
        store.setValue(PAUSED, null)
        store.setValue(SEQ, null)
        store.setValue(ME, null)
    }

    // --- Restrictions made here, without waiting for the network ------------------------------------

    /**
     * Silences that person until then (of the clock of the phone), or until it is removed. What rings goes quiet and what they had
     * set for before that end is discarded; what repeats only loses those days. They see the same as when it is turned off.
     */
    fun pause(sender: String, until: Long? = null) = change { _ ->
        val end = until?.plus(offset) ?: FOREVER
        store.permissions()[sender]?.let { store.setPermission(sender, it.copy(pausedUntil = maxOf(it.pausedUntil, end))) }
        silence(sender, end, gone = false)
        order(Order(Order.Type.PAUSE, sender, until?.plus(offset)))
    }

    /** The same with everybody. One's own alarms go on. */
    fun pauseAll(until: Long? = null) = change { _ ->
        pauseEverybody(until?.plus(offset) ?: FOREVER)
        order(Order(Order.Type.PAUSE_ALL, until = until?.plus(offset)))
    }

    /** "Cortar todo". The server also closes the sessions of the web. */
    fun cutAll() = change { _ ->
        pauseEverybody(FOREVER)
        order(Order(Order.Type.CUT_ALL))
    }

    private fun pauseEverybody(end: Long) {
        store.setValue(PAUSED, maxOf(paused(), end).toString())
        silence(null, end, gone = false)
    }

    /**
     * That person may do less than before: what is wider than it already was is ignored, because allowing more needs the server and the
     * finger. What they had set once and no longer fits is discarded, as the server does; what repeats loses the days that do not fit.
     * What is ringing goes on.
     */
    fun limit(sender: String, wanted: Limits) = change { _ ->
        val old = store.permissions()[sender] ?: return@change
        val limits = Permissions.narrow(old.limits, wanted)
        if (limits == old.limits) return@change
        store.setPermission(sender, old.with(limits))
        for (row in store.rows()) {
            if (row.alarm.sender != sender || row.alarm.repeat != null || row.phase != Phase.PENDING && row.phase != Phase.PROPOSED) continue
            val verdict = Permissions.judge(old.with(limits), paused(), row.alarm.kind, maxOf(row.alarm.at, nowOf(row.alarm)), row.alarm.accepted, env.zone())
            val fits = verdict == Permissions.Verdict.RING || verdict == Permissions.Verdict.ASK && row.phase == Phase.PROPOSED
            if (!fits) discard(row)
        }
        order(Order(Order.Type.LIMIT, sender, limits = limits))
    }

    /** That person may no longer wake this phone, and everything of theirs goes. */
    fun revoke(sender: String) = expel(sender, Order.Type.REVOKE)
    fun block(sender: String) = expel(sender, Order.Type.BLOCK)
    fun unlink(sender: String) = expel(sender, Order.Type.UNLINK)

    private fun expel(sender: String, type: Order.Type) = change { _ ->
        store.setPermission(sender, null)
        silence(sender, FOREVER, gone = true)
        order(Order(type, sender))
    }

    /** `sender` null: everybody. The server does the same with what never rang when it gets the order, so it is not told one by one. */
    private fun silence(sender: String?, until: Long, gone: Boolean) {
        for (row in store.rows()) {
            if (row.phase == Phase.CLOSED || row.alarm.sender == null || sender != null && row.alarm.sender != sender) continue
            val repeats = row.alarm.repeat != null
            if (row.started) end(row.stopped(), Outcome.STOPPED)
            if (if (repeats) gone else !row.started && row.alarm.at < until) store.row(row.alarm.id)?.let(::discard)
        }
    }

    private fun discard(row: Row) = store.put(row.copy(phase = Phase.CLOSED, nextAt = null, outcome = Outcome.CANCELLED))

    /** Says no to what a friend proposes, or to what was accepted before. */
    fun decline(id: String) = change { _ ->
        val row = store.row(id)
        if (row != null && row.phase != Phase.CLOSED) {
            if (row.started) end(row.stopped(), Outcome.STOPPED)
            store.row(id)?.takeIf { it.phase != Phase.CLOSED }?.let(::discard)
        }
        order(Order(Order.Type.DECLINE, id))
    }

    /** Only the next time of one that repeats, of a friend or of one's own. One at a time: a second one would bring the first back. */
    fun skipNext(id: String) = change { _ ->
        val row = store.row(id) ?: return@change
        val repeat = row.alarm.repeat ?: return@change
        if (row.phase != Phase.PENDING || row.held) return@change
        val skipped = repeat.skip?.let { LocalDate.parse(it).atTime(LocalDateTime.parse(row.alarm.local!!).toLocalTime()) }
        if (skipped != null && LocalTimes.instant(skipped, env.zone()) > nowOf(row.alarm)) return@change
        val date = row.alarm.local!!.substringBefore('T')
        store.own(id)?.let { store.putOwn(it.copy(skip = date)) }
        rearm(row.copy(alarm = row.alarm.copy(repeat = repeat.copy(skip = date))))
        if (row.alarm.reported) order(Order(Order.Type.SKIP, id, date = date))
    }

    private fun order(order: Order) {
        store.addOrder(order)
        news = true
    }

    override fun orders(): List<Order> = store.orders()
    override fun removeOrder(seq: Long) = store.removeOrder(seq)

    // --- One's own alarms ---------------------------------------------------------------------------

    /**
     * Creates or changes it. The one that was programmed is replaced, also if it is ringing. False: its day and hour already passed,
     * so it stays turned off.
     */
    fun save(own: OwnAlarm): Boolean = change { _ ->
        val first = if (own.enabled) first(own) else null
        store.putOwn(own.copy(enabled = first != null))
        if (first != null) store.put(Row(first)) else store.remove(own.id)
        first != null || !own.enabled
    }

    fun delete(id: String) = change { _ ->
        store.removeOwn(id)
        store.remove(id)
    }

    /** It rings after all. */
    fun unskip(id: String) {
        val own = store.own(id) ?: return
        save(own.copy(skip = null))
    }

    fun owns(): List<OwnAlarm> = store.owns().sortedBy { it.time }

    /** Once, in that time, and then it disappears. */
    fun nap(id: String, ms: Long, style: Style = Style(), insistence: Insistence = Insistence.OWN) =
        put(Alarm(id, env.now() + ms, group = NAP, style = style, insistence = insistence), Wake.APP)

    /** Null: it was for a day that already passed. */
    private fun first(own: OwnAlarm): Alarm? {
        val time = LocalTime.parse(own.time)
        val now = env.now()
        val day = own.date?.let(LocalDate::parse)
        val repeats = own.weekdays.isNotEmpty()
        val next = if (day != null && !repeats) day.atTime(time) else LocalTimes.next(time, now, env.zone())
        val base = Alarm(own.id, LocalTimes.instant(next, env.zone()), local = next.toString(), insistence = own.insistence, style = own.style)
        if (!repeats) return base.takeIf { it.at > now }
        val from = maxOf(LocalTimes.date(now, env.zone()), day ?: LocalDate.MIN).toString()
        // Without an end there is always a next one.
        return base.copy(repeat = Repeat(own.weekdays, from, skip = own.skip)).next(now)
    }

    /** How the alarms of friends ring here. Null: as they come. Also for those already saved. */
    fun friendRings(): Pair<Style, Insistence>? =
        store.value(FRIENDS)?.split("\n")?.let { (style, insistence) -> Style.decode(style) to Insistence.decode(insistence) }

    fun setFriendRings(style: Style, insistence: Insistence) =
        store.transaction { store.setValue(FRIENDS, style.encode() + "\n" + insistence.copy(snoozeMs = 0).encode()) }

    // --- Time --------------------------------------------------------------------------------------

    fun tick(wake: Wake) = orUnsaved({ showUnsaved() }) {
        change { missed ->
            followZone(missed)
            followClock()
            advance(wake, missed)
            store.prune(env.now() - KEEP)
        }
        forgetGiven()
    }

    // --- Without space on the disk --------------------------------------------------------------------

    /** Turned off when nothing could be saved. In the corner reserved for it, so that it stays off also if the process dies. */
    private val given by lazy { runCatching { aside.read() }.getOrDefault("").split('\n').filterTo(HashSet()) { it.isNotEmpty() } }
    private fun keyOf(alarm: Alarm) = "${alarm.id}@${alarm.at}"

    /** What fails is still thrown: nobody may take it as saved. */
    private fun <T> orUnsaved(otherwise: () -> Unit, block: () -> T): T = try {
        block()
    } catch (error: Exception) {
        synchronized(this) { runCatching(otherwise).onFailure(error::addSuppressed) }
        throw error
    }

    /** What is due rings although nothing can be saved, only with its rounds and counted from its hour: nothing else can be remembered. */
    private fun showUnsaved() {
        val rows = unsaved()
        val loud = rows.filter { it.phase == Phase.RINGING }
        display.render(if (rows.isEmpty()) Scene.IDLE else if (loud.isEmpty()) Scene(Mode.PAUSED, rows) else Scene(Mode.RINGING, loud))
    }

    private fun unsaved(): List<Row> = store.open().mapNotNull { row ->
        val from = when (row.phase) {
            Phase.PENDING -> row.alarm.at
            Phase.RINGING, Phase.PAUSED -> row.trace.firedAt
            else -> null
        } ?: return@mapNotNull null
        val now = nowOf(row.alarm)
        val alarm = row.alarm.asWanted()
        val rules = alarm.insistence
        val round = ((now - from) / (rules.roundMs + rules.pauseMs)).toInt()
        if (now < from || round >= rules.rounds || keyOf(alarm) in given || refusal(alarm, from) != null) return@mapNotNull null
        val end = from + round * (rules.roundMs + rules.pauseMs) + rules.roundMs
        if (now >= end && round == rules.rounds - 1) return@mapNotNull null
        val quiet = now >= end
        onPhone(row.copy(alarm = alarm, phase = if (quiet) Phase.PAUSED else Phase.RINGING, round = round + 1, nextAt = if (quiet) end + rules.pauseMs else end))
    }

    private fun giveUnsaved() {
        for (row in store.open()) if (row.phase == Phase.RINGING || row.phase == Phase.PAUSED || row.phase == Phase.PENDING && row.alarm.at <= nowOf(row.alarm)) given += keyOf(row.alarm)
        try { aside.write(given.joinToString("\n")) } finally { showUnsaved() }
    }

    /** It was saved at last. */
    private fun forgetGiven() = synchronized(this) {
        if (given.isEmpty()) return@synchronized
        val open = store.open().mapTo(HashSet()) { keyOf(it.alarm) }
        if (given.retainAll(open)) aside.write(given.joinToString("\n"))
    }

    override fun serverTime(time: Long) = change { _ -> setClock(time) }

    /** Kept next to a clock that nobody can move, so that changing the hour of the phone does not move the alarms of others. */
    private fun setClock(server: Long) {
        val fresh = server - env.now()
        if (abs(fresh - offset) > SAME_CLOCK) offset = fresh
        store.setValue(CLOCK, listOf(server, env.elapsed(), env.boots(), offset).joinToString(","))
    }

    private fun readClock() {
        val (server, elapsed, boots, last) = store.value(CLOCK)?.split(',')?.map(String::toLong) ?: listOf(0L, 0L, -1L, 0L)
        // After turning the phone off, the only thing left is how wrong its clock was.
        val fresh = if (boots == env.boots().toLong()) server + env.elapsed() - elapsed - env.now() else last
        offset = if (abs(fresh - last) > SAME_CLOCK) fresh else last
        if (offset != last) store.setValue(CLOCK, listOf(server, elapsed, boots, offset).joinToString(","))
    }

    private fun Alarm.placed(): Alarm {
        val moved = LocalTimes.instant(local ?: return this, env.zone())
        return copy(at = moved, expiresAt = expiresAt + (moved - at))
    }

    /** The next time after `after` of one that repeats. Null: it is over. */
    private fun Alarm.next(after: Long): Alarm? {
        val time = LocalDateTime.parse(local!!).toLocalTime()
        val next = LocalTimes.repeats(repeat!!, time, after, env.zone()).firstOrNull() ?: return null
        return copy(at = LocalTimes.instant(next, env.zone()), local = next.toString()).let { it.copy(expiresAt = it.at + (expiresAt - at)) }
    }

    private fun Row.at(alarm: Alarm) = copy(alarm = alarm, nextAt = alarm.at)

    /** "At 7:00" is still at 7:00 after a trip. */
    private fun followZone(missed: MutableList<Row>) {
        for (row in store.open()) {
            val now = nowOf(row.alarm)
            if (row.phase != Phase.PENDING || row.alarm.at <= now || row.alarm.local == null) continue
            var placed = if (row.alarm.repeat == null) row.alarm.placed() else row.alarm.next(minOf(now, row.alarm.at - 1)) ?: continue
            // With the clock or the zone moved back, a day that already rang would come again.
            while (placed.at != row.alarm.at && placed.repeat != null && rang(placed)) placed = placed.next(placed.at) ?: break
            if (placed.at == row.alarm.at) continue
            // That time already passed in the new zone. If it was only a moment ago, it still rings.
            if (now >= placed.expiresAt) missed += end(row.at(placed), Outcome.NOT_RUNG, Reason.ZONE_CHANGED) else store.put(row.at(placed))
        }
    }

    private fun rang(day: Alarm) = store.rows().any { it.alarm.local == day.local && it.outcome in ANSWERED && it.alarm.id.startsWith("${day.id}@") }

    /** With the clock moved back, a round of 2 minutes must not last hours. */
    private fun followClock() {
        for (row in store.open()) {
            val rules = row.alarm.insistence
            val length = when (row.phase) {
                Phase.RINGING -> rules.roundMs
                Phase.PAUSED -> rules.pauseMs
                Phase.SNOOZED -> rules.snoozeMs
                Phase.WAITING -> rules.checkAfterMs
                Phase.CHECKING -> rules.checkWaitMs
                Phase.PENDING -> if (row.held) HOLD else continue
                Phase.PROPOSED, Phase.CLOSED -> continue
            }
            val now = nowOf(row.alarm)
            if (row.nextAt!! - now > length) store.put(row.copy(nextAt = now + length))
        }
    }

    /** One step of one alarm each time, the oldest first, until nothing is due. */
    private fun advance(wake: Wake, missed: MutableList<Row>) {
        repeat(MOST_STEPS) {
            val row = store.open().filter { it.nextAt!! <= nowOf(it.alarm) || it.held && !env.inCall() }.minByOrNull { it.nextAt!! } ?: return
            step(row, nowOf(row.alarm), wake, missed)
        }
    }

    private fun step(row: Row, now: Long, wake: Wake, missed: MutableList<Row>) {
        if (keyOf(row.alarm) in given) {
            end(row.stopped(), Outcome.STOPPED)
            return
        }
        when (row.phase) {
            Phase.PENDING -> begin(row, now, wake, missed)
            Phase.RINGING -> endRound(row, now)
            Phase.PAUSED -> if (tooLate(row, now)) exhausted(row) else ring(row, row.round + 1, now)
            Phase.SNOOZED -> if (tooLate(row, now)) end(row, Outcome.STOPPED) else ring(row, 1, now)
            Phase.WAITING ->
                if (tooLate(row, now)) end(row, Outcome.STOPPED)
                else store.put(row.copy(phase = Phase.CHECKING, checks = row.checks + 1, nextAt = now + row.alarm.insistence.checkWaitMs))
            // Nobody answered: it starts over.
            Phase.CHECKING -> if (tooLate(row, now)) end(row, Outcome.STOPPED) else ring(row, 1, now)
            Phase.PROPOSED, Phase.CLOSED -> Unit
        }
    }

    private fun begin(due: Row, now: Long, wake: Wake, missed: MutableList<Row>) {
        val row = if (due.held) due else due.copy(alarm = due.alarm.asWanted(), trace = due.trace.copy(firedAt = now, firedBy = wake, conditions = env.conditions()))
        val lost = when {
            // Whoever was in a call was already being told: only a phone that was off or a dead process loses it.
            if (due.held) tooLate(due, now) else now >= row.alarm.expiresAt -> lossOf(due, wake)
            else -> null
        }
        // It is what they asked for: there is nothing to warn about.
        // The call does not take it out of its schedule.
        val refusal = refusal(row.alarm, if (lost != null) row.alarm.at else row.trace.firedAt!!)
        when {
            // The server hears why it did not ring; the pause of a friend is told when it was made.
            lost != null && refusal == null -> missed += end(row, Outcome.NOT_RUNG, lost)
            refusal != null -> end(row, Outcome.REFUSED, refusal)
            due.held || !env.inCall() -> ring(row, 1, now)
            else -> store.put(row.copy(nextAt = now + HOLD))
        }
    }

    private fun Alarm.asWanted(): Alarm {
        val (style, insistence) = friendRings().takeIf { reported } ?: return this
        return copy(style = style, insistence = insistence)
    }

    private fun lossOf(row: Row, wake: Wake): Reason = when {
        row.held -> Reason.IN_CALL
        row.trace.scheduledAt == null -> Reason.NOT_SCHEDULED
        // Turned on since then. The system may tell about the clock before telling about the start: it changes nothing.
        row.trace.scheduledBoot != env.boots() -> if (row.alarm.at < env.bootedAt() + row.alarm.clock()) Reason.DEVICE_OFF else Reason.REBOOT_UNTOLD
        wake == Wake.CLOCK -> Reason.CLOCK_CHANGED
        else -> Reason.NOT_DELIVERED
    }

    private fun ring(row: Row, round: Int, now: Long) =
        store.put(row.copy(phase = Phase.RINGING, round = round, heard = false, nextAt = now + row.alarm.insistence.roundMs))

    private fun endRound(row: Row, now: Long) {
        if (row.round >= row.alarm.insistence.rounds || tooLate(row, now)) return exhausted(row)
        // If the process was dead for a while, the next round is not lost: it starts now.
        val resume = row.nextAt!! + row.alarm.insistence.pauseMs
        if (resume <= now) ring(row, row.round + 1, now) else pauseRound(row, resume)
    }

    private fun pauseRound(row: Row, until: Long) {
        val quiet = row.copy(phase = Phase.PAUSED, nextAt = until)
        store.put(if (row.heard) say(quiet, EventType.PAUSED, until = until) else quiet)
    }

    private fun tooLate(row: Row, now: Long) = now - row.nextAt!! > RESUME_WITHIN

    private fun exhausted(row: Row) {
        if (row.trace.soundedAt != null) end(row, Outcome.NO_ANSWER) else end(row, Outcome.NOT_RUNG, row.trace.reason ?: Reason.SERVICE_BLOCKED)
    }

    // --- What whoever rings tells --------------------------------------------------------------------

    /** The sound goes forward. Only now can it be said that it rings. */
    fun heard(route: String) = change { _ ->
        for (row in store.open()) if (row.phase == Phase.RINGING && !row.heard) {
            val heard = row.copy(heard = true, trace = row.trace.copy(soundedAt = row.trace.soundedAt ?: nowOf(row.alarm), route = route, reason = null))
            store.put(say(heard, EventType.RINGING, until = row.nextAt))
        }
    }

    fun unheard(reason: Reason) = change { _ ->
        for (row in store.open()) if (row.phase == Phase.RINGING && row.trace.soundedAt == null && row.trace.reason != reason) {
            store.put(row.copy(trace = row.trace.copy(reason = reason)))
        }
    }

    // --- What the person does -------------------------------------------------------------------------

    /** "Turn off": everything that rings or was about to ring again. It is not the same as being awake. */
    fun stop() = orUnsaved(::giveUnsaved) {
        change { _ -> for (row in store.open()) if (row.phase == Phase.RINGING || row.phase == Phase.PAUSED || row.phase == Phase.SNOOZED || row.held) stop(row) }
    }

    private fun Row.stopped() = copy(trace = trace.copy(stoppedAt = trace.stoppedAt ?: nowOf(alarm)))

    private fun stop(row: Row) {
        val now = nowOf(row.alarm)
        val stopped = row.copy(trace = row.trace.copy(stoppedAt = now))
        if (row.checks >= row.alarm.insistence.checks) end(stopped, Outcome.STOPPED)
        else store.put(say(stopped.copy(phase = Phase.WAITING, nextAt = now + row.alarm.insistence.checkAfterMs), EventType.STOPPED))
    }

    /** "I am awake", also as the answer to the question. */
    fun awake() = orUnsaved(::giveUnsaved) {
        change { _ -> for (row in store.open()) if (row.started || row.held) end(row.stopped(), Outcome.AWAKE) }
    }

    /** "10 more minutes". There is no such thing with the alarms of others (D21). */
    fun snooze() = change { _ ->
        for (row in store.open()) if ((row.phase == Phase.RINGING || row.phase == Phase.PAUSED) && row.snoozes) {
            store.put(row.copy(phase = Phase.SNOOZED, nextAt = nowOf(row.alarm) + row.alarm.insistence.snoozeMs))
        }
    }

    /** The volume button: this round goes quiet. In the last one there is nothing left, so it is turning it off. */
    fun silenceRound() = change { _ ->
        for (row in store.open()) if (row.phase == Phase.RINGING) {
            if (row.round < row.alarm.insistence.rounds) pauseRound(row, nowOf(row.alarm) + row.alarm.insistence.pauseMs) else stop(row)
        }
    }

    // --- What others read, in the clock of the phone -----------------------------------------------------

    fun scene(): Scene = read { currentScene() }

    private fun currentScene(): Scene {
        val open = store.open()
        fun of(mode: Mode, which: (Row) -> Boolean) = open.filter(which).takeIf { it.isNotEmpty() }?.let { Scene(mode, it.map(::onPhone)) }
        return of(Mode.RINGING) { it.phase == Phase.RINGING }
            ?: of(Mode.HELD) { it.held }
            ?: of(Mode.CHECKING) { it.phase == Phase.CHECKING }
            ?: of(Mode.PAUSED) { it.phase == Phase.PAUSED }
            ?: of(Mode.SNOOZED) { it.phase == Phase.SNOOZED }
            ?: of(Mode.WAITING) { it.phase == Phase.WAITING }
            ?: Scene.IDLE
    }

    private fun onPhone(row: Row) = row.moved(-row.alarm.clock())

    /** Pending, proposed and those of the last 30 days. Each past day of one that repeats is a row of its own. */
    override fun rows(): List<Row> = read { store.rows().map(::onPhone).sortedBy { it.alarm.at } }

    override fun events(): List<Event> = store.events()

    override fun removeEvents(seqs: Collection<Long>) = store.removeEvents(seqs)

    // --- Inside ---------------------------------------------------------------------------------------

    /** This time is over. If it repeats, what happened stays here as history (D50) and the next one is set. */
    private fun end(row: Row, outcome: Outcome, reason: Reason? = null): Row {
        val own = store.own(row.alarm.id)
        if (row.alarm.repeat == null && own == null) return finish(row, outcome, reason)
        val past = row.copy(
            alarm = row.alarm.copy(id = "${row.alarm.id}@${row.alarm.at}", repeat = null, reported = false),
            phase = Phase.CLOSED, nextAt = null, outcome = outcome, trace = row.trace.copy(reason = reason ?: row.trace.reason.takeIf { outcome == Outcome.NOT_RUNG }),
        )
        store.put(past)
        if (row.alarm.repeat != null) {
            rearm(row)
        } else {
            store.remove(row.alarm.id)
            store.putOwn(own!!.copy(enabled = false))
        }
        return past
    }

    /** Those missed while it was off are looked at one by one, so that each has its line in the history. */
    private fun rearm(row: Row) {
        val next = row.alarm.next(maxOf(row.alarm.at, nowOf(row.alarm) - OLDEST_MISSED))
        // The system had accepted the whole chain: it is what tells a phone that was off from an alarm that was never programmed.
        val clean = Row(next ?: row.alarm, n = row.n, told = row.told, trace = Trace(scheduledAt = row.trace.scheduledAt, scheduledBoot = row.trace.scheduledBoot))
        store.put(if (next != null) clean else clean.copy(phase = Phase.CLOSED, nextAt = null))
    }

    /** All of it is over. */
    private fun finish(row: Row, outcome: Outcome, reason: Reason? = null): Row {
        val type = when (outcome) {
            Outcome.AWAKE -> EventType.AWAKE
            Outcome.STOPPED -> EventType.STOPPED
            Outcome.NO_ANSWER -> EventType.NO_ANSWER
            Outcome.NOT_RUNG -> EventType.NOT_RUNG
            Outcome.CANCELLED -> EventType.CANCELLED
            Outcome.REFUSED -> EventType.REFUSED
        }
        val closed = row.copy(phase = Phase.CLOSED, nextAt = null, outcome = outcome, trace = row.trace.copy(reason = reason))
        // Closed without answering the last question: it was already told that it was turned off.
        val known = outcome == Outcome.STOPPED && (row.phase == Phase.WAITING || row.phase == Phase.CHECKING)
        return (if (known) closed else say(closed, type, reason)).also(store::put)
    }

    /** Of one that repeats only what concerns all of it is told: what happened on a day is nobody else's business (D50). */
    private fun say(row: Row, type: EventType, reason: Reason? = null, until: Long? = null): Row {
        if (!row.alarm.reported || row.alarm.repeat != null && type !in ABOUT_ALL) return row
        store.addEvent(Event(row.alarm.id, row.alarm.rev, row.n + 1, type, nowOf(row.alarm), reason, until))
        news = true
        return row.copy(n = row.n + 1)
    }

    private fun program() {
        val open = store.open()
        val times = open.map { it.nextAt!! - it.alarm.clock() }.distinct().sorted().take(SLOTS)
        if (!scheduler.program(times)) return
        store.transaction {
            for (row in open) {
                val waits = row.phase == Phase.PENDING && !row.held
                val scheduled = if (waits) row.copy(trace = row.trace.copy(scheduledAt = nowOf(row.alarm), scheduledBoot = env.boots())) else row
                // Once for each version, and again if a trip moves it.
                val tell = row.alarm.reported && (row.told == null || waits && row.alarm.repeat == null && row.told != row.alarm.at)
                if (tell) store.put(say(scheduled, EventType.STORED, until = maxOf(row.alarm.at, nowOf(row.alarm))).copy(told = row.alarm.at))
                else if (waits) store.put(scheduled)
            }
        }
    }

    /** Alarms, buttons, messages and the interface arrive from different threads. */
    private fun <T> change(block: (MutableList<Row>) -> T): T = synchronized(this) {
        news = false
        val missed = mutableListOf<Row>()
        val result = store.transaction {
            readClock()
            block(missed)
        }
        program()
        display.render(currentScene())
        if (missed.isNotEmpty()) display.missed(missed.map(::onPhone))
        if (news) display.toTell()
        result
    }

    private fun <T> read(block: () -> T): T = synchronized(this) {
        store.transaction {
            readClock()
            block()
        }
    }

    companion object {
        /** Group of [nap]. */
        const val NAP = "nap"

        /** Alarms of the system in use at once. More than one, so that losing one does not break the chain. */
        const val SLOTS = 32

        /** How long it only vibrates in a call. Then it rings although the call goes on: people fall asleep talking (D68). */
        const val HOLD = 2 * MINUTE

        /** After a gap longer than this, what was half done is closed instead of going on. */
        const val RESUME_WITHIN = 30 * MINUTE
        const val KEEP = 30 * DAY

        /** Of one that repeats, days that are looked at after a long time without the phone. */
        private const val OLDEST_MISSED = 7 * DAY

        /** Differences this small are only the time that the answer took. */
        private const val SAME_CLOCK = 2 * SECOND
        private const val MOST_STEPS = 1_000
        private val ANSWERED = setOf(Outcome.AWAKE, Outcome.STOPPED, Outcome.NO_ANSWER)
        private val ABOUT_ALL = setOf(EventType.STORED, EventType.REFUSED, EventType.CANCELLED)

        private const val CLOCK = "clock"
        private const val SEQ = "seq"
        private const val ME = "me"
        private const val PAUSED = "paused"
        private const val FRIENDS = "friends"
    }
}
