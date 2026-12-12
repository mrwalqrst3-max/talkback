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

package com.google.android.accessibility.talkback.actor;

import android.accessibilityservice.AccessibilityService;
import android.text.TextUtils;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import com.google.android.accessibility.talkback.Feedback;
import com.google.android.accessibility.talkback.Pipeline;
import com.google.android.accessibility.talkback.R;
import com.google.android.accessibility.talkback.favorites.FavoritesActivity;
import com.google.android.accessibility.talkback.utils.ClipboardUtils;
import com.google.android.accessibility.talkback.utils.Favorites;
import com.google.android.accessibility.utils.AccessibilityNodeInfoUtils;
import com.google.android.accessibility.utils.AccessibilityServiceCompatUtils;
import com.google.android.accessibility.utils.Performance.EventId;
import com.google.android.accessibility.utils.output.SpeechController.SpeakOptions;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Keeps the user's favourites and puts one back into the field he is writing in.
 *
 * <p>A favourite is a piece of text he saved to paste again, such as an address, a code phrase or a
 * sentence he writes often. The list has no limit, and adding a text that is already in it moves it
 * to the front rather than adding a second copy.
 *
 * <p>Pasting only ever goes into a field that is still editable, and only through the field's own
 * paste action, so nothing is typed into a place that cannot take it. When there is no such field,
 * the text is put on the clipboard and Backtalk says so, instead of pretending it was pasted.
 */
public class FavoritesActor {

  private final AccessibilityService service;

  private Pipeline.FeedbackReturner pipeline;

  /** The field that had input focus when the list was opened, if there was one. */
  private @Nullable AccessibilityNodeInfoCompat pasteTarget;

  public FavoritesActor(AccessibilityService service) {
    this.service = service;
  }

  /** Read-only state, for event-interpreters to read this actor's state. */
  public final class State {

    /** How many favourites the user has. */
    public int getCount() {
      return Favorites.entries(service).size();
    }
  }

  public final State state = new State();

  public void setPipeline(Pipeline.FeedbackReturner pipeline) {
    this.pipeline = pipeline;
  }

  /** The favourites, newest first. */
  public List<String> entries() {
    return Favorites.entries(service);
  }

  /**
   * Adds the text of the item that has focus to the front of the favourites, and says whether it
   * was added or moved.
   */
  public void addFocused(EventId eventId) {
    CharSequence text = focusedText();
    if (TextUtils.isEmpty(text)) {
      speak(eventId, service.getString(R.string.favorites_no_text));
      return;
    }
    int result = Favorites.add(service, text);
    if (result == Favorites.ADDED) {
      speak(eventId, service.getString(R.string.favorites_added));
    } else if (result == Favorites.MOVED_TO_FRONT) {
      speak(eventId, service.getString(R.string.favorites_moved_to_front));
    }
  }

  /** Remembers the field to paste into, then opens the list. */
  public void openList() {
    AccessibilityNodeInfoCompat root = AccessibilityServiceCompatUtils.getRootInActiveWindow(service);
    AccessibilityNodeInfoCompat focused = null;
    if (root != null) {
      focused = root.findFocus(AccessibilityNodeInfoCompat.FOCUS_INPUT);
    }
    pasteTarget = (focused != null && focused.isEditable()) ? focused : null;
    FavoritesActivity.open(service);
  }

  /**
   * Puts one favourite into the field the list was opened from. When there is no such field, or the
   * field no longer takes a paste, the text goes to the clipboard and Backtalk says so.
   */
  public void paste(int index, EventId eventId) {
    List<String> entries = entries();
    if (index < 0 || index >= entries.size()) {
      return;
    }
    String text = entries.get(index);
    @Nullable AccessibilityNodeInfoCompat target = pasteTarget;
    boolean copied = ClipboardUtils.copyToClipboard(service, text);
    if (target != null && target.isEditable()) {
      boolean pasted = target.performAction(AccessibilityNodeInfoCompat.ACTION_PASTE);
      if (pasted) {
        speak(eventId, service.getString(R.string.favorites_pasted));
        return;
      }
    }
    if (copied) {
      speak(eventId, service.getString(R.string.favorites_copied));
    }
  }

  /** Changes the text of one favourite. An empty text is refused. */
  public void edit(int index, String newText, EventId eventId) {
    if (Favorites.set(service, index, newText)) {
      speak(eventId, service.getString(R.string.favorites_edited));
    } else {
      speak(eventId, service.getString(R.string.favorites_empty_edit));
    }
  }

  /** Removes one favourite. */
  public void remove(int index, EventId eventId) {
    if (Favorites.remove(service, index)) {
      speak(eventId, service.getString(R.string.favorites_removed));
    }
  }

  /**
   * The text of the item the user is on: what it shows, then its description, then the hint of a
   * text field, which is where some apps keep the text they do not expose any other way.
   */
  private CharSequence focusedText() {
    AccessibilityNodeInfoCompat root = AccessibilityServiceCompatUtils.getRootInActiveWindow(service);
    if (root == null) {
      return "";
    }
    AccessibilityNodeInfoCompat focused =
        root.findFocus(AccessibilityNodeInfoCompat.FOCUS_ACCESSIBILITY);
    if (focused == null) {
      focused = root.findFocus(AccessibilityNodeInfoCompat.FOCUS_INPUT);
    }
    if (focused == null) {
      return "";
    }
    CharSequence text = AccessibilityNodeInfoUtils.getNodeText(focused);
    if (TextUtils.isEmpty(text)) {
      text = focused.getHintText();
    }
    return TextUtils.isEmpty(text) ? "" : text;
  }

  /** Says what happened, because none of these actions changes anything the user can see. */
  private void speak(EventId eventId, String message) {
    if (pipeline == null) {
      return;
    }
    pipeline.returnFeedback(
        eventId,
        Feedback.speech(
            message,
            SpeakOptions.create()
                .setQueueMode(
                    com.google.android.accessibility.utils.output.SpeechController
                        .QUEUE_MODE_INTERRUPT_AND_UNINTERRUPTIBLE_BY_NEW_SPEECH)));
  }
}
