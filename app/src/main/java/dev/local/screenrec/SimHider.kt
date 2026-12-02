package dev.local.screenrec

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Clears the phone service's "no SIM card" notification on SIM-less demo phones.
 * It cannot be swiped away (no-clear flag) and Settings offers no switch for the phone service,
 * but a notification listener may cancel it. The phone service posts it again after a reboot or a SIM change,
 * and this listener clears it again.
 */
class SimHider : NotificationListenerService() {

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.HIDE_SIM) sweep()
    }

    override fun onListenerConnected() {
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(prefListener)
        sweep()
    }

    override fun onListenerDisconnected() {
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(prefListener)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (matches(sbn)) clear(sbn)
    }

    private fun sweep() {
        val active = runCatching { activeNotifications }.getOrNull() ?: return
        active.filter(::matches).forEach(::clear)
    }

    private fun matches(sbn: StatusBarNotification): Boolean {
        if (!Prefs.hideSim(this) || sbn.packageName !in SIM_PACKAGES) return false
        val n = sbn.notification
        if (n.channelId in SIM_CHANNELS) return true
        val title = n.extras?.getCharSequence("android.title")?.toString().orEmpty()
        return SIM_TITLES.any { title.contains(it, ignoreCase = true) }
    }

    private fun clear(sbn: StatusBarNotification) {
        Log.i(TAG, "clearing ${sbn.packageName} ${sbn.notification.channelId}")
        runCatching { cancelNotification(sbn.key) }
    }

    companion object {
        private const val TAG = "ScreenRec"
        private val SIM_PACKAGES = setOf("com.android.phone", "com.android.systemui", "com.samsung.android.app.telephonyui")
        private val SIM_CHANNELS = setOf("IccNotiController")
        private val SIM_TITLES = listOf("SIM 카드 없음", "USIM 카드 없음", "유심 카드 없음", "No SIM")

        fun allowed(ctx: Context): Boolean {
            val me = ComponentName(ctx, SimHider::class.java)
            val list = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners").orEmpty()
            return list.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
