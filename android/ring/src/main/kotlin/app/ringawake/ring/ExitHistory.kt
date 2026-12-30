package app.ringawake.ring

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build

/** Each time the system ended the process, and why. It tells a forced stop from everything else. */
data class Exit(val at: Long, val reason: String, val byUser: Boolean)

object ExitHistory {
    fun recent(context: Context): List<Exit> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 0).map {
            Exit(
                at = it.timestamp,
                // The description is written by the system, for example "stop … due to from process" or "remove task".
                reason = nameOf(it.reason) + it.description?.let { text -> " ($text)" }.orEmpty(),
                byUser = it.reason == ApplicationExitInfo.REASON_USER_REQUESTED,
            )
        }
    }

    private fun nameOf(reason: Int) = when (reason) {
        ApplicationExitInfo.REASON_USER_REQUESTED -> "detenida por el usuario o el sistema"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "falta de memoria"
        ApplicationExitInfo.REASON_SIGNALED -> "terminada por señal"
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "error de la app"
        ApplicationExitInfo.REASON_ANR -> "la app no respondía"
        ApplicationExitInfo.REASON_EXIT_SELF -> "salió por sí sola"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "uso excesivo de recursos"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "cambio de permisos"
        16 -> "actualización de la app" // REASON_PACKAGE_UPDATED, since Android 14.
        else -> "otra causa ($reason)"
    }
}
