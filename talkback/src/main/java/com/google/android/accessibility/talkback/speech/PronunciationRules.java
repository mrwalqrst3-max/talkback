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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * The text changes that happen between what is on the screen and what the speech engine is given.
 *
 * <p>This is deliberately plain Java with no Android types, so every rule can be tested on its own.
 *
 * <p>What it does, in order: drops the tatweel, which has no sound; normalises Arabic-Indic digits
 * to Western digits, or spaces them out when the user asked for digits read one by one; applies the
 * user's pronunciation dictionary; speaks symbols by name when that is turned on; and removes emoji
 * when that is turned on. Everything else is left for the engine, which is the only thing that can
 * pronounce Arabic properly.
 *
 * <p>What it deliberately does not do: it never strips the tashkeel, because the tashkeel changes
 * how a word is pronounced and the engine needs it; it never rewrites a letter as another letter;
 * and it never touches text read literally, because a literal reading is the user asking for the
 * characters as they are.
 */
public final class PronunciationRules {

  /** The rules the user has turned on. Every field defaults to the off state the spec asks for. */
  public static final class Settings {

    /** Read 2026 as "two zero two six" instead of "two thousand and twenty-six". Off by default. */
    public boolean numbersDigitByDigit;

    /** Speak symbols by name, with a space on each side so words do not run together. Off. */
    public boolean symbolsSpoken;

    /** Drop emoji before speaking. Off by default. */
    public boolean removeEmoji;

    /**
     * Drop the tashkeel. Off by default, because the tashkeel is pronunciation and the engine needs
     * it; it is here for engines that stumble over heavy diacritics, and the user decides.
     */
    public boolean stripTashkeel;

    /** Text as it appears on screen to how it should be said. Empty when the user has no entries. */
    public Map<String, String> dictionary = Collections.emptyMap();

    /** Symbol to the word it is spoken as. Empty when the user has no entries. */
    public Map<String, String> symbols = Collections.emptyMap();

    /** Speak punctuation by name. Off by default: the engine's own pauses are usually better. */
    public boolean punctuationSpoken;

    /** Mark to the name it is spoken as, filled from the app's strings. Empty means nothing said. */
    public Map<String, String> punctuation = Collections.emptyMap();

    /** Treat the dictionary keys as regular expressions. Off by default; a bad pattern is skipped. */
    public boolean dictionaryIsRegex;

    /** Text removed before anything else is spoken, such as marks that only get in the way. */
    public java.util.List<String> customRemovals = Collections.emptyList();

    /**
     * What to do with emoji: 0 leave them alone, 1 say the full name, 2 say the short name, 3 drop
     * them. Off by default, and an emoji with no name in the map is left alone in modes 1 and 2.
     */
    public int emojiMode;

    /** Emoji to its full and short names. Filled from the app's own name file. */
    public Map<String, String[]> emojiNames = Collections.emptyMap();
  }

  /** The tatweel: a stretching mark with no sound of its own. */
  private static final char TATWEEL = '\u0640';

  private PronunciationRules() {}

  /**
   * The text to hand to the speech engine.
   *
   * @param text what the screen shows
   * @param settings the rules the user has turned on
   * @param literalReading true when the user asked for the text as written, which bypasses every
   *     rule here
   */
  public static String apply(String text, Settings settings, boolean literalReading) {
    if (text == null || text.isEmpty() || literalReading) {
      return text == null ? "" : text;
    }
    Settings rules = settings == null ? new Settings() : settings;

    String result = text;

    // The tatweel has no sound, so it is always dropped.
    result = result.replace(String.valueOf(TATWEEL), "");

    if (rules.stripTashkeel) {
      result = stripTashkeel(result);
    }

    for (String removal : rules.customRemovals) {
      if (removal != null && !removal.isEmpty()) {
        result = result.replace(removal, "");
      }
    }

    result = normaliseDigits(result, rules.numbersDigitByDigit);

    if (!rules.dictionary.isEmpty()) {
      result =
          rules.dictionaryIsRegex
              ? replacePatterns(result, rules.dictionary)
              : replaceAll(result, rules.dictionary);
    }

    if (rules.symbolsSpoken && !rules.symbols.isEmpty()) {
      // Each symbol becomes " word ", so the words on either side stay apart.
      result = replaceAll(result, rules.symbols, /* pad= */ true);
    }

    if (rules.punctuationSpoken && !rules.punctuation.isEmpty()) {
      result = speakPunctuation(result, rules.punctuation);
    }

    if (rules.removeEmoji || rules.emojiMode == EMOJI_DROP) {
      result = removeEmoji(result);
    } else if ((rules.emojiMode == EMOJI_FULL_NAME || rules.emojiMode == EMOJI_SHORT_NAME)
        && !rules.emojiNames.isEmpty()) {
      result = nameEmoji(result, rules.emojiNames, rules.emojiMode == EMOJI_SHORT_NAME);
    }

    // Last, so the marks wrap the text as it will be spoken and nothing after this splits a run.
    result = isolateForeignRuns(result);

    return collapseSpaces(result);
  }

