/*
 * Copyright (C) 2026 The Backtalk Authors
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

import static com.google.android.accessibility.utils.output.SpeechController.QUEUE_MODE_INTERRUPT;
import static com.google.android.accessibility.utils.output.SpeechController.QUEUE_MODE_QUEUE;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import com.google.android.accessibility.talkback.Feedback;
import com.google.android.accessibility.talkback.Pipeline;
import com.google.android.accessibility.talkback.R;
import com.google.android.accessibility.utils.AccessibilityNodeInfoUtils;
import com.google.android.accessibility.utils.AccessibilityServiceCompatUtils;
import com.google.android.accessibility.utils.Performance.EventId;
import com.google.android.accessibility.utils.output.FeedbackItem;
import com.google.android.accessibility.utils.output.SpeechController.SpeakOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Backtalk: reads the whole screen as one continuous text, and reads a single item literally.
 *
 * <p>The whole-screen command walks the active window in reading order, joins the readable parts
 * with a comma and a newline so the boundaries are audible, drops parts shorter than {@link
 * #MIN_ITEM_CHARS} characters and parts the current app's content blacklist covers, then speaks the
 * result in batches of at most {@link #MAX_BATCH_CHARS} characters so speech can be stopped
 * promptly.
 *
 * <p>The literal command reads one item through the same speech path with {@link
 * FeedbackItem#FLAG_LITERAL_TEXT} set on the utterance, which is what the pronunciation layer
 * (dictionary, symbol and number rules) must honor by leaving the text alone. That layer does not
 * exist yet, so the flag is currently a passthrough and the item is spoken as it is written.
 */
public class ScreenReadActor {

  private static final String TAG = "ScreenReadActor";

  /** Longest piece of text spoken in one utterance. */
  public static final int MAX_BATCH_CHARS = 2000;

  /** Readable parts shorter than this many characters are left out of the joined screen text. */
  public static final int MIN_ITEM_CHARS = 2;

  /** Shared preferences file holding per-app content blacklists. */
  private static final String PREFS_NAME = "backtalk_screen_read";

  private static final String BLACKLIST_KEY_PREFIX = "content_blacklist:";

  private final AccessibilityService service;

  private final SharedPreferences prefs;

  private Pipeline.FeedbackReturner pipeline;

  ////////////////////////////////////////////////////////////////////////////////////////////////
  // State

  /** Read-only state, for event-interpreters to read this actor's state. */
  public final class State {

    /** How many speech batches the most recent read was split into. */
    public int getLastBatchCount() {
      return lastBatchCount;
    }

    /** Whether the most recent read was the literal one. */
    public boolean isLastReadLiteral() {
      return lastReadLiteral;
    }

    /** Whether the most recent read was empty, so nothing was spoken. */
    public boolean wasLastReadEmpty() {
      return lastReadEmpty;
    }
  }

  public final State state = new State();

  private int lastBatchCount;
  private boolean lastReadLiteral;
  private boolean lastReadEmpty;

  ////////////////////////////////////////////////////////////////////////////////////////////////
  // Construction

