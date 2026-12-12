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
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import com.google.android.libraries.accessibility.utils.log.LogUtils;

/**
 * The texts the user keeps to paste again: favourites.
 *
 * <p>The list is newest first and kept between sessions. There is no limit on how many it holds,
 * because the limit in the original app was a paid-account limit and this app has no accounts.
 * Adding a text that is already there moves it to the front instead of adding a second copy.
 */
public final class Favorites {

  private static final String TAG = "Favorites";

  /** A file of its own, so the list never weighs on TalkBack's settings. */
  private static final String PREFS_NAME = "backtalk_favorites";

  private static final String KEY_ENTRIES = "entries";

  /** The text was not in the list and is now at the front. */
  public static final int ADDED = 0;

  /** The text was already in the list and was moved to the front. */
  public static final int MOVED_TO_FRONT = 1;

  private Favorites() {}

  /**
   * Adds {@code text} to the front of the list, or moves it there if it is already in it.
   *
   * @return {@link #ADDED} or {@link #MOVED_TO_FRONT}, or -1 when there was nothing to add
   */
  public static int add(Context context, CharSequence text) {
    if (context == null || TextUtils.isEmpty(text)) {
      return -1;
    }
    String entry = text.toString().trim();
    if (entry.isEmpty()) {
      return -1;
    }
    List<String> entries = entries(context);
    boolean existed = entries.remove(entry);
    entries.add(0, entry);
    save(context, entries);
    return existed ? MOVED_TO_FRONT : ADDED;
  }

  /** The favourites, newest first. Never null. */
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
        String entry = array.optString(i, "");
        if (!TextUtils.isEmpty(entry)) {
          entries.add(entry);
        }
      }
    } catch (JSONException e) {
      LogUtils.w(TAG, "Could not read the favourites: %s", e.getMessage());
      return new ArrayList<>();
    }
    return entries;
  }

  /** Changes the text of one favourite. An empty text is refused, so a favourite never vanishes. */
  public static boolean set(Context context, int index, CharSequence text) {
    if (context == null || TextUtils.isEmpty(text)) {
      return false;
    }
    String entry = text.toString().trim();
    if (entry.isEmpty()) {
      return false;
    }
    List<String> entries = entries(context);
    if (index < 0 || index >= entries.size()) {
      return false;
    }
    entries.set(index, entry);
    save(context, entries);
    return true;
  }

  /** Removes one favourite. */
  public static boolean remove(Context context, int index) {
    if (context == null) {
      return false;
    }
    List<String> entries = entries(context);
    if (index < 0 || index >= entries.size()) {
      return false;
    }
    entries.remove(index);
    save(context, entries);
    return true;
  }

  private static void save(Context context, List<String> entries) {
    JSONArray array = new JSONArray();
    for (String entry : entries) {
      array.put(entry);
    }
    JSONObject wrapper = new JSONObject();
    try {
      wrapper.put(KEY_ENTRIES, array);
    } catch (JSONException e) {
      LogUtils.w(TAG, "Could not write the favourites: %s", e.getMessage());
      return;
    }
    prefs(context).edit().putString(KEY_ENTRIES, wrapper.toString()).apply();
  }

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }
}
