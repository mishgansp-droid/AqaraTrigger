package ru.aqara.trigger

import android.app.Activity
import android.app.AlertDialog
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
    private var pendingEditIndex: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        root.addView(TextView(this).apply { text = "Aqara Trigger"; textSize = 26f })
        root.addView(TextView(this).apply {
            text = "Автоматизация по уведомлениям Aqara Home"
            textSize = 14f
            setPadding(0, 8, 0, 20)
        })
        root.addView(Button(this).apply {
            text = "Разрешить доступ к уведомлениям"
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        })
        root.addView(Button(this).apply { text = "Добавить правило"; setOnClickListener { editRule(-1) } })
        root.addView(Button(this).apply { text = "Остановить звук"; setOnClickListener { SoundPlayer.stop() } })
        root.addView(Button(this).apply { text = "Журнал уведомлений"; setOnClickListener { showLog() } })
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 20, 0, 0)
        }
        root.addView(ScrollView(this).apply { addView(list) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        refresh()
    }

    private fun editRule(index: Int) {
        val existing = if (index >= 0) RuleStore.get(this).getOrNull(index) else null
        val phrase = EditText(this).apply {
            hint = "Фраза или маска (* и ?), например: Протечка*"
            setText(existing?.phrase.orEmpty())
        }
        val repeat = CheckBox(this).apply {
            text = "Повторять звук до остановки"
            isChecked = existing?.repeat ?: false
        }
        val audioLabel = TextView(this).apply {
            text = if (existing == null) "MP3 ещё не выбран"
            else "Текущий MP3 сохранится, если не выбрать другой"
            setPadding(0, 12, 0, 4)
        }
        val choose = Button(this).apply {
            text = "Выбрать / заменить MP3"
            setOnClickListener {
                pendingPhrase = phrase
                pendingRepeat = repeat
                pendingEditIndex = index
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "audio/*"
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                }
                startActivityForResult(intent, PICK_AUDIO)
            }
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 8)
            addView(phrase)
            addView(repeat)
            addView(audioLabel)
            addView(choose)
        }
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Новое правило" else "Редактировать правило")
            .setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                if (phrase.text.isBlank()) {
                    toast("Укажи фразу для поиска")
                    return@setPositiveButton
                }
                if (existing == null) {
                    toast("Сначала выбери MP3")
                    return@setPositiveButton
                }
                val all = RuleStore.get(this)
                all[index] = Rule(phrase.text.toString().trim(), existing.audioUri, repeat.isChecked)
                RuleStore.save(this, all)
                refresh()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    @Deprecated("Legacy callback kept for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_AUDIO && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { }
            val phrase = pendingPhrase?.text?.toString().orEmpty().trim()
            if (phrase.isBlank()) {
                toast("Укажи фразу для поиска")
                return
            }
            val all = RuleStore.get(this)
            val rule = Rule(phrase, uri.toString(), pendingRepeat?.isChecked == true)
            if (pendingEditIndex >= 0 && pendingEditIndex < all.size) {
                all[pendingEditIndex] = rule
            } else {
                all.add(rule)
            }
            RuleStore.save(this, all)
            pendingEditIndex = -1
            refresh()
        }
    }

    private fun refresh() {
        list.removeAllViews()
        RuleStore.get(this).forEachIndexed { index, rule ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 12, 0, 12)
            }
            row.addView(TextView(this).apply {
                text = "Если содержит: ${rule.phrase}"
                textSize = 16f
            })
            row.addView(TextView(this).apply {
                text = "MP3: ${Uri.parse(rule.audioUri).lastPathSegment ?: "выбранный файл"}"
                textSize = 12f
            })
            val actions = LinearLayout(this).apply { gravity = Gravity.END }
            actions.addView(Button(this).apply {
                text = "Тест"
                setOnClickListener {
                    SoundPlayer.play(this@MainActivity, Uri.parse(rule.audioUri), rule.repeat)
                }
            })
            actions.addView(Button(this).apply { text = "Изменить"; setOnClickListener { editRule(index) } })
            actions.addView(Button(this).apply {
                text = "Удалить"
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setMessage("Удалить правило «${rule.phrase}»?")
                        .setPositiveButton("Удалить") { _, _ ->
                            val all = RuleStore.get(this@MainActivity)
                            if (index < all.size) all.removeAt(index)
                            RuleStore.save(this@MainActivity, all)
                            refresh()
                        }
                        .setNegativeButton("Отмена", null)
                        .show()
                }
            })
            row.addView(actions)
            list.addView(row)
            list.addView(View(this).apply { setBackgroundColor(0xFFDDDDDD.toInt()) },
                LinearLayout.LayoutParams(-1, 1))
        }
    }

    private fun showLog() {
        val entries = RuleStore.getLog(this)
        AlertDialog.Builder(this)
            .setTitle("Журнал уведомлений")
            .setMessage(if (entries.isEmpty()) {
                "Пока уведомлений Aqara/Lumi нет. Проверь доступ к уведомлениям и вызови событие Aqara."
            } else entries.joinToString("\n\n"))
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    companion object { const val PICK_AUDIO = 101 }
}
