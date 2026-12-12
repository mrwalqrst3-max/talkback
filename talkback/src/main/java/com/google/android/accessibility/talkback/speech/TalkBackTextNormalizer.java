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

package com.google.android.accessibility.talkback.speech;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import com.google.android.accessibility.talkback.R;
import com.google.android.accessibility.utils.SharedPreferencesUtils;
import com.google.android.accessibility.utils.output.TextNormalizer;
import com.google.android.libraries.accessibility.utils.log.LogUtils;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Backtalk's pronunciation layer: reads the user's switches and passes the text through
 * {@link PronunciationRules}.
 *
 * <p>Every switch defaults to the off state the spec asks for, so a new install speaks exactly what
 * the engine would have spoken without this layer. The dictionary and the symbol table are kept in
 * their own preferences file and are empty until the user adds entries.
 */
public class TalkBackTextNormalizer implements TextNormalizer {

  private static final String TAG = "TalkBackTextNormalizer";

  /** The user's dictionary and symbol table, in a file of their own. */
  private static final String PREFS_NAME = "backtalk_pronunciation";

  private static final String KEY_DICTIONARY = "dictionary";

  private static final String KEY_SYMBOLS = "symbols";

  private final Context context;

  public TalkBackTextNormalizer(Context context) {
    this.context = context.getApplicationContext();
  }

  @Override
  public String normalize(CharSequence text, boolean literalReading) {
    if (TextUtils.isEmpty(text)) {
      return "";
    }
    if (literalReading) {
      // A literal reading is the user asking for the characters as they are.
      return text.toString();
    }
    PronunciationRules.Settings settings = new PronunciationRules.Settings();
    settings.numbersDigitByDigit = bool(R.string.pref_speak_numbers_digit_by_digit_key,
        R.bool.pref_speak_numbers_digit_by_digit_default);
    settings.stripTashkeel =
        bool(R.string.pref_strip_tashkeel_key, R.bool.pref_strip_tashkeel_default);
    settings.symbolsSpoken =
        bool(R.string.pref_speak_symbols_key, R.bool.pref_speak_symbols_default);
    settings.removeEmoji = bool(R.string.pref_remove_emoji_key, R.bool.pref_remove_emoji_default);
    String punctuationMode = punctuationMode();
    settings.punctuation = punctuationNames(/* everyMark= */ "all".equals(punctuationMode));
    settings.punctuationSpoken =
        !"off".equals(punctuationMode) && !settings.punctuation.isEmpty();
    settings.customRemovals = removals();
    settings.emojiMode = emojiMode();
    settings.emojiNames = emojiNames();
    settings.dictionaryIsRegex =
        bool(R.string.pref_dictionary_regex_key, R.bool.pref_dictionary_regex_default);
    settings.dictionary = map(KEY_DICTIONARY);
    settings.symbols = map(KEY_SYMBOLS);
    return PronunciationRules.apply(text.toString(), settings, /* literalReading= */ false);
  }

  @Override
  public java.util.List<String> splitForSpeech(String normalizedText) {
    if (!bool(R.string.pref_split_mixed_direction_key, R.bool.pref_split_mixed_direction_default)
        || TextUtils.isEmpty(normalizedText)) {
      return java.util.Collections.singletonList(normalizedText);
    }
    java.util.List<String> runs = PronunciationRules.splitMixedDirection(normalizedText);
    java.util.List<String> usable = new java.util.ArrayList<>();
    for (String run : runs) {
      if (!TextUtils.isEmpty(run.trim())) {
        usable.add(run);
      }
    }
    if (usable.size() < 2) {
      return java.util.Collections.singletonList(normalizedText);
    }
    return usable;
  }

  private boolean bool(int keyRes, int defaultRes) {
    return SharedPreferencesUtils.getSharedPreferences(context)
        .getBoolean(context.getString(keyRes), context.getResources().getBoolean(defaultRes));
  }

  /**
   * The names the punctuation marks are spoken as. They live in the app's strings, not in the rules,
   * so the same rules can serve another language later.
   */
  private Map<String, String> punctuationNames(boolean everyMark) {
    Map<String, String> names = new HashMap<>();
    addMark(names, everyMark, R.string.pref_punctuation_mark_comma_key,
        R.bool.pref_punctuation_mark_comma_default, R.string.punctuation_name_comma, "\u060C", ",");
    addMark(names, everyMark, R.string.pref_punctuation_mark_period_key,
        R.bool.pref_punctuation_mark_period_default, R.string.punctuation_name_period, ".");
    addMark(names, everyMark, R.string.pref_punctuation_mark_question_key,
        R.bool.pref_punctuation_mark_question_default, R.string.punctuation_name_question, "\u061F",
        "?");
    addMark(names, everyMark, R.string.pref_punctuation_mark_exclamation_key,
        R.bool.pref_punctuation_mark_exclamation_default, R.string.punctuation_name_exclamation, "!");
    addMark(names, everyMark, R.string.pref_punctuation_mark_colon_key,
        R.bool.pref_punctuation_mark_colon_default, R.string.punctuation_name_colon, ":");
    addMark(names, everyMark, R.string.pref_punctuation_mark_semicolon_key,
        R.bool.pref_punctuation_mark_semicolon_default, R.string.punctuation_name_semicolon,
        "\u061B", ";");
    addMark(names, everyMark, R.string.pref_punctuation_mark_dash_key,
        R.bool.pref_punctuation_mark_dash_default, R.string.punctuation_name_dash, "-");
    addMark(names, everyMark, R.string.pref_punctuation_mark_open_paren_key,
        R.bool.pref_punctuation_mark_open_paren_default, R.string.punctuation_name_open_paren, "(");
    addMark(names, everyMark, R.string.pref_punctuation_mark_close_paren_key,
        R.bool.pref_punctuation_mark_close_paren_default, R.string.punctuation_name_close_paren, ")");
    return names;
  }