  /**
   * Applies a dictionary whose keys are regular expressions. A pattern that does not compile is
   * skipped rather than allowed to break every reading, and the longest key is tried first.
   */
  static String replacePatterns(String text, Map<String, String> map) {
    List<String> keys = new ArrayList<>(map.keySet());
    keys.removeIf(key -> key == null || key.isEmpty());
    keys.sort((a, b) -> Integer.compare(b.length(), a.length()));
    String result = text;
    for (String key : keys) {
      String value = map.get(key);
      if (value == null) {
        continue;
      }
      try {
        result = java.util.regex.Pattern.compile(key).matcher(result).replaceAll(value);
      } catch (java.util.regex.PatternSyntaxException e) {
        // A bad pattern is the user's to fix; until then the rest of the dictionary still works.
        continue;
      }
    }
    return result;
  }

  /** Drops the Arabic diacritics and the Quranic marks, leaving the consonants as written. */
  static String stripTashkeel(String text) {
    StringBuilder out = new StringBuilder(text.length());
    int i = 0;
    while (i < text.length()) {
      int codePoint = text.codePointAt(i);
      int width = Character.charCount(codePoint);
      if (!isTashkeel(codePoint)) {
        out.appendCodePoint(codePoint);
      }
      i += width;
    }
    return out.toString();
  }

  private static boolean isTashkeel(int codePoint) {
    return (codePoint >= 0x064B && codePoint <= 0x0652)
        || codePoint == 0x0670
        || (codePoint >= 0x06D6 && codePoint <= 0x06ED);
  }

  /**
   * Arabic-Indic and Extended Arabic-Indic digits become Western digits, unless the user asked for
   * digits one by one, in which case they are spaced so the engine says each one.
   */
  static String normaliseDigits(String text, boolean digitByDigit) {
    StringBuilder out = new StringBuilder(text.length() + 8);
    int i = 0;
    while (i < text.length()) {
      int codePoint = text.codePointAt(i);
      int width = Character.charCount(codePoint);
      if (isArabicDigit(codePoint)) {
        if (digitByDigit) {
          // One digit, one word: "٢٠٢٦" becomes "٢ ٠ ٢ ٦".
          if (out.length() > 0 && !isSpace(out.charAt(out.length() - 1))) {
            out.append(' ');
          }
          out.appendCodePoint(codePoint);
          int next = i + width;
          if (next < text.length() && isArabicDigit(text.codePointAt(next))) {
            out.append(' ');
          }
        } else {
          out.append((char) ('0' + arabicDigitValue(codePoint)));
        }
        i += width;
        continue;
      }
      out.appendCodePoint(codePoint);
      i += width;
    }
    return out.toString();
  }

  private static boolean isArabicDigit(int codePoint) {
    return (codePoint >= 0x0660 && codePoint <= 0x0669)
        || (codePoint >= 0x06F0 && codePoint <= 0x06F9);
  }

  private static int arabicDigitValue(int codePoint) {
    return (codePoint >= 0x0660 && codePoint <= 0x0669) ? codePoint - 0x0660 : codePoint - 0x06F0;
  }

