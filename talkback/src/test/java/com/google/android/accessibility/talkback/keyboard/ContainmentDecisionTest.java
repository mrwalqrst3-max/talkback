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

/** Whether the keyboard keeps the focus when a text field takes it. */
public class ContainmentDecisionTest {

  private static final long HOLD_MS = 3000;

  /** A key was just focused, and a text field now takes the focus. */
  private static Reason afterKeyThenField(
      boolean sourceEditable,
      boolean sourceInOurOwnApp,
      boolean sameWindowAsLastAppFocus,
      boolean keyRefreshes,
      boolean hasSource) {
    return decide(
        /* hasKey= */ true,
        /* touchInProgress= */ false,
        /* isFocusEvent= */ true,
        /* msSinceKeyFocus= */ 100,
        HOLD_MS,
        hasSource,
        /* sourceWindowKnown= */ true,
        /* sourceInKeyboard= */ false,
        /* keyboardOnScreen= */ true,
        sourceEditable,
        sourceInOurOwnApp,
        sameWindowAsLastAppFocus,
        keyRefreshes);
  }

  private static Reason plain(
      boolean hasKey, boolean isFocusEvent, long msSinceKeyFocus, boolean sourceInKeyboard) {
    return decide(
        hasKey,
        /* touchInProgress= */ false,
        isFocusEvent,
        msSinceKeyFocus,
        HOLD_MS,
        /* hasSource= */ true,
        /* sourceWindowKnown= */ true,
        sourceInKeyboard,
        /* keyboardOnScreen= */ true,
        /* sourceEditable= */ true,
        /* sourceInOurOwnApp= */ false,
        /* sameWindowAsLastAppFocus= */ true,
        /* keyRefreshes= */ true);
  }

  @Test
  public void decide_keyThenAppTextFieldInTheSameWindow_putsTheFocusBack() {
    assertEquals(Reason.RESTORE, afterKeyThenField(true, false, true, true, true));
  }

  @Test
  public void decide_keyThenFieldInOurOwnScreenSearch_neverStealsItBack() {
    // The trace that started this: screen search's keyword field took the focus while he typed,
    // and containment pushed him back onto the key.
    assertEquals(Reason.OWN_APP, afterKeyThenField(true, true, true, true, true));
  }

  @Test
  public void decide_keyThenFieldInAWindowHeJustOpened_neverStealsItBack() {
    assertEquals(Reason.DIFFERENT_WINDOW, afterKeyThenField(true, false, false, true, true));
  }

  @Test
  public void decide_keyThenAppButton_leavesTheFocusAlone() {
    assertEquals(Reason.NOT_EDITABLE, afterKeyThenField(false, false, true, true, true));
  }

  @Test
  public void decide_keyThenFieldWithNoSource_leavesTheFocusAlone() {
    assertEquals(Reason.NO_SOURCE, afterKeyThenField(true, false, true, true, false));
  }

  @Test
  public void decide_keyRedrawnBeforeTheFieldTookFocus_reportsTheStaleKey() {
    assertEquals(Reason.KEY_STALE, afterKeyThenField(true, false, true, false, true));
  }

  @Test
  public void decide_noKeyEverFocused_doesNothing() {
    assertEquals(Reason.NO_KEY, plain(false, true, 0, false));
  }

  @Test
  public void decide_notAFocusEvent_doesNothing() {
    assertEquals(Reason.NOT_FOCUS_EVENT, plain(true, false, 100, false));
  }

  @Test
  public void decide_keyFocusedLongAgo_doesNothing() {
    assertEquals(Reason.EXPIRED, plain(true, true, HOLD_MS + 1, false));
  }

  @Test
  public void decide_focusStaysInsideTheKeyboard_doesNothing() {
    assertEquals(Reason.INSIDE_KEYBOARD, plain(true, true, 100, true));
  }

  @Test
  public void decide_whileAFingerIsOnTheScreen_neverRestores() {
    assertEquals(
        Reason.TOUCH_IN_PROGRESS,
        decide(
            /* hasKey= */ true,
            /* touchInProgress= */ true,
            /* isFocusEvent= */ true,
            /* msSinceKeyFocus= */ 100,
            HOLD_MS,
            /* hasSource= */ true,
            /* sourceWindowKnown= */ true,
            /* sourceInKeyboard= */ false,
            /* keyboardOnScreen= */ true,
            /* sourceEditable= */ true,
            /* sourceInOurOwnApp= */ false,
            /* sameWindowAsLastAppFocus= */ true,
            /* keyRefreshes= */ true));
  }
}