  /**
   * Adds one mark and the forms of it that are written, unless the user is reading a custom list and
   * has left this mark out of it. The Arabic and the Latin form of the same mark share one switch,
   * because a user who wants the comma said wants it said in either script.
   */
  private void addMark(
      Map<String, String> names,
      boolean everyMark,
      int keyRes,
      int defaultRes,
      int nameRes,
      String... marks) {
    if (!everyMark && !bool(keyRes, defaultRes)) {
      return;
    }
    String name = context.getString(nameRes);
    for (String mark : marks) {
      names.put(mark, name);
    }
  }

  /** Off, every mark, or only the marks the user ticked. */
  private String punctuationMode() {
    String value =
        SharedPreferencesUtils.getSharedPreferences(context)
            .getString(
                context.getString(R.string.pref_punctuation_mode_key),
                context.getString(R.string.pref_punctuation_mode_value_default));
    if (value == null) {
      return "off";
    }
    return value;
  }


  /** What the user wants done with emoji: leave them, name them, or drop them. Off by default. */
  private int emojiMode() {
    String value =
        SharedPreferencesUtils.getStringPref(
            SharedPreferencesUtils.getSharedPreferences(context),
            context.getResources(),
            R.string.pref_emoji_naming_key,
            R.string.pref_emoji_naming_value_default);
    return switch (value) {
      case "full" -> PronunciationRules.EMOJI_FULL_NAME;
      case "short" -> PronunciationRules.EMOJI_SHORT_NAME;
      case "drop" -> PronunciationRules.EMOJI_DROP;
      default -> PronunciationRules.EMOJI_OFF;
    };
  }

  /**
   * The emoji names for the current language, read from the app's own name file. A missing or broken
   * file gives an empty map, and then no emoji is renamed.
   */
  private Map<String, String[]> emojiNames() {
    Map<String, String[]> names = new HashMap<>();
    try (java.io.InputStream stream = context.getResources().openRawResource(R.raw.emoji_names)) {
      java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
      byte[] chunk = new byte[4096];
      int read;
      while ((read = stream.read(chunk)) != -1) {
        buffer.write(chunk, 0, read);
      }
      JSONObject object = new JSONObject(buffer.toString("UTF-8"));
      Iterator<String> keys = object.keys();
      while (keys.hasNext()) {
        String emoji = keys.next();
        org.json.JSONArray pair = object.optJSONArray(emoji);
        if (pair == null) {
          continue;
        }
        String full = pair.optString(0, "");
        String shortName = pair.optString(1, full);
        if (!full.isEmpty()) {
          names.put(emoji, new String[] {full, shortName});
        }
      }
    } catch (java.io.IOException | JSONException e) {
      LogUtils.w(TAG, "Could not read the emoji names: %s", e.getMessage());
    }
    return names;
  }

  /** The text the user asked to drop before speaking. Empty unless the switch is on. */
  private java.util.List<String> removals() {
    if (!bool(R.string.pref_custom_removal_key, R.bool.pref_custom_removal_default)) {
      return java.util.Collections.emptyList();
    }
    SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    @Nullable String stored = prefs.getString("removals", null);
    if (TextUtils.isEmpty(stored)) {
      return java.util.Collections.emptyList();
    }
    java.util.List<String> result = new java.util.ArrayList<>();
    try {
      org.json.JSONArray array = new org.json.JSONArray(stored);
      for (int i = 0; i < array.length(); i++) {
        String item = array.optString(i, null);
        if (!TextUtils.isEmpty(item)) {
          result.add(item);
        }
      }
    } catch (org.json.JSONException e) {
      LogUtils.w(TAG, "Could not read the removal list: %s", e.getMessage());
    }
    return result;
  }

  /** One of the two tables, as a map. Empty when the user has no entries or the file is unreadable. */
  private Map<String, String> map(String key) {
    Map<String, String> result = new HashMap<>();
    SharedPreferences prefs =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    @Nullable String stored = prefs.getString(key, null);
    if (TextUtils.isEmpty(stored)) {
      return result;
    }
    try {
      JSONObject object = new JSONObject(stored);
      Iterator<String> keys = object.keys();
      while (keys.hasNext()) {
        String entry = keys.next();
        String value = object.optString(entry, null);
        if (!TextUtils.isEmpty(entry) && value != null) {
          result.put(entry, value);
        }
      }
    } catch (JSONException e) {
      LogUtils.w(TAG, "Could not read %s: %s", key, e.getMessage());
    }
    return result;
  }
}