  /**
   * Replaces every entry of the map. Longer keys are replaced first, so a two-word entry wins over a
   * one-word entry that starts the same way.
   */
  static String replaceAll(String text, Map<String, String> map) {
    return replaceAll(text, map, /* pad= */ false);
  }

  private static String replaceAll(String text, Map<String, String> map, boolean pad) {
    List<String> keys = new ArrayList<>(map.keySet());
    keys.removeIf(key -> key == null || key.isEmpty());
    keys.sort((a, b) -> Integer.compare(b.length(), a.length()));
    String result = text;
    for (String key : keys) {
      String value = map.get(key);
      if (value == null) {
        continue;
      }
      String replacement = pad ? " " + value + " " : value;
      result = result.replace(key, replacement);
    }
    return result;
  }

  /**
   * Says each punctuation mark by name, as a word of its own. A full stop between two digits is left
   * alone, so a decimal number stays a number instead of becoming "three full stop five".
   */
  static String speakPunctuation(String text, Map<String, String> names) {
    StringBuilder out = new StringBuilder(text.length() + 16);
    int i = 0;
    while (i < text.length()) {
      String mark = null;
      for (String key : names.keySet()) {
        if (!key.isEmpty() && text.startsWith(key, i)) {
          mark = key;
          break;
        }
      }
      if (mark != null && !(mark.equals(".") && isDecimalPoint(text, i))) {
        out.append(' ').append(names.get(mark)).append(' ');
        i += mark.length();
      } else {
        out.append(text.charAt(i));
        i++;
      }
    }
    return out.toString();
  }

  private static boolean isDecimalPoint(String text, int index) {
    return index > 0
        && index + 1 < text.length()
        && Character.isDigit(text.charAt(index - 1))
        && Character.isDigit(text.charAt(index + 1));
  }

  /**
   * Splits a sentence into the runs that belong together: the Arabic words, and the Latin words and
   * numbers between them.
   *
   * <p>Some engines read a mixed sentence in the wrong order, so the speech path can send each run as
   * its own utterance and keep the order the user sees. Whitespace stays with the run before it, and
   * a word is never cut in half.
   */
  public static List<String> splitMixedDirection(String text) {
    List<String> runs = new ArrayList<>();
    if (text == null || text.isEmpty()) {
      return runs;
    }
    StringBuilder current = new StringBuilder();
    boolean currentIsArabic = false;
    boolean haveRun = false;
    int i = 0;
    while (i < text.length()) {
      int codePoint = text.codePointAt(i);
      int width = Character.charCount(codePoint);
      boolean isSpace = Character.isWhitespace(codePoint);
      boolean isArabic = isArabicLetter(codePoint);
      if (isSpace) {
        current.appendCodePoint(codePoint);
        i += width;
        continue;
      }
      if (!haveRun) {
        currentIsArabic = isArabic;
        haveRun = true;
      } else if (isArabic != currentIsArabic) {
        runs.add(current.toString());
        current = new StringBuilder();
        currentIsArabic = isArabic;
      }
      current.appendCodePoint(codePoint);
      i += width;
    }
    if (current.length() > 0) {
      runs.add(current.toString());
    }
    return runs;
  }

  private static boolean isArabicLetter(int codePoint) {
    return (codePoint >= 0x0600 && codePoint <= 0x06FF)
        || (codePoint >= 0x0750 && codePoint <= 0x077F)
        || (codePoint >= 0xFB50 && codePoint <= 0xFDFF)
        || (codePoint >= 0xFE70 && codePoint <= 0xFEFF);
  }

  private static boolean startsWithArabic(String run) {
    return !run.isEmpty() && isArabicLetter(run.codePointAt(0));
  }

  /**
   * Whether a run can be read in the wrong order: it holds a letter or a digit that is not Arabic. An
   * emoji or a run of bare punctuation is left alone, because isolating it would add marks for no
   * gain.
   */
  private static boolean needsIsolation(String run) {
    int i = 0;
    while (i < run.length()) {
      int codePoint = run.codePointAt(i);
      if (Character.isLetter(codePoint) || Character.isDigit(codePoint)) {
        return true;
      }
      i += Character.charCount(codePoint);
    }
    return false;
  }

