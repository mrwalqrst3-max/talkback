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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

/** The order the keys of a keyboard are read in, and the step a swipe takes through them. */
public class KeyboardKeyOrderTest {

  /** Two rows of three keys, the way a keyboard is laid out on screen. */
  private static final int[][] THREE_BY_TWO = {
    // left, top, right, bottom
    {0, 0, 100, 100}, // 0 top left
    {110, 0, 210, 100}, // 1 top middle
    {220, 0, 320, 100}, // 2 top right
    {0, 110, 100, 210}, // 3 bottom left
    {110, 110, 210, 210}, // 4 bottom middle
    {220, 110, 320, 210}, // 5 bottom right
  };

  @Test
  public void order_readsRowsFromTheTopAndKeysFromTheLeft() {
    List<Integer> order = KeyboardKeyOrder.order(THREE_BY_TWO);
    assertEquals(List.of(0, 1, 2, 3, 4, 5), order);
  }

  @Test
  public void order_ignoresSmallHeightDifferencesInsideARow() {
    int[][] keys = {
      {0, 2, 100, 102}, // left, a little lower
      {110, 0, 210, 100}, // middle
      {220, 4, 320, 104}, // right, lower again
    };
    assertEquals(List.of(0, 1, 2), KeyboardKeyOrder.order(keys));
  }

  @Test
  public void step_forwardWalksTheOrderForwards() {
    // The list is laid out left to right, so a forward step goes to the right. Which way a gesture
    // means is decided before this, from the screen's layout direction.
    assertEquals(5, KeyboardKeyOrder.step(6, 4, /* forward= */ true));
    assertEquals(1, KeyboardKeyOrder.step(6, 0, true));
  }

  @Test
  public void step_backwardWalksTheOrderBackwards() {
    assertEquals(0, KeyboardKeyOrder.step(6, 1, /* forward= */ false));
    assertEquals(4, KeyboardKeyOrder.step(6, 5, false));
  }

  @Test
  public void step_pastTheEndIsReportedSoTheCallerCanLeaveTheKeyboard() {
    assertEquals(-1, KeyboardKeyOrder.step(6, 5, /* forward= */ true));
    assertEquals(-1, KeyboardKeyOrder.step(6, 0, /* forward= */ false));
  }

  @Test
  public void step_withNothingFocusedStartsAtTheEndTheDirectionComesFrom() {
    assertEquals(0, KeyboardKeyOrder.step(6, -1, /* forward= */ true));
    assertEquals(5, KeyboardKeyOrder.step(6, -1, /* forward= */ false));
  }
  @Test
  public void stepWrapping_pastTheLastKey_comesBackToTheFirst() {
    assertEquals(0, KeyboardKeyOrder.stepWrapping(6, 5, /* forward= */ true));
  }

  @Test
  public void stepWrapping_beforeTheFirstKey_goesToTheLast() {
    assertEquals(5, KeyboardKeyOrder.stepWrapping(6, 0, /* forward= */ false));
  }

  @Test
  public void stepWrapping_inTheMiddle_stepsOnce() {
    assertEquals(3, KeyboardKeyOrder.stepWrapping(6, 2, true));
    assertEquals(1, KeyboardKeyOrder.stepWrapping(6, 2, false));
  }

  @Test
  public void stepWrapping_withNoKeys_returnsNothing() {
    assertEquals(-1, KeyboardKeyOrder.stepWrapping(0, 0, true));
  }

  @Test
  public void isImeActionId_recognisesTheActionKeys() {
    assertTrue(KeyboardKeyOrder.isImeActionId("com.akshaykadam.pixelboard:id/key_pos_ime_action"));
    assertTrue(KeyboardKeyOrder.isImeActionId("com.android.inputmethod.latin:id/key_enter"));
    assertTrue(KeyboardKeyOrder.isImeActionId("com.example:id/key_search"));
    assertFalse(KeyboardKeyOrder.isImeActionId("com.akshaykadam.pixelboard:id/D01"));
    assertFalse(KeyboardKeyOrder.isImeActionId("com.akshaykadam.pixelboard:id/key_pos_del"));
    assertFalse(KeyboardKeyOrder.isImeActionId(null));
  }
}
