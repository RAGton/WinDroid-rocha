package run.w10m.app

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Modular Android NotificationListenerService bridge for the WinDroid launcher.
 * Exposes active notifications and per-package badge counts to the Action Center / tiles
 * without blocking the emulator compositor.
 */
class NotificationBridgeService : NotificationListenerService() {
    data class Entry(
        val key: String,
        val packageName: String,
        val title: String,
        val text: String,
        val postTime: Long,
        val clearable: Boolean,
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        refreshSnapshot()
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        snapshot = emptyList()
        badges = emptyMap()
        notifyListeners()
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshSnapshot()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refreshSnapshot()
    }

    private fun refreshSnapshot() {
        val current = runCatching { activeNotifications.orEmpty() }.getOrDefault(emptyArray())
        val items = current.mapNotNull { sbn ->
            val extras = sbn.notification.extras ?: return@mapNotNull null
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            if (title.isBlank() && text.isBlank()) return@mapNotNull null
            Entry(
                key = sbn.key,
                packageName = sbn.packageName,
                title = title,
                text = text,
                postTime = sbn.postTime,
                clearable = sbn.isClearable,
            )
        }.sortedByDescending { it.postTime }

        snapshot = items
        badges = items.groupingBy { it.packageName }.eachCount()
        notifyListeners()
    }

    companion object {
        @Volatile private var instance: NotificationBridgeService? = null
        @Volatile var snapshot: List<Entry> = emptyList()
            private set
        @Volatile var badges: Map<String, Int> = emptyMap()
            private set

        private val listeners = CopyOnWriteArraySet<(List<Entry>, Map<String, Int>) -> Unit>()

        fun addListener(l: (List<Entry>, Map<String, Int>) -> Unit) {
            listeners += l
            l(snapshot, badges)
        }

        fun removeListener(l: (List<Entry>, Map<String, Int>) -> Unit) {
            listeners -= l
        }

        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            val component = ComponentName(context, NotificationBridgeService::class.java).flattenToString()
            return flat.split(':').any { it.equals(component, ignoreCase = true) }
        }

        fun openPermissionSettings(context: Context) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }

        fun badgeCountFor(packageName: String): Int = badges[packageName] ?: 0

        fun dismiss(key: String) {
            instance?.runCatching { cancelNotification(key) }
        }

        private fun notifyListeners() {
            val list = snapshot
            val map = badges
            listeners.forEach { runCatching { it(list, map) } }
        }
    }
}
