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

package com.google.android.accessibility.talkback.menurules;

import static com.google.android.accessibility.talkback.contextmenu.TalkbackMenuProcessor.ORDER_COPY_TEXT;
import static com.google.android.accessibility.utils.Performance.EVENT_ID_UNTRACKED;

import android.content.Context;
import android.text.TextUtils;
import android.view.Menu;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import com.google.android.accessibility.talkback.Feedback;
import com.google.android.accessibility.talkback.Pipeline;
import com.google.android.accessibility.talkback.R;
import com.google.android.accessibility.talkback.analytics.TalkBackAnalytics;
import com.google.android.accessibility.talkback.contextmenu.ContextMenu;
import com.google.android.accessibility.talkback.contextmenu.ContextMenuItem;
import com.google.android.accessibility.talkback.utils.ClipboardHistory;
import com.google.android.accessibility.talkback.utils.ClipboardUtils;
import com.google.android.accessibility.utils.output.SpeechController;
import com.google.android.accessibility.utils.output.SpeechController.SpeakOptions;
import java.util.ArrayList;
import java.util.List;

/**
 * Copies the text of the item that has focus to the clipboard, from the Backtalk menu.
 *
 * <p>Backtalk already copies the last phrase it said, and it copies text in a field that is being
 * edited through the edit options. This adds the ordinary case in between: any item on the screen
 * whose text can be read, such as a message in a chat, a paragraph of a page, or a label.
 */
public class RuleCopyText extends NodeMenuRule {

  private final Pipeline.FeedbackReturner pipeline;

  public RuleCopyText(Pipeline.FeedbackReturner pipeline, TalkBackAnalytics analytics) {
    super(
        R.string.pref_show_context_menu_copy_text_setting_key,
        R.bool.pref_show_context_menu_copy_text_default);
    this.pipeline = pipeline;
  }

  @Override
  public boolean accept(Context context, AccessibilityNodeInfoCompat node) {
    return textOf(node).length() > 0;
  }

  @Override
  public CharSequence getUserFriendlyMenuName(Context context) {
    return context.getString(R.string.title_copy_text);
  }

  @Override
  public List<ContextMenuItem> getMenuItemsForNode(
      Context context, AccessibilityNodeInfoCompat node, boolean includeAncestors) {
    List<ContextMenuItem> items = new ArrayList<>();
    final CharSequence text = textOf(node);
    // TalkBack OV: CharSequence.isEmpty() is a Java 15 default method, only present from API 35, so
    // calling it here killed the service on Android 12 every time a node hint was spoken.
    if (text.length() == 0) {
      return items;
    }
    ContextMenuItem item =
        ContextMenu.createMenuItem(
            context,
            Menu.NONE,
            R.id.copy_text_menu,
            ORDER_COPY_TEXT,
            context.getString(R.string.title_copy_text));
    item.setOnMenuItemClickListener(
        menuItem -> {
          copy(context, text, node);
          return true;
        });
    items.add(item);
    return items;
  }

  @Override
  boolean isSubMenu() {
    return false;
  }

  /** Puts {@code text} on the clipboard and says so, because nothing else confirms it. */
  private void copy(Context context, CharSequence text, AccessibilityNodeInfoCompat node) {
    // The history keeps this copy, unless the text came from a password field.
    ClipboardHistory.beginCopy(ClipboardHistory.SOURCE_FOCUSED_COPY, node.isPassword());
    if (!ClipboardUtils.copyToClipboard(context, text)) {
      return;
    }
    pipeline.returnFeedback(
        EVENT_ID_UNTRACKED,
        Feedback.speech(
            context.getString(R.string.copy_text_done),
            SpeakOptions.create()
                .setQueueMode(SpeechController.QUEUE_MODE_INTERRUPT_AND_UNINTERRUPTIBLE_BY_NEW_SPEECH)));
  }

  /**
   * The text this item can copy: what it shows, then its content description, then the hint of a
   * text field, which is where some apps keep the text they do not expose any other way.
   */
  private static CharSequence textOf(AccessibilityNodeInfoCompat node) {
    CharSequence text = node.getText();
    if (TextUtils.isEmpty(text)) {
      text = node.getContentDescription();
    }
    if (TextUtils.isEmpty(text)) {
      text = node.getHintText();
    }
    return TextUtils.isEmpty(text) ? "" : text;
  }
}
