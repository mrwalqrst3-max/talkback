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

package com.google.android.accessibility.talkback.whereami;

/**
 * Turns where an item sits on the screen into a coarse region a person can use.
 *
 * <p>It answers "top, middle or bottom" and, only when the item is clearly to one side, "left" or
 * "right". It never produces a coordinate, a pixel count or a bounding box, because those tell a
 * blind user nothing they can act on.
 *
 * <p>The three vertical bands are equal thirds of the screen height, measured at the item's centre.
 * A side is only reported when the whole item lies inside the outer 30% of the screen width, so an
 * item that is merely a little off-centre is described as just "middle".
 */
public final class RegionMath {

  /** The item is in the top third of the screen. */
  public static final int TOP = 0;

  /** The item is in the middle third of the screen. */
  public static final int MIDDLE = 1;

  /** The item is in the bottom third of the screen. */
  public static final int BOTTOM = 2;

  /** The item is not clearly to one side. */
  public static final int NO_SIDE = 0;

  /** The item is clearly on the left. */
  public static final int LEFT = 1;

  /** The item is clearly on the right. */
  public static final int RIGHT = 2;

  /** The share of the screen width that counts as "clearly to one side". */
  private static final float SIDE_SHARE = 0.30f;

  private RegionMath() {}

  /**
   * Which third of the screen the item is in, by its centre.
   *
   * @param top the item's top edge, in screen coordinates
   * @param bottom the item's bottom edge, in screen coordinates
   * @param screenHeight the height of the screen, in the same coordinates
   */
  public static int vertical(int top, int bottom, int screenHeight) {
    if (screenHeight <= 0) {
      return MIDDLE;
    }
    int centre = (top + bottom) / 2;
    if (centre < screenHeight / 3) {
      return TOP;
    }
    if (centre > (screenHeight * 2) / 3) {
      return BOTTOM;
    }
    return MIDDLE;
  }

  /**
   * Whether the item is clearly to one side of the screen. Only a whole item inside the outer part
   * of the width counts, so a slightly off-centre item reports {@link #NO_SIDE}.
   *
   * @param left the item's left edge, in screen coordinates
   * @param right the item's right edge, in screen coordinates
   * @param screenWidth the width of the screen, in the same coordinates
   */
  public static int side(int left, int right, int screenWidth) {
    if (screenWidth <= 0) {
      return NO_SIDE;
    }
    int edge = (int) (screenWidth * SIDE_SHARE);
    if (right <= edge) {
      return LEFT;
    }
    if (left >= screenWidth - edge) {
      return RIGHT;
    }
    return NO_SIDE;
  }
}
