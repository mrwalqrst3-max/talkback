/*
 * Copyright 2026 Backtalk contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License. You may obtain a copy of
 * the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations under
 * the License.
 */

package com.google.android.accessibility.talkback.speech

import android.content.Context
import android.os.Bundle
import android.util.TypedValue
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.accessibility.talkback.R
import org.json.JSONObject

/**
 * Edits one of the pronunciation layer's two tables: the dictionary (text as it appears on screen to
 * how it is said) or the symbol table (a symbol to the word it is spoken as).
 *
 * <p>The screen shows every entry as "what is on screen: what is said", so a pair can be checked by
 * ear without opening anything. Adding is two fields and a button; changing or deleting an entry is
 * a long press, which is where the screen reader user expects an item's own actions.
 */
class PronunciationTableActivity : AppCompatActivity() {

  private val table: String
    get() = intent.getStringExtra(EXTRA_TABLE) ?: TABLE_DICTIONARY

  /** The removal list is a list of text to drop, not pairs, so it is shown and edited differently. */
  private val isList: Boolean
    get() = table == TABLE_REMOVALS

  private val titleRes: Int
    get() =
      when (table) {
        TABLE_SYMBOLS -> R.string.title_pref_pronunciation_symbols
        TABLE_REMOVALS -> R.string.title_pref_custom_removal
        else -> R.string.title_pref_pronunciation_dictionary
      }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setTitle(titleRes)
    show()
  }

  private fun show() {
    val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    val entries = read()
    column.addView(
      text(
        if (entries.isEmpty()) getString(R.string.pronunciation_table_empty)
        else getString(R.string.pronunciation_table_count, entries.size)))

    for ((from, to) in entries) {
      column.addView(if (isList) removalRow(from) else entryRow(from, to))
    }

    if (isList) {
      val itemField = EditText(this).apply { hint = getString(R.string.pronunciation_removal_hint) }
      column.addView(itemField)
      column.addView(
        button(getString(R.string.pronunciation_add)) {
          val item = itemField.text.toString().trim()
          if (item.isEmpty()) {
            speak(getString(R.string.pronunciation_need_both))
          } else {
            save(item, "")
            show()
          }
        })
    } else {
      val fromField = EditText(this).apply { hint = getString(R.string.pronunciation_from_hint) }
      val toField = EditText(this).apply { hint = getString(R.string.pronunciation_to_hint) }
      column.addView(fromField)
      column.addView(toField)
      column.addView(
        button(getString(R.string.pronunciation_add)) {
          val from = fromField.text.toString().trim()
          val to = toField.text.toString().trim()
          if (from.isEmpty() || to.isEmpty()) {
            speak(getString(R.string.pronunciation_need_both))
          } else {
            save(from, to)
            show()
          }
        })
    }

    setContentView(ScrollView(this).apply { addView(column) })
  }

  /** One entry, read as "on screen: said". A long press edits or deletes it. */
  private fun entryRow(from: String, to: String): TextView {
    val view = text(getString(R.string.pronunciation_entry, from, to))
    view.isClickable = true
    view.isFocusable = true
    view.setOnLongClickListener {
      editOrDelete(from, to)
      true
    }
    return view
  }

  /** One thing to remove. A long press deletes it. */
  private fun removalRow(item: String): TextView {
    val view = text(item)
    view.isClickable = true
    view.isFocusable = true
    view.setOnLongClickListener {
      remove(item)
      show()
      true
    }
    return view
  }

  private fun editOrDelete(from: String, to: String) {
    val field =
      EditText(this).apply {
        setText(to)
        setSelection(to.length)
      }
    AlertDialog.Builder(this)
      .setTitle(getString(R.string.pronunciation_edit_title, from))
      .setView(field)
      .setPositiveButton(R.string.pronunciation_save) { _, _ ->
        val value = field.text.toString().trim()
        if (value.isEmpty()) {
          speak(getString(R.string.pronunciation_need_both))
        } else {
          save(from, value)
        }
        show()
      }
      .setNeutralButton(R.string.pronunciation_delete) { _, _ ->
        remove(from)
        show()
      }
      .setNegativeButton(R.string.pronunciation_cancel, null)
      .show()
  }

  // The two tables are JSON objects in the pronunciation preferences file, which is the same file
  // TalkBackTextNormalizer reads, so an entry takes effect on the next thing spoken.

  private fun read(): List<Pair<String, String>> {
    val stored = prefs().getString(table, null) ?: return emptyList()
    if (isList) {
      return try {
        val array = org.json.JSONArray(stored)
        (0 until array.length())
          .mapNotNull { index -> array.optString(index, null) }
          .map { it to "" }
      } catch (e: org.json.JSONException) {
        emptyList()
      }
    }
    return try {
      val object0 = JSONObject(stored)
      object0
        .keys()
        .asSequence()
        .mapNotNull { key -> object0.optString(key, null)?.let { key to it } }
        .sortedBy { it.first }
        .toList()
    } catch (e: org.json.JSONException) {
      emptyList()
    }
  }

  private fun save(from: String, to: String) {
    val map = read().toMutableList()
    map.removeAll { it.first == from }
    map.add(from to to)
    write(map)
    speak(getString(R.string.pronunciation_saved, from, to))
  }

  private fun remove(from: String) {
    val map = read().toMutableList()
    map.removeAll { it.first == from }
    write(map)
    speak(getString(R.string.pronunciation_deleted, from))
  }

  private fun write(entries: List<Pair<String, String>>) {
    if (isList) {
      val array = org.json.JSONArray()
      for ((from, _) in entries) {
        array.put(from)
      }
      prefs().edit().putString(table, array.toString()).apply()
      return
    }
    val object0 = JSONObject()
    for ((from, to) in entries) {
      object0.put(from, to)
    }
    prefs().edit().putString(table, object0.toString()).apply()
  }

  private fun prefs() =
    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  private fun text(value: String): TextView =
    TextView(this).apply {
      text = value
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
      setPadding(24, 24, 24, 24)
      isFocusable = true
    }

  private fun button(label: String, action: () -> Unit): Button =
    Button(this).apply {
      text = label
      isFocusable = true
      setOnClickListener { action() }
    }

  /** Says what happened, since the change itself is silent. */
  private fun speak(message: String) {
    android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
  }

  companion object {
    /** The dictionary: text as it appears, and how it is said. */
    const val TABLE_DICTIONARY = "dictionary"

    /** The symbol table: a symbol, and the word it is spoken as. */
    const val TABLE_SYMBOLS = "symbols"

    /** The list of text removed before anything is spoken. */
    const val TABLE_REMOVALS = "removals"

    const val EXTRA_TABLE = "table"

    /** The same file TalkBackTextNormalizer reads. */
    private const val PREFS_NAME = "backtalk_pronunciation"
  }
}
