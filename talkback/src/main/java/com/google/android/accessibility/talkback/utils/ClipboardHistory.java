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

package com.google.android.accessibility.talkback.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import com.google.android.accessibility.talkback.R;
import com.google.android.libraries.accessibility.utils.log.LogUtils;
import com.google.android.accessibility.utils.SharedPreferencesUtils;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Remembers text the user copied with Backtalk, newest first.
 *
 * <p>Only a deliberate copy of the item the user is on is kept by default. Other copies Backtalk
 * makes on its own, such as the last phrase it spoke or a copied screen tree, are kept only when
 * the user turns on "record everything", which is off by default.
 *
 * <p>Nothing that looks like a password, a card number or a one-time code is ever kept, text from
 * a password field is never kept, and switching the list off stops all recording and erases what
 * was already stored.
 *
 * <p>Android 10 and later only let the app with focus, or the keyboard in use, read the clipboard,
 * so Backtalk cannot watch the whole system clipboard. It records the copies it makes itself.
 */
public final class ClipboardHistory {

  private static final String TAG = "ClipboardHistory";

  /** A file of its own, so a long history never weighs on TalkBack's settings. */
  private static final String PREFS_NAME = "backtalk_clipboard_history";

  private static final String KEY_ENTRIES = "entries";

  /** The copy the user asked for: the text of the item they were on. */
  public static final int SOURCE_FOCUSED_COPY = 0;

  /** A copy Backtalk made on its own, kept only when the user turns that on. */
  public static final int SOURCE_OTHER = 1;

  /** How many copies to keep. Old ones fall off the end. */
  private static final int MAX_ENTRIES = 40;

  /** A single copy longer than this is kept, shortened, so the history stays small. */
  private static final int MAX_ENTRY_LENGTH = 4000;

  /** Nine or more digits in a row: a card number, an account number, a long code. */
  private static final Pattern LONG_DIGIT_RUN = Pattern.compile("\\d{9,}");

  /** A short run of digits on its own: a one-time code. */
  private static final Pattern CODE_ONLY = Pattern.compile("^\\d{4,8}$");

  /** What the copy in progress is, set by the caller that knows, read by the copy itself. */
  private static int pendingSource = SOURCE_OTHER;

  private static boolean pendingFromPasswordField = false;

  private ClipboardHistory() {}

  /**
   * Says what the copy about to happen is, so the history can decide whether to keep it. A copy
   * that never announces itself counts as one Backtalk made on its own.
   */
  public static void beginCopy(int source, boolean fromPasswordField) {
    pendingSource = source;
    pendingFromPasswordField = fromPasswordField;
  }

  /**
   * Records a copy that just happened, if it is allowed. Called from the one place Backtalk puts
   * text on the clipboard.
   */
  public static void record(Context context, CharSequence text) {
    int source = pendingSource;
    boolean fromPasswordField = pendingFromPasswordField;
    pendingSource = SOURCE_OTHER;
    pendingFromPasswordField = false;

    if (context == null || TextUtils.isEmpty(text)) {
      return;
    }
    if (!isEnabled(context)) {
      // Off means off: stop writing, and drop what was kept before.
      clear(context);
      return;
    }
    if (source != SOURCE_FOCUSED_COPY && !recordsEverything(context)) {
      return;
    }
    if (fromPasswordField || looksLikeSecret(text.toString())) {
      return;
    }

    String entry = text.toString();
    if (entry.length() > MAX_ENTRY_LENGTH) {
      entry = entry.substring(0, MAX_ENTRY_LENGTH);
    }

    List<String> entries = entries(context);
    if (!entries.isEmpty() && entries.get(0).equals(entry)) {
      return;
    }
    entries.add(0, entry);
    while (entries.size() > MAX_ENTRIES) {
      entries.remove(entries.size() - 1);
    }
    save(context, entries);
  }

  /** Whether the user keeps the list at all. Off means nothing is recorded and nothing is kept. */
  public static boolean isEnabled(Context context) {
    if (context == null) {
      return false;
    }
    return SharedPreferencesUtils.getSharedPreferences(context)
        .getBoolean(
            context.getString(R.string.pref_show_context_menu_clipboard_history_setting_key),
            context.getResources().getBoolean(R.bool.pref_show_context_menu_clipboard_history_default));
  }

  /** Whether the user also keeps the copies Backtalk makes on its own. Off by default. */
  public static boolean recordsEverything(Context context) {
    if (context == null) {
      return false;
    }
    return SharedPreferencesUtils.getSharedPreferences(context)
        .getBoolean(
            context.getString(R.string.pref_clipboard_history_record_everything_setting_key),
            context.getResources()
                .getBoolean(R.bool.pref_clipboard_history_record_everything_default));
  }

  /** The remembered copies, newest first. Never null. */
  public static List<String> entries(Context context) {
    if (context == null) {
      return new ArrayList<>();
    }
    String stored = prefs(context).getString(KEY_ENTRIES, null);
    if (TextUtils.isEmpty(stored)) {
      return new ArrayList<>();
    }
    List<String> entries = new ArrayList<>();
    try {
      JSONArray array = new JSONArray(stored);
      for (int i = 0; i < array.length(); i++) {
        @Nullable String entry = array.optString(i, null);
        if (!TextUtils.isEmpty(entry)) {
          entries.add(entry);
        }
      }
    } catch (JSONException e) {
      LogUtils.w(TAG, "Could not read the clipboard history: %s", e.getMessage());
      return new ArrayList<>();
    }
    return entries;
  }

  /** Forgets every remembered copy. */
  public static void clear(Context context) {
    if (context == null) {
      return;
    }
    prefs(context).edit().remove(KEY_ENTRIES).apply();
  }

  /**
   * Whether text looks like something that must not be kept: a long run of digits, a card number
   * written with spaces or dashes, or a short code on its own.
   */
  static boolean looksLikeSecret(String text) {
    String trimmed = text.trim();
    if (trimmed.isEmpty()) {
      return true;
    }
    if (CODE_ONLY.matcher(trimmed).matches()) {
      return true;
    }
    if (LONG_DIGIT_RUN.matcher(trimmed).find()) {
      return true;
    }
    // A card number written in groups, such as 4111 1111 1111 1111.
    String digitsOnly = trimmed.replaceAll("[\\s-]", "");
    return digitsOnly.length() >= 12 && digitsOnly.matches("\\d+");
  }

  private static void save(Context context, List<String> entries) {
    JSONArray array = new JSONArray();
    for (String entry : Collections.unmodifiableList(entries)) {
      array.put(entry);
    }
    JSONObject wrapper = new JSONObject();
    try {
      wrapper.put(KEY_ENTRIES, array);
    } catch (JSONException e) {
      LogUtils.w(TAG, "Could not write the clipboard history: %s", e.getMessage());
      return;
    }
    prefs(context).edit().putString(KEY_ENTRIES, wrapper.toString()).apply();
  }

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }
}