  public ScreenReadActor(AccessibilityService service) {
    this.service = service;
    this.prefs = service.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public void setPipeline(Pipeline.FeedbackReturner pipeline) {
    this.pipeline = pipeline;
  }

  ////////////////////////////////////////////////////////////////////////////////////////////////
  // Commands

  /** Reads every readable part of the current screen as one text, in reading order. */
  public void readScreen(EventId eventId) {
    AccessibilityNodeInfoCompat root = AccessibilityServiceCompatUtils.getRootInActiveWindow(service);
    String text = (root == null) ? "" : joinScreenText(root, getContentBlacklist(rootPackage(root)));
    speak(text, /* literal= */ false, eventId);
  }

  /**
   * Reads the focused item literally: the same item and the same speech path, with the pronunciation
   * layer switched off for this utterance, so what is spoken is what is written.
   */
  public void readLiteral(EventId eventId) {
    AccessibilityNodeInfoCompat root = AccessibilityServiceCompatUtils.getRootInActiveWindow(service);
    if (root == null) {
      speak("", /* literal= */ true, eventId);
      return;
    }
    @Nullable AccessibilityNodeInfoCompat focused = findFocusedNode(root);
    @Nullable CharSequence focusedText =
        (focused == null) ? null : AccessibilityNodeInfoUtils.getNodeText(focused);
    if (TextUtils.isEmpty(focusedText)) {
      // Nothing is focused, or the focused item carries no text: read the whole screen literally.
      speak(joinScreenText(root, getContentBlacklist(rootPackage(root))), /* literal= */ true, eventId);
      return;
    }
    speak(focusedText.toString(), /* literal= */ true, eventId);
  }

  ////////////////////////////////////////////////////////////////////////////////////////////////
  // Content blacklist

  /** Returns the content blacklist of one app, which is empty until the user adds to it. */
  public List<String> getContentBlacklist(String packageName) {
    String stored = prefs.getString(BLACKLIST_KEY_PREFIX + packageName, "");
    List<String> entries = new ArrayList<>();
    if (TextUtils.isEmpty(stored)) {
      return entries;
    }
    for (String line : stored.split("\n")) {
      String trimmed = line.trim();
      if (!trimmed.isEmpty()) {
        entries.add(trimmed);
      }
    }
    return entries;
  }

  /** Replaces the content blacklist of one app. An empty list clears it. */
  public void setContentBlacklist(String packageName, List<String> entries) {
    SharedPreferences.Editor editor = prefs.edit();
    if (entries.isEmpty()) {
      editor.remove(BLACKLIST_KEY_PREFIX + packageName);
    } else {
      editor.putString(BLACKLIST_KEY_PREFIX + packageName, String.join("\n", entries));
    }
    editor.apply();
  }

  ////////////////////////////////////////////////////////////////////////////////////////////////
  // Screen text

  /** Walks the window in reading order and joins the readable parts. */
  private String joinScreenText(
      AccessibilityNodeInfoCompat node, List<String> contentBlacklist) {
    List<String> parts = new ArrayList<>();
    collectReadableParts(node, contentBlacklist, parts);
    return String.join(",\n", parts);
  }

  private void collectReadableParts(
      AccessibilityNodeInfoCompat node, List<String> contentBlacklist, List<String> out) {
    @Nullable CharSequence nodeText = AccessibilityNodeInfoUtils.getNodeText(node);
    if (!TextUtils.isEmpty(nodeText) && AccessibilityNodeInfoUtils.isVisible(node)) {
      String text = nodeText.toString().trim();
      if (text.length() >= MIN_ITEM_CHARS
          && !isBlacklisted(text, contentBlacklist)
          && (out.isEmpty() || !out.get(out.size() - 1).equals(text))) {
        out.add(text);
      }
    }
    for (int i = 0; i < node.getChildCount(); i++) {
      @Nullable AccessibilityNodeInfoCompat child = node.getChild(i);
      if (child != null) {
        collectReadableParts(child, contentBlacklist, out);
      }
    }
  }

  private static boolean isBlacklisted(String text, List<String> contentBlacklist) {
    if (contentBlacklist.isEmpty()) {
      return false;
    }
    String lower = text.toLowerCase(Locale.getDefault());
    for (String entry : contentBlacklist) {
      if (lower.contains(entry.toLowerCase(Locale.getDefault()))) {
        return true;
      }
    }
    return false;
  }

  private static @Nullable AccessibilityNodeInfoCompat findFocusedNode(
      AccessibilityNodeInfoCompat root) {
    @Nullable
    AccessibilityNodeInfoCompat accessibilityFocus =
        root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
    if (accessibilityFocus != null) {
      return accessibilityFocus;
    }
    return root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
  }

  private static String rootPackage(AccessibilityNodeInfoCompat root) {
    @Nullable CharSequence packageName = root.getPackageName();
    return (packageName == null) ? "" : packageName.toString();
  }

  ////////////////////////////////////////////////////////////////////////////////////////////////
  // Speech

  private void speak(String text, boolean literal, EventId eventId) {
    lastReadLiteral = literal;
    if (TextUtils.isEmpty(text)) {
      lastBatchCount = 0;
      lastReadEmpty = true;
      pipeline.returnFeedback(eventId, Feedback.speech(service.getString(R.string.read_screen_empty)));
      return;
    }
    lastReadEmpty = false;
    List<String> batches = splitIntoBatches(text, MAX_BATCH_CHARS);
    lastBatchCount = batches.size();
    for (int i = 0; i < batches.size(); i++) {
      SpeakOptions options = SpeakOptions.create();
      options.setQueueMode(i == 0 ? QUEUE_MODE_INTERRUPT : QUEUE_MODE_QUEUE);
      if (literal) {
        // Carried on the utterance so the pronunciation layer can skip its rewrites. Until that
        // layer exists this is a passthrough, and the text is spoken unchanged either way.
        options.setFlags(FeedbackItem.FLAG_LITERAL_TEXT);
      }
      pipeline.returnFeedback(eventId, Feedback.speech(batches.get(i), options));
    }
  }

  /**
   * Splits text into batches of at most {@code maxChars} characters, preferring to break at
   * whitespace and never splitting a surrogate pair.
   */
  static List<String> splitIntoBatches(String text, int maxChars) {
    List<String> batches = new ArrayList<>();
    int start = 0;
    while (start < text.length()) {
      int end = Math.min(start + maxChars, text.length());
      if (end < text.length()) {
        int lastBreak = -1;
        for (int i = end - 1; i > start; i--) {
          if (Character.isWhitespace(text.charAt(i))) {
            lastBreak = i;
            break;
          }
        }
        if (lastBreak > start) {
          end = lastBreak + 1;
        }
        if (end > start + 1 && Character.isHighSurrogate(text.charAt(end - 1))) {
          end--;
        }
      }
      batches.add(text.substring(start, end));
      start = end;
    }
    return batches;
  }

}
