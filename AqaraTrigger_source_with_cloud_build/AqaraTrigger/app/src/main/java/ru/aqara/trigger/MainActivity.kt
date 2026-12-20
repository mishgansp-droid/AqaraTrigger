package ru.aqara.trigger

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

class MainActivity : Activity() {
    private lateinit var list: LinearLayout
    private var pendingPhrase: EditText? = null
    private var pendingRepeat: CheckBox? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
        root.addView(TextView(this).apply { text = "Aqara Trigger"; textSize = 26f })
        root.addView(TextView(this).apply { text = "Автоматизация по уведомлениям Aqara Home"; textSize = 14f; setPadding(0, 8, 0, 20) })
        root.addView(Button(this).apply { text = "Разрешить доступ к уведомлениям"; setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } })
        root.addView(Button(this).apply { text = "Добавить правило"; setOnClickListener { addRule() } })
        root.addView(Button(this).apply { text = "Остановить звук"; setOnClickListener { SoundPlayer.stop() } })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 20, 0, 0) }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        refresh()
    }
    private fun addRule() {
        val phrase = EditText(this).apply { hint = "Фраза в уведомлении, например: Протечка ванна" }
        val repeat = CheckBox(this).apply { text = "Повторять звук до остановки" }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 8); addView(phrase); addView(repeat) }
        AlertDialog.Builder(this).setTitle("Новое правило").setView(box)
            .setPositiveButton("Выбрать MP3") { _, _ ->
                if (phrase.text.isBlank()) { toast("Укажи фразу для поиска"); return@setPositiveButton }
                pendingPhrase = phrase; pendingRepeat = repeat
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "audio/mpeg"; addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) }
                startActivityForResult(intent, PICK_AUDIO)
            }.setNegativeButton("Отмена", null).show()
    }
    @Deprecated("Legacy callback kept for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_AUDIO && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            val rules = RuleStore.get(this)
            rules.add(Rule(pendingPhrase?.text?.toString().orEmpty(), uri.toString(), pendingRepeat?.isChecked == true))
            RuleStore.save(this, rules); refresh()
        }
    }
    private fun refresh() {
        list.removeAllViews()
        RuleStore.get(this).forEachIndexed { index, rule ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 12, 0, 12) }
            row.addView(TextView(this).apply { text = "Если содержит: ${rule.phrase}"; textSize = 16f })
            row.addView(TextView(this).apply { text = "MP3: ${Uri.parse(rule.audioUri).lastPathSegment ?: "выбранный файл"}"; textSize = 12f })
            val actions = LinearLayout(this).apply { gravity = Gravity.END }
            actions.addView(Button(this).apply { text = "Тест"; setOnClickListener { SoundPlayer.play(this@MainActivity, Uri.parse(rule.audioUri), rule.repeat) } })
            actions.addView(Button(this).apply { text = "Удалить"; setOnClickListener { val all = RuleStore.get(this@MainActivity); all.removeAt(index); RuleStore.save(this@MainActivity, all); refresh() } })
            row.addView(actions); list.addView(row); list.addView(View(this).apply { setBackgroundColor(0xFFDDDDDD.toInt()) }, LinearLayout.LayoutParams(-1, 1))
        }
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    companion object { const val PICK_AUDIO = 101 }
}