  /** Left-to-right isolate: tells the engine where a Latin run starts and ends. */
  private static final char LRI = '\u2066';

  /** Pop directional isolate: where the Latin run ends. */
  private static final char PDI = '\u2069';

  /**
   * Wraps each Latin or number run inside Arabic text in an isolate, which is the engine-side half of
   * keeping the reading order right. An engine that ignores the marks reads the text as before, so
   * this can only help.
   */
  static String isolateForeignRuns(String text) {
    List<String> runs = splitMixedDirection(text);
    boolean anyArabic = false;
    boolean anyForeign = false;
    for (String run : runs) {
      if (startsWithArabic(run)) {
        anyArabic = true;
      } else if (needsIsolation(run)) {
        anyForeign = true;
      }
    }
    if (!anyArabic || !anyForeign) {
      return text;
    }
    StringBuilder out = new StringBuilder(text.length() + 8);
    for (String run : runs) {
      if (!startsWithArabic(run) && needsIsolation(run)) {
        out.append(LRI).append(run).append(PDI);
      } else {
        out.append(run);
      }
    }
    return out.toString();
  }

  /** Emoji are left as they are. */
  public static final int EMOJI_OFF = 0;

  /** Emoji are replaced by their full name. */
  public static final int EMOJI_FULL_NAME = 1;

  /** Emoji are replaced by their short name. */
  public static final int EMOJI_SHORT_NAME = 2;

  /** Emoji are dropped. */
  public static final int EMOJI_DROP = 3;

  /**
   * Replaces each known emoji with its name, as a word of its own. The longest match wins, so a
   * sequence written as several code points is not broken into pieces. An emoji with no name in the
   * map is left where it is, so a new emoji is never lost or mangled.
   */
  static String nameEmoji(String text, Map<String, String[]> names, boolean shortName) {
    java.util.List<String> keys = new ArrayList<>(names.keySet());
    keys.sort((a, b) -> Integer.compare(b.length(), a.length()));
    StringBuilder out = new StringBuilder(text.length() + 16);
    int i = 0;
    while (i < text.length()) {
      String matched = null;
      for (String key : keys) {
        if (!key.isEmpty() && text.startsWith(key, i)) {
          matched = key;
          break;
        }
      }
      if (matched == null) {
        out.append(text.charAt(i));
        i++;
        continue;
      }
      String[] entry = names.get(matched);
      String name =
          (entry == null || entry.length == 0)
              ? null
              : (shortName && entry.length > 1 ? entry[1] : entry[0]);
      if (name != null && !name.isEmpty()) {
        out.append(' ').append(name).append(' ');
      }
      i += matched.length();
      // A variation selector only says how the character is drawn, so it is skipped with the
      // emoji it follows: the bare heart and the drawn one are the same word.
      if (i < text.length() && (text.charAt(i) == '\uFE0F' || text.charAt(i) == '\uFE0E')) {
        i++;
      }
    }
    return out.toString();
  }

  /** Drops emoji and the joiners and selectors that hold an emoji together. */
  static String removeEmoji(String text) {
    StringBuilder out = new StringBuilder(text.length());
    int i = 0;
    while (i < text.length()) {
      int codePoint = text.codePointAt(i);
      int width = Character.charCount(codePoint);
      if (!isEmojiPart(codePoint)) {
        out.appendCodePoint(codePoint);
      }
      i += width;
    }
    return out.toString();
  }

  private static boolean isEmojiPart(int codePoint) {
    return (codePoint >= 0x1F300 && codePoint <= 0x1FAFF)
        || (codePoint >= 0x2600 && codePoint <= 0x27BF)
        || (codePoint >= 0x1F1E6 && codePoint <= 0x1F1FF)
        || codePoint == 0xFE0F
        || codePoint == 0x200D;
  }

  /** Tidies the gaps the rules leave behind, so the engine does not pause in the middle of nothing. */
  private static String collapseSpaces(String text) {
    String result = text.replaceAll("[ \\t]{2,}", " ");
    result = result.replaceAll(" +([،,.!?؛:])", "$1");
    return result.trim();
  }

  private static boolean isSpace(char c) {
    return c == ' ' || c == '\t' || c == '\n';
  }
}
