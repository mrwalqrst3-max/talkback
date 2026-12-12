/*
 * Copyright 2026 Team Obsidian Vanguard.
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
import android.content.res.Resources;
import com.google.android.accessibility.talkback.R;
import com.google.android.accessibility.utils.SharedPreferencesUtils;
import com.google.android.accessibility.utils.gestures.GestureConfiguration;
import com.google.android.libraries.accessibility.utils.log.LogUtils;

/**
 * Applies the user's "response speed" preference to the timing values that decide how quickly
 * TalkBack reacts to touches, typing and multi-tap gestures.
 *
 * <p>The user sets speed in one place; the individual TalkBack timing preferences are derived from
 * it, so the touch and typing timeouts and the multi-tap window always move together.
 */
public final class ResponseSpeed {
  private static final String TAG = "ResponseSpeed";

  /**
   * The shortest multi-tap window any level may use. A shorter window makes a double tap impossible
   * to perform: the second tap lands after the window and is read as a new touch, which loses the
   * focus and activates nothing. The touch and typing delays may be short, this one may not.
   */
  public static final int MULTI_TAP_FLOOR_MS = 300;

  /** One response speed level and the timing values it applies, in milliseconds. */
  public enum Level {
    FASTEST("fastest", /* touchFocusTimeoutMs= */ 150, /* typingFocusTimeoutMs= */ 150,
        /* multiTapTimeoutMs= */ MULTI_TAP_FLOOR_MS),
    FAST("fast", /* touchFocusTimeoutMs= */ 200, /* typingFocusTimeoutMs= */ 200,
        /* multiTapTimeoutMs= */ MULTI_TAP_FLOOR_MS),
    NORMAL("normal", /* touchFocusTimeoutMs= */ 250, /* typingFocusTimeoutMs= */ 250,
        /* multiTapTimeoutMs= */ MULTI_TAP_FLOOR_MS),
    RELAXED("relaxed", /* touchFocusTimeoutMs= */ 300, /* typingFocusTimeoutMs= */ 250,
        /* multiTapTimeoutMs= */ 350);

    private final String value;
    private final int touchFocusTimeoutMs;
    private final int typingFocusTimeoutMs;
    private final int multiTapTimeoutMs;

    Level(String value, int touchFocusTimeoutMs, int typingFocusTimeoutMs, int multiTapTimeoutMs) {
      this.value = value;
      this.touchFocusTimeoutMs = touchFocusTimeoutMs;
      this.typingFocusTimeoutMs = typingFocusTimeoutMs;
      this.multiTapTimeoutMs = multiTapTimeoutMs;
    }

    public String getValue() {
      return value;
    }

    public int getTouchFocusTimeoutMs() {
      return touchFocusTimeoutMs;
    }

    public int getTypingFocusTimeoutMs() {
      return typingFocusTimeoutMs;
    }

    public int getMultiTapTimeoutMs() {
      return multiTapTimeoutMs;
    }
  }

  /** Returns the level for a stored preference value, falling back to {@link Level#FAST}. */
  public static Level fromValue(String value) {
    if (value != null) {
      for (Level level : Level.values()) {
        if (level.value.equals(value)) {
          return level;
        }
      }
    }
    return Level.FAST;
  }

  /** Returns the level the user has chosen. */
  public static Level getLevel(SharedPreferences prefs, Resources res) {
    return fromValue(
        SharedPreferencesUtils.getStringPref(
            prefs,
            res,
            R.string.pref_response_speed_key,
            R.string.pref_response_speed_default));
  }

  /**
   * Writes the timings of the chosen speed into the TalkBack timing preferences and into the gesture
   * configuration. Safe to call repeatedly: it only writes values that differ.
   */
  public static void apply(Context context, SharedPreferences prefs) {
    if (context == null || prefs == null) {
      return;
    }
    Resources res = context.getResources();
    Level level = getLevel(prefs, res);
    writeTimeout(prefs, res, R.string.pref_touch_focus_time_out_key, level.getTouchFocusTimeoutMs());
    writeTimeout(
        prefs, res, R.string.pref_typing_focus_time_out_key, level.getTypingFocusTimeoutMs());
    GestureConfiguration.setMultiTapTimeoutMs(
        Math.max(MULTI_TAP_FLOOR_MS, level.getMultiTapTimeoutMs()));
    // Devices below Android 13 do not read the two preferences above; they use this delay instead.
    // TalkBack subtracts 50 ms from the stored value to cover IPC overhead, so do the same here.
    GestureConfiguration.setLegacyTouchDelayMs(Math.max(0, level.getTouchFocusTimeoutMs() - 50));
    LogUtils.v(
        TAG,
        "response speed=%s touch=%d typing=%d multiTap=%d",
        level.getValue(),
        level.getTouchFocusTimeoutMs(),
        level.getTypingFocusTimeoutMs(),
        level.getMultiTapTimeoutMs());
  }

  private static void writeTimeout(
      SharedPreferences prefs, Resources res, int keyResId, int valueMs) {
    String wanted = String.valueOf(valueMs);
    if (!wanted.equals(prefs.getString(res.getString(keyResId), null))) {
      SharedPreferencesUtils.putStringPref(prefs, res, keyResId, wanted);
    }
  }

  private ResponseSpeed() {}
}
