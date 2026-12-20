package ru.aqara.trigger

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.net.Uri
import android.os.Bundle

class AqaraNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // Aqara Home Android package. Change this constant if your phone reports another package name.
        if (sbn.packageName != AQARA_PACKAGE) return
        val extras: Bundle = sbn.notification.extras
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras.getCharSequence("android.text")?.toString().orEmpty()
        val big = extras.getCharSequence("android.bigText")?.toString().orEmpty()
        val content = "$title $text $big"
        val rules = RuleStore.get(this)
        val match = rules.firstOrNull { it.phrase.isNotBlank() && content.contains(it.phrase, ignoreCase = true) }
        if (match != null && match.audioUri.isNotBlank()) SoundPlayer.play(this, Uri.parse(match.audioUri), match.repeat)
    }
    companion object { const val AQARA_PACKAGE = "com.lumiunited.aqarahome" }
}
