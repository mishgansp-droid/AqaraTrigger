package ru.aqara.trigger

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.net.Uri
import android.os.Bundle
import android.text.Html
import java.util.regex.Pattern

class AqaraNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // Keep the diagnostic log limited to Aqara/Lumi apps; do not record private messages from other apps.
        val packageName = sbn.packageName.orEmpty()
        if (!packageName.contains("aqara", ignoreCase = true) &&
            !packageName.contains("lumi", ignoreCase = true) &&
            packageName != AQARA_PACKAGE) return

        val extras: Bundle = sbn.notification.extras
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = extras.getCharSequence("android.text")?.toString().orEmpty()
        val big = extras.getCharSequence("android.bigText")?.toString().orEmpty()
        val lines = extras.getCharSequenceArray("android.textLines")?.joinToString(" ").orEmpty()
        val content = Html.fromHtml("$title $text $big $lines", Html.FROM_HTML_MODE_LEGACY).toString()
        val rules = RuleStore.get(this)
        val match = if (packageName == AQARA_PACKAGE) rules.firstOrNull {
            it.phrase.isNotBlank() && matches(content, it.phrase)
        } else null

        RuleStore.addLog(this, "$packageName | ${content.take(350)} | " + when {
            packageName != AQARA_PACKAGE -> "другой пакет Aqara/Lumi"
            match == null -> "совпадений нет"
            else -> "СРАБОТАЛО: ${match.phrase}"
        })
        if (match != null && match.audioUri.isNotBlank()) {
            SoundPlayer.play(this, Uri.parse(match.audioUri), match.repeat)
        }
    }

    private fun matches(content: String, rawPattern: String): Boolean {
        val pattern = Html.fromHtml(rawPattern, Html.FROM_HTML_MODE_LEGACY).toString().trim()
        if (pattern.isEmpty()) return false
        if (!pattern.contains('*') && !pattern.contains('?')) {
            return content.contains(pattern, ignoreCase = true)
        }
        val regex = buildString {
            append(".*")
            pattern.forEach { ch ->
                when (ch) {
                    '*' -> append(".*")
                    '?' -> append('.')
                    else -> append(Pattern.quote(ch.toString()))
                }
            }
            append(".*")
        }
        return Regex(regex, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).containsMatchIn(content)
    }

    companion object {
        const val AQARA_PACKAGE = "com.lumiunited.aqarahome.play"
    }
}
