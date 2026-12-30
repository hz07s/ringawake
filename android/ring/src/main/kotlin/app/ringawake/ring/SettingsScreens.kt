package app.ringawake.ring

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings

enum class Screen { APP, NOTIFICATIONS, EXACT_ALARM, FULL_SCREEN, BATTERY, SOUND, DO_NOT_DISTURB, AUTOSTART, XIAOMI_BATTERY, XIAOMI_PERMISSIONS }

object SettingsScreens {
    /** Opens the first one that this phone has. Those of Xiaomi are not documented and change between versions. */
    fun open(context: Context, screen: Screen): Boolean {
        val own = Uri.fromParts("package", context.packageName, null)
        val label = context.applicationInfo.loadLabel(context.packageManager).toString()
        val tries = when (screen) {
            Screen.APP -> emptyList()
            Screen.NOTIFICATIONS -> listOf(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            Screen.EXACT_ALARM -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listOf(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, own)) else emptyList()
            Screen.FULL_SCREEN -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) listOf(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, own)) else emptyList()
            // The list of the system: Google Play does not accept asking for the exemption directly.
            Screen.BATTERY -> listOf(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            Screen.SOUND -> listOf(Intent(Settings.ACTION_SOUND_SETTINGS))
            Screen.DO_NOT_DISTURB -> listOf(Intent("android.settings.ZEN_MODE_SETTINGS"), Intent(Settings.ACTION_SOUND_SETTINGS))
            Screen.AUTOSTART -> listOf(
                Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
                Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            )
            Screen.XIAOMI_BATTERY -> listOf(
                Intent().setClassName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
                    .putExtra("package_name", context.packageName).putExtra("package_label", label),
            )
            Screen.XIAOMI_PERMISSIONS -> listOf(
                Intent("miui.intent.action.APP_PERM_EDITOR")
                    .putExtra("extra_pkgname", context.packageName).putExtra("extra_package_uid", Process.myUid()),
                Intent("miui.intent.action.APP_PERM_EDITOR")
                    .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                    .putExtra("extra_pkgname", context.packageName),
            )
        }
        for (intent in tries + Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, own)) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (_: ActivityNotFoundException) {
                // The next one.
            } catch (_: SecurityException) {
                // It exists, but it is only for the system.
            }
        }
        return false
    }
}
