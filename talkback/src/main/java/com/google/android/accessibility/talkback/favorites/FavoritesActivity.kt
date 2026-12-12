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

package com.google.android.accessibility.talkback.favorites

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.accessibility.talkback.R
import com.google.android.accessibility.talkback.TalkBackService
import com.google.android.accessibility.talkback.actor.FavoritesActor
import com.google.android.accessibility.utils.Performance.EVENT_ID_UNTRACKED

/**
 * Backtalk's list of favourites: texts the user saved to paste again, newest first.
 *
 * Activating one puts it into the field he opened the list from, or on the clipboard when there is
 * no field, and closes the list. A long press opens the edit and delete choice for that text.
 */
class FavoritesActivity : AppCompatActivity() {

  private val actor: FavoritesActor?
    get() = TalkBackService.getInstance()?.favoritesActor

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setTitle(R.string.title_favorites)
    show()
  }

  private fun show() {
    val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    val items = actor?.entries() ?: emptyList()
    if (items.isEmpty()) {
      column.addView(text(getString(R.string.favorites_empty)))
    } else {
      items.forEachIndexed { index, item -> column.addView(itemRow(index, item)) }
    }

    setContentView(ScrollView(this).apply { addView(column) })
  }

  /** One favourite: activating it pastes it, a long press edits or deletes it. */
  private fun itemRow(index: Int, item: String): TextView {
    val view = text(item)
    view.isClickable = true
    view.isFocusable = true
    view.setOnClickListener {
      actor?.paste(index, EVENT_ID_UNTRACKED)
      finish()
    }
    view.setOnLongClickListener {
      showEditDialog(index, item)
      true
    }
    return view
  }

  /** Edits the text of a favourite, or deletes it. Deleting is its own button, not a side effect. */
  private fun showEditDialog(index: Int, item: String) {
    val field =
      EditText(this).apply {
        setText(item)
        setSelection(item.length)
      }
    AlertDialog.Builder(this)
      .setTitle(R.string.favorites_edit_title)
      .setView(field)
      .setPositiveButton(R.string.favorites_save) { _, _ ->
        actor?.edit(index, field.text.toString(), EVENT_ID_UNTRACKED)
        show()
      }
      .setNeutralButton(R.string.favorites_delete) { _, _ ->
        actor?.remove(index, EVENT_ID_UNTRACKED)
        show()
      }
      .setNegativeButton(R.string.favorites_cancel, null)
      .show()
  }

  private fun text(value: String): TextView =
    TextView(this).apply {
      text = value
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
      setPadding(24, 24, 24, 24)
    }

  companion object {
    /** Opens the favourites list. The actor remembers the field to paste into before this runs. */
    @JvmStatic
    fun open(context: Context) {
      val intent =
        Intent(context, FavoritesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      context.startActivity(intent)
    }
  }
}
