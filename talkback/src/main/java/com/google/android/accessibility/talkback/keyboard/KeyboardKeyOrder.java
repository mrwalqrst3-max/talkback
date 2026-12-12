/*
 * Copyright 2026 Obsidian Vanguard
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

package com.google.android.accessibility.talkback.keyboard;

import java.util.ArrayList;
import java.util.Comparator;
import org.checkerframework.checker.nullness.qual.Nullable;
import java.util.List;

/**
 * TalkBack OV: the order the keys of a keyboard are read in, and the step a swipe takes through
 * them. Kept free of Android types so the order can be tested without a device.
 *
 * <p>This is the rule build 43 used, which the user described as coherent, with the direction of
 * the step inverted: rows from the top, and inside a row from the left. Rows are bucketed by the
 * vertical centre of a key, so a key sitting slightly higher than its neighbours on the same row
 * does not jump to the row above.
 */
public final class KeyboardKeyOrder {

  /** Height of one row bucket, in pixels. */
  private static final int ROW_BUCKET_PX = 12;

  private KeyboardKeyOrder() {}

  /**
   * The reading order of the keys.
   *
   * @param bounds one {left, top, right, bottom} rectangle per key
   * @return the indexes of the keys in reading order
   */
  public static List<Integer> order(int[][] bounds) {
    List<Integer> indexes = new ArrayList<>(bounds.length);
    for (int i = 0; i < bounds.length; i++) {
      indexes.add(i);
    }
    indexes.sort(
        Comparator.comparingInt((Integer i) -> rowOf(bounds[i]))
            .thenComparingInt(i -> bounds[i][0]));
    return indexes;
  }

  private static int rowOf(int[] bounds) {
    return ((bounds[1] + bounds[3]) / 2) / ROW_BUCKET_PX;
  }

  /**
   * The index a swipe lands on.
   *
   * @param size how many keys there are
   * @param from the index of the key the swipe starts from, or -1 when nothing is focused yet
   * @param forward true for the next key, false for the previous one
   * @return the index to focus, or -1 when the swipe has run past the end of the keyboard
   */
  public static int step(int size, int from, boolean forward) {
    if (size <= 0) {
      return -1;
    }
    if (from < 0) {
      // Nothing to start from: the first swipe lands at the end the direction comes from.
      return forward ? 0 : size - 1;
    }
    // The list is laid out left to right, so a forward step is a step to the right. Which way a
    // gesture means is decided before this, from the screen's layout direction.
    int target = forward ? from + 1 : from - 1;
    if (target < 0 || target >= size) {
      return -1;
    }
    return target;
  }

  /**
   * The index a swipe lands on, wrapping at the ends of the keyboard.
   *
   * <p>Used while the focus is inside a keyboard: a swipe at the edge must stay in the keyboard,
   * because walking out of the input-method window is what closes it.
   *
   * @param size how many keys there are
   * @param from the index of the key the swipe starts from, or -1 when nothing is focused yet
   * @param forward true for the next key, false for the previous one
   * @return the index to focus, or -1 when there are no keys
   */
  public static int stepWrapping(int size, int from, boolean forward) {
    if (size <= 0) {
      return -1;
    }
    if (from < 0) {
      return forward ? 0 : size - 1;
    }
    int target = forward ? from + 1 : from - 1;
    if (target < 0) {
      return size - 1;
    }
    if (target >= size) {
      return 0;
    }
    return target;
  }

  /**
   * Whether a key's view id marks the keyboard's action key: the one that sends, searches, or
   * inserts a new line.
   *
   * <p>Swiping past that key is how the user leaves the keyboard, the same way it works in Google's
   * TalkBack. Every other edge of the keyboard wraps instead.
   */
  public static boolean isImeActionId(@Nullable String viewId) {
    if (viewId == null) {
      return false;
    }
    String id = viewId.toLowerCase(java.util.Locale.US);
    return id.contains("ime_action")
        || id.contains("key_enter")
        || id.contains("_enter")
        || id.contains("enter_key")
        || id.contains("key_done")
        || id.contains("_done")
        || id.contains("key_search")
        || id.contains("key_send")
        || id.contains("key_return")
        || id.contains("key_go");
  }
}
