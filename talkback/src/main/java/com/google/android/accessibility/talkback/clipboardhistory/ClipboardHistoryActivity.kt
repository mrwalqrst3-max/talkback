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

package com.google.android.accessibility.talkback.clipboardhistory

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.accessibility.talkback.R
import com.google.android.accessibility.talkback.utils.ClipboardHistory
import com.google.android.accessibility.talkback.utils.ClipboardUtils

/**
 * Backtalk's list of the text it has copied, newest first.
 *
 * Android only lets the app with focus read the clipboard, so this list holds what Backtalk itself
 * copied: an item's text, the last phrase it spoke, a copied screen tree. Double tapping an entry
 * puts it back on the clipboard, ready to paste.
 */
class ClipboardHistoryActivity : AppCompatActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setTitle(R.string.title_clipboard_history)
    show()
  }

  private fun show() {
    val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    val entries = ClipboardHistory.entries(this)
    if (entries.isEmpty()) {
      column.addView(row(getString(R.string.clipboard_history_empty)))
    } else {
      for (entry in entries) {
        column.addView(entryRow(entry))
      }
      column.addView(
        button(R.string.clipboard_history_clear) {
          ClipboardHistory.clear(this)
          show()
        })
    }

    setContentView(ScrollView(this).apply { addView(column) })
  }

  /** A copy in the list: double tapping it copies it again and closes the list. */
  private fun entryRow(entry: String): TextView {
    val view = row(entry)
    view.isClickable = true
    view.isFocusable = true
    view.setOnClickListener {
      if (ClipboardUtils.copyToClipboard(this, entry)) {
        finish()
      }
    }
    return view
  }

  private fun row(text: CharSequence): TextView =
    TextView(this).apply {
      this.text = text
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
      setPadding(padding, padding, padding, padding)
      minHeight = minRowHeight
      gravity = android.view.Gravity.CENTER_VERTICAL
      // A row that is not a button must not be announced as one.
      if (!isClickable) {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
      }
    }

  private fun button(labelRes: Int, onClick: () -> Unit): Button =
    Button(this).apply {
      setText(labelRes)
      setOnClickListener { onClick() }
    }

  private val padding: Int
    get() = (16 * resources.displayMetrics.density).toInt()

  private val minRowHeight: Int
    get() = (48 * resources.displayMetrics.density).toInt()

  companion object {
    /** Opens the list, from the TalkBack menu. */
    @JvmStatic
    fun open(context: Context) {
      if (context == null) {
        return
      }
      context.startActivity(
        Intent(context, ClipboardHistoryActivity::class.java)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
      )
    }
  }
}
