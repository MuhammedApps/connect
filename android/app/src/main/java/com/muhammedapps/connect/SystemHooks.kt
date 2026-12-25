package com.muhammedapps.connect

import android.app.Notification
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.muhammedapps.connect.core.Protocol
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Yalnızca kullanıcı hem uygulamadaki anahtarı hem de sistemdeki "Bildirim erişimi"
 * iznini açtıysa, eşleşmiş bilgisayarlara bildirim aktarır. SMS ve arama bildirimleri
 * de bu yolla gelir; SMS/telefon izni istenmez.
 */
class NotificationRelay : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!enabled(this) || sbn.packageName == packageName) return
        val n = sbn.notification
        val call = n.category == Notification.CATEGORY_CALL
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (sbn.isOngoing && !call) return
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return
        val app = try {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (_: Exception) {
            sbn.packageName
        }
        val reply = n.actions?.firstOrNull { action ->
            action.remoteInputs?.any { it.allowFreeFormInput } == true
        }
        if (reply != null) replies[sbn.key] = reply else replies.remove(sbn.key)
        forward(Protocol.message("notification", "key" to sbn.key, "app" to app,
            "title" to title.take(500), "text" to text.take(2000),
            "category" to (n.category ?: ""), "can_reply" to (reply != null)))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        replies.remove(sbn.key)
        if (enabled(this)) forward(Protocol.message("notification_removed", "key" to sbn.key))
    }

    private fun forward(message: JSONObject) =
        Connect.background { Connect.paired().forEach { it.send(message) } }

    companion object {
        private val replies = ConcurrentHashMap<String, Notification.Action>()

        /** "Bildirimsiz" sürümde servis manifestte yoktur; özellik arayüzde gizlenir. */
        fun available(context: Context) = try {
            context.packageManager.getServiceInfo(
                ComponentName(context, NotificationRelay::class.java), 0)
            true
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            false
        }

        fun enabled(context: Context) =
            Connect.prefs(context).getBoolean("notifications", false)

        fun granted(context: Context): Boolean {
            val me = ComponentName(context, NotificationRelay::class.java)
            return Settings.Secure.getString(context.contentResolver,
                "enabled_notification_listeners").orEmpty().split(":")
                .any { ComponentName.unflattenFromString(it) == me }
        }

        fun reply(context: Context, key: String, text: String) {
            if (!enabled(context)) return
            val action = replies[key] ?: return
            val inputs = action.remoteInputs ?: return
            val results = Bundle()
            inputs.forEach { results.putCharSequence(it.resultKey, text.take(2000)) }
            val intent = Intent()
            RemoteInput.addResultsToIntent(inputs, intent, results)
            try {
                action.actionIntent.send(context, 0, intent)
            } catch (_: Exception) {
                replies.remove(key)
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED &&
            Connect.prefs(context).getBoolean("autostart", false)) {
            ConnectService.start(context)
        }
    }
}
