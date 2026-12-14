package com.kuromify.kuromix.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.core.app.NotificationManagerCompat
import com.kuromify.kuromix.code.CodeDetectorService
import com.kuromify.kuromix.media.MediaListenerService

object Permissions {
    fun listenerComponent(c: Context) = ComponentName(c, MediaListenerService::class.java)
    fun a11yComponent(c: Context) = ComponentName(c, CodeDetectorService::class.java)

    fun hasNotificationAccess(c: Context) =
        NotificationManagerCompat.getEnabledListenerPackages(c).contains(c.packageName)

    fun hasAccessibility(c: Context): Boolean {
        val enabled = AndroidSettings.Secure.getString(c.contentResolver, AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val me = a11yComponent(c)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun openNotificationAccess(c: Context) = c.startActivity(
        Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    fun openAccessibility(c: Context) = c.startActivity(
        Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    /** Grants both services with root: no trip through Settings, no "restricted setting" block. */
    suspend fun grantWithRoot(c: Context): Boolean {
        val listener = listenerComponent(c).flattenToString()
        val a11y = a11yComponent(c).flattenToString()
        Root.exec("appops set ${c.packageName} ACCESS_RESTRICTED_SETTINGS allow")
        val r1 = Root.exec("cmd notification allow_listener $listener")
        val current = Root.exec("settings get secure enabled_accessibility_services").stdout.trim()
        val list = current.takeIf { it.isNotEmpty() && it != "null" }?.split(':')?.filter { it.isNotBlank() }.orEmpty()
        val newList = if (list.any { ComponentName.unflattenFromString(it) == a11yComponent(c) }) list else list + a11y
        val r2 = Root.exec("settings put secure enabled_accessibility_services '${newList.joinToString(":")}' && settings put secure accessibility_enabled 1")
        return r1.ok && r2.ok
    }
}
