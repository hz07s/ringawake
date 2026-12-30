package app.ringawake.ring

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import app.ringawake.core.MINUTE
import app.ringawake.core.Mode
import app.ringawake.core.Row
import app.ringawake.core.Scene

/** The sound never comes from here: a channel can be silenced, and it plays only once. */
internal class Notices(private val context: Context, private val aboutOf: (String) -> String?, private val host: () -> RingHost?) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        fun channel(id: String, name: String, importance: Int, about: String) = NotificationChannel(id, name, importance).apply {
            description = about
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannels(
            listOf(
                channel(ALARM, "Alarmas sonando", NotificationManager.IMPORTANCE_HIGH, "Muestra la pantalla para apagar la alarma."),
                channel(INFO, "Avisos de alarmas", NotificationManager.IMPORTANCE_DEFAULT, "Alarmas que no sonaron o que esperan una respuesta."),
                channel(QUIET, "Pruebas discretas", NotificationManager.IMPORTANCE_LOW, "Pruebas que no encienden la pantalla."),
            ),
        )
    }

    fun nameOf(sender: String?) = host()?.callerName(sender)

    fun title(scene: Scene): String {
        val (mine, theirs) = scene.rows.partition { it.alarm.sender == null }
        return if (theirs.isEmpty()) mine.firstNotNullOfOrNull { aboutOf(it.alarm.id) } ?: "Alarma" else Texts.title(theirs.map { nameOf(it.alarm.sender) })
    }

    private fun titleOf(row: Row) = if (row.alarm.sender == null) aboutOf(row.alarm.id) ?: "Alarma" else Texts.title(listOf(nameOf(row.alarm.sender)))

    /** What the friends wrote. Nothing before the first unlock. */
    fun about(scene: Scene): String? =
        scene.rows.filter { it.alarm.sender != null }.mapNotNull { aboutOf(it.alarm.id) }.distinct().joinToString("\n").ifEmpty { null }

    /** The one of the service. */
    fun ringing(scene: Scene): Notification {
        val loud = scene.style.screen
        val builder = base(if (loud) ALARM else QUIET, title(scene), textOf(scene))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(if (loud) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
        if (scene.mode != Mode.CHECKING) builder.addAction(0, "Apagar", button(AlarmReceiver.STOP))
        if (scene.canSnooze) builder.addAction(0, "Posponer", button(AlarmReceiver.SNOOZE))
        builder.addAction(0, "Ya desperté", button(AlarmReceiver.AWAKE))
        // Opening the app wherever it was would put this notice away and leave nothing to turn it off with.
        if (loud) builder.setContentIntent(screen())
        // In the pause nothing new happens: turning the screen on would be a round without sound.
        if (loud && scene.mode != Mode.PAUSED) builder.setFullScreenIntent(screen(), true) else builder.setOnlyAlertOnce(true)
        return builder.build()
    }

    private fun textOf(scene: Scene) = when (scene.mode) {
        Mode.PAUSED -> "Nadie la apagó todavía. Volverá a sonar a las ${Texts.hour(scene.until!!)}"
        Mode.CHECKING -> "¿Ya despertaste? Si no respondes, volverá a sonar"
        Mode.HELD -> "Estás en una llamada. Sonará a las ${Texts.hour(scene.until!!)} aunque siga"
        else -> "Sonando"
    }

    fun update(scene: Scene) {
        // With the same number the system may not open the screen again: the pause and the question start from zero.
        manager.notify(RINGING, ringing(scene))
    }

    /** Without service: nothing sounds. */
    fun show(scene: Scene) {
        val text = when (scene.mode) {
            Mode.SNOOZED -> "Pospuesta. Volverá a sonar a las ${Texts.hour(scene.until!!)}"
            Mode.WAITING -> "La apagaste. Si no confirmas que despertaste, te preguntaremos a las ${Texts.hour(scene.until!!)}"
            else -> return clear()
        }
        val builder = base(INFO, title(scene), text).setOngoing(true).setOnlyAlertOnce(true)
        if (scene.mode == Mode.SNOOZED) builder.addAction(0, "Apagar", button(AlarmReceiver.STOP))
        manager.notify(WAITING, builder.addAction(0, "Ya desperté", button(AlarmReceiver.AWAKE)).build())
    }

    fun clear() = manager.cancel(WAITING)

    /** The one that rings, when the service that owns it could not start. */
    fun stopped() = manager.cancel(RINGING)

    private var warned = false

    /** The alarms are set, but the system may deliver them late. Pressing it leads to the permission. */
    fun inexact(on: Boolean) {
        if (!on) {
            warned = false
            return manager.cancel(INEXACT)
        }
        // Once: whoever puts it away has already read it.
        if (warned || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        warned = true
        val settings = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        manager.notify(
            INEXACT,
            base(INFO, "Tus alarmas pueden sonar tarde", "Falta permitir las alarmas exactas a esta app. Toca para permitirlas.")
                .setContentIntent(PendingIntent.getActivity(context, 0, settings, PendingIntent.FLAG_IMMUTABLE)).build(),
        )
    }

    fun missed(rows: List<Row>) {
        for (row in rows) {
            if (!row.alarm.style.screen) continue
            // Those of friends are moved to the clock of this phone: 06:59:59 is 07:00.
            val wholeMinute = if (row.alarm.local != null) row.alarm.at + MINUTE / 2 else row.alarm.at
            val text = "Debía sonar a las ${Texts.hour(wholeMinute)} y no sonó. ${Texts.reason(row.trace.reason)}"
            manager.notify(row.alarm.id, MISSED, base(INFO, titleOf(row), text).setAutoCancel(true).build())
        }
    }

    private fun base(channel: String, title: String, text: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ring_ic_alarm)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setContentIntent(host()?.openApp())

    private fun screen() = PendingIntent.getActivity(
        context, 0, Intent(context, host()?.alarmScreen() ?: RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun button(action: String) = PendingIntent.getBroadcast(
        context, 0, Intent(context, AlarmReceiver::class.java).setAction(action).addFlags(Intent.FLAG_RECEIVER_FOREGROUND), PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val ALARM = "alarm"
        const val INFO = "info"
        const val QUIET = "quiet"
        const val RINGING = 1
        const val WAITING = 2
        const val MISSED = 3
        const val INEXACT = 4
    }
}
