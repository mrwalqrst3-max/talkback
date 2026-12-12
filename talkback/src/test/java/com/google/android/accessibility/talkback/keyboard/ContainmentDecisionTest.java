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

import static com.google.android.accessibility.talkback.keyboard.ContainmentDecision.Reason;
import static com.google.android.accessibility.talkback.keyboard.ContainmentDecision.decide;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Whether the keyboard keeps the focus when the app behind it takes a text field's focus. */
public class ContainmentDecisionTest {

  private static final long HOLD_MS = 3000;

  /** A key was just focused, and the app's text field now takes the focus. */
  private static Reason afterKeyThenAppField(
      boolean sourceEditable, boolean keyRefreshes, boolean hasSource) {
    return decide(
        /* hasKey= */ true,
        /* isFocusEvent= */ true,
        /* msSinceKeyFocus= */ 100,
        HOLD_MS,
        hasSource,
        /* sourceWindowKnown= */ true,
        /* sourceInKeyboard= */ false,
        /* keyboardOnScreen= */ true,
        sourceEditable,
        keyRefreshes);
  }

  @Test
  public void decide_keyThenAppTextField_putsTheFocusBack() {
    assertEquals(Reason.RESTORE, afterKeyThenAppField(true, true, true));
  }

  @Test
  public void decide_keyThenAppButton_leavesTheFocusAlone() {
    assertEquals(Reason.NOT_EDITABLE, afterKeyThenAppField(false, true, true));
  }

  @Test
  public void decide_keyThenAppFieldWithNoSource_leavesTheFocusAlone() {
    assertEquals(Reason.NO_SOURCE, afterKeyThenAppField(true, true, false));
  }

  @Test
  public void decide_keyRedrawnBeforeAppFieldTookFocus_reportsTheStaleKey() {
    assertEquals(Reason.KEY_STALE, afterKeyThenAppField(true, false, true));
  }

  @Test
  public void decide_noKeyEverFocused_doesNothing() {
    assertEquals(
        Reason.NO_KEY,
        decide(false, true, 0, HOLD_MS, true, true, false, true, true, true));
  }

  @Test
  public void decide_notAFocusEvent_doesNothing() {
    assertEquals(
        Reason.NOT_FOCUS_EVENT,
        decide(true, false, 100, HOLD_MS, true, true, false, true, true, true));
  }

  @Test
  public void decide_keyFocusedLongAgo_doesNothing() {
    assertEquals(
        Reason.EXPIRED,
        decide(true, true, HOLD_MS + 1, HOLD_MS, true, true, false, true, true, true));
  }

  @Test
  public void decide_focusStaysInsideTheKeyboard_doesNothing() {
    assertEquals(
        Reason.INSIDE_KEYBOARD,
        decide(true, true, 100, HOLD_MS, true, true, true, true, true, true));
  }

  @Test
  public void decide_keyboardClosed_doesNothing() {
    assertEquals(
        Reason.KEYBOARD_GONE,
        decide(true, true, 100, HOLD_MS, true, true, false, false, true, true));
  }
}
