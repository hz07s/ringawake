package app.ringawake

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import app.ringawake.logic.SOMEONE
import app.ringawake.logic.aboutFriend
import app.ringawake.logic.asksToCall
import app.ringawake.logic.noticeText
import app.ringawake.logic.stateText
import app.ringawake.ring.R as RingR
import app.ringawake.sync.AlarmState
import app.ringawake.sync.News

/** What is worth interrupting for. On the lock screen it only says that there is something: names and results are private. */
data class Told(val tag: String, val title: String, val text: String, val urgent: Boolean, val to: Route)

/** Null: it is not worth it. [repeats]: the alarm of the news is one that repeats. */
fun toldOf(news: News, nickname: (String?) -> String?, repeats: Boolean = false): Told? = when (news) {
    is News.Status -> when (news.state) {
        // Steps on the way, or something that one has just done.
        AlarmState.SENT, AlarmState.STORED, AlarmState.RINGING, AlarmState.PAUSED_BETWEEN_ROUNDS, AlarmState.CANCEL_PENDING, AlarmState.CANCELLED, AlarmState.AWAITING_APPROVAL -> null
        else -> Told("alarm:${news.alarm}", nickname(news.to) ?: news.name ?: SOMEONE, stateText(news.state, repeats), asksToCall(news.state), Route.Track(news.alarm))
    }
    is News.Proposal -> Told("proposal:${news.alarm}", "${news.name ?: "Alguien de tus amigos"} te propone una alarma", "No sonará hasta que la aceptes.", false, Route.Incoming(news.alarm))
    is News.Confirm -> Told("confirm:${news.person}", "${news.name} aceptó tu invitación", "Confirma el número que te diga.", false, Route.Confirm(news.person))
    is News.Warning -> {
        val notice = news.notice
        val alarm = notice.alarm
        Told(
            "notice:${notice.notice}", "RingAwake", noticeText(notice.kind, nickname(notice.person) ?: news.name ?: SOMEONE), false,
            if (notice.kind.aboutFriend || alarm == null) Route.Person(notice.person) else Route.Track(alarm),
        )
    }
    News.AccountUnreadable -> Told("session", "No se pudo leer tu cuenta en este celular", "Tus amigos ya no pueden despertarte aquí. Tus alarmas siguen. Abre RingAwake para volver a entrar.", true, Route.Friends)
    News.SignedOut -> Told("session", "Tu cuenta se cerró desde otro aparato", "Tus amigos ya no pueden despertarte en este celular. Tus alarmas siguen aquí.", true, Route.Friends)
}

/** Where [toldOf] can lead. None does anything by itself on being opened. */
fun isOfNotice(route: Route) = route is Route.Track || route is Route.Incoming || route is Route.Confirm || route is Route.Person || route == Route.Friends

class Notify(private val app: App) {
    private val manager = app.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(FRIENDS, "Amigos", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Alarmas que te proponen, vínculos y resultados de las que envías." },
                NotificationChannel(URGENT, "Llámale", NotificationManager.IMPORTANCE_HIGH).apply { description = "Cuando una alarma que enviaste no llegó, no sonó o nadie la apagó." },
            ),
        )
    }

    /** Whoever is already looking at it does not need the notification of it. */
    fun looked(route: Route) {
        val tag = when (route) {
            is Route.Confirm -> "confirm:${route.person}"
            is Route.Incoming -> "proposal:${route.alarm}"
            is Route.Track -> "alarm:${route.alarm}"
            else -> return
        }
        manager.cancel(tag, FRIEND)
    }

    /** From any thread. [seen]: the app is on screen and already says how the alarms go. */
    fun tell(news: News, seen: Boolean) {
        if (seen && news is News.Status) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val repeats = news is News.Status && app.sync?.account?.state?.value?.outgoing?.any { it.alarm == news.alarm && it.repeat != null } == true
        val told = toldOf(news, { it?.let(app.prefs.book.names::get) }, repeats) ?: return
        val channel = if (told.urgent) URGENT else FRIENDS
        fun base() = NotificationCompat.Builder(app, channel).setSmallIcon(RingR.drawable.ring_ic_alarm).setContentIntent(app.open(told.to)).setAutoCancel(true)
        val hidden = base().setContentTitle("RingAwake").setContentText("Hay novedades de tus amigos").build()
        manager.notify(
            told.tag, FRIEND,
            base().setContentTitle(told.title).setContentText(told.text).setStyle(NotificationCompat.BigTextStyle().bigText(told.text))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(hidden).build(),
        )
    }

    private companion object {
        const val FRIENDS = "friends"
        const val URGENT = "urgent"

        /** `ring` uses 1 to 4. */
        const val FRIEND = 10
    }
}
