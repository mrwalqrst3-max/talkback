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

/**
 * TalkBack OV: the decision whether to put the accessibility focus back on the keyboard key.
 *
 * <p>It takes plain values and no Android types, so a plain JVM test can drive it with the event
 * sequence a phone produces. Every answer other than {@link Reason#RESTORE} names the single gate
 * that declined, which is what the trace prints when the focus stays in the app instead.
 */
public final class ContainmentDecision {

  /** What to do with a focus event, and why. */
  public enum Reason {
    /** Put the focus back on the key. */
    RESTORE,
    /** No key has been focused in a keyboard, so there is nothing to go back to. */
    NO_KEY,
    /** Not an accessibility-focus event; the focus cannot have moved the way we watch for. */
    NOT_FOCUS_EVENT,
    /** A finger is on the screen. Restoring now would replace the node the tap is about to act on. */
    TOUCH_IN_PROGRESS,
    /** The key was focused too long ago to say the user is still typing on it. */
    EXPIRED,
    /** The event carries no source node, so where the focus went is unknown. */
    NO_SOURCE,
    /** The source node has no window, so its kind is unknown. */
    NO_WINDOW,
    /** The focus moved inside the keyboard itself. */
    INSIDE_KEYBOARD,
    /** No keyboard window is on screen any more. */
    KEYBOARD_GONE,
    /** The new focus is not a text field, so the user is navigating the app, not typing. */
    NOT_EDITABLE,
    /** The field is in our own app, so it is our own surface (screen search, a menu field), not an
     * app stealing the keyboard. */
    OWN_APP,
    /** The field is in a different window from the one he was already typing into, so he opened
     * something rather than the app taking the focus back. */
    DIFFERENT_WINDOW,
    /** The recorded key no longer exists, usually because the keyboard redrew itself. */
    KEY_STALE
  }

  private ContainmentDecision() {}

  /**
   * Decides what to do about a focus event while the user is typing on a keyboard.
   *
   * @param hasKey whether a key inside a keyboard was focused recently
   * @param touchInProgress whether a touch gesture is in progress
   * @param isFocusEvent whether the event is an accessibility-focus event
   * @param msSinceKeyFocus how long ago that key was focused
   * @param holdMs how long a key stays the place the focus belongs
   * @param hasSource whether the event carries a source node
   * @param sourceWindowKnown whether the source node reports a window
   * @param sourceInKeyboard whether that window is an input-method window
   * @param keyboardOnScreen whether any input-method window is on screen
   * @param sourceEditable whether the source node is a text field
   * @param sourceInOurOwnApp whether that text field belongs to TalkBack OV itself
   * @param sameWindowAsLastAppFocus whether it sits in the window he was already typing into
   * @param keyRefreshes whether the recorded key still exists
   */
  public static Reason decide(
      boolean hasKey,
      boolean touchInProgress,
      boolean isFocusEvent,
      long msSinceKeyFocus,
      long holdMs,
      boolean hasSource,
      boolean sourceWindowKnown,
      boolean sourceInKeyboard,
      boolean keyboardOnScreen,
      boolean sourceEditable,
      boolean sourceInOurOwnApp,
      boolean sameWindowAsLastAppFocus,
      boolean keyRefreshes) {
    if (!hasKey) {
      return Reason.NO_KEY;
    }
    if (touchInProgress) {
      return Reason.TOUCH_IN_PROGRESS;
    }
    if (!isFocusEvent) {
      return Reason.NOT_FOCUS_EVENT;
    }
    if (msSinceKeyFocus > holdMs) {
      return Reason.EXPIRED;
    }
    if (!hasSource) {
      return Reason.NO_SOURCE;
    }
    if (!sourceWindowKnown) {
      return Reason.NO_WINDOW;
    }
    if (sourceInKeyboard) {
      return Reason.INSIDE_KEYBOARD;
    }
    if (!keyboardOnScreen) {
      return Reason.KEYBOARD_GONE;
    }
    if (!sourceEditable) {
      return Reason.NOT_EDITABLE;
    }
    if (sourceInOurOwnApp) {
      return Reason.OWN_APP;
    }
    if (!sameWindowAsLastAppFocus) {
      return Reason.DIFFERENT_WINDOW;
    }
    if (!keyRefreshes) {
      return Reason.KEY_STALE;
    }
    return Reason.RESTORE;
  }
}
