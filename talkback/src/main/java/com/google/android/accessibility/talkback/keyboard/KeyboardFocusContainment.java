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

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import com.google.android.accessibility.talkback.R;
import com.google.android.accessibility.talkback.utils.FocusTrace;
import com.google.android.accessibility.utils.SharedPreferencesUtils;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * TalkBack OV: keeps the accessibility focus inside a keyboard while the user is typing in it.
 *
 * <p>This is the model the shipping build uses, written our own way: a keyboard is not a special
 * search space, it is an ordinary window that happens to hold the focus. What makes the swipes and
 * the taps behave there is that the focus never leaves it. Our app's text changes pull the focus
 * back to the app behind the keyboard, so we put it back on the key, which leaves the normal
 * traversal and the normal click path to do the work.
 */
public final class KeyboardFocusContainment {

  /** How long a key stays the place the focus belongs after it was focused. */
  private static final long HOLD_MS = 3000;

  private static @Nullable AccessibilityNodeInfo lastKey;
  private static long lastKeyAt;
  /**
   * The window the focus was in the last time it was outside a keyboard: the app he was typing
   * into. A text field in any other window means he opened something, and we leave it alone.
   */
  private static int typingWindowId = -1;
  /**
   * Set between the start and the end of a touch gesture. While it is set the focus is not put
   * back: a restore in the middle of a gesture replaces the node the tap was going to act on, and
   * the tap then lands on nothing.
   */
  private static boolean touchInProgress;

  private KeyboardFocusContainment() {}

  /** Whether containment is switched on. */
  public static boolean isEnabled(Context context) {
    if (context == null) {
      return false;
    }
    return SharedPreferencesUtils.getBooleanPref(
        SharedPreferencesUtils.getSharedPreferences(context),
        context.getResources(),
        R.string.pref_keyboard_focus_containment_key,
        R.bool.pref_keyboard_focus_containment_default);
  }

  /** Records that a key inside a keyboard now holds the focus. */
  public static void noteKeyFocus(@Nullable AccessibilityNodeInfo key) {
    if (key == null) {
      return;
    }
    lastKey = AccessibilityNodeInfo.obtain(key);
    lastKeyAt = SystemClock.uptimeMillis();
  }

  /**
   * The key he is on, if it was focused within the window and still exists.
   *
   * <p>This is our own record, not a query: the input-method window's findFocus cannot be trusted
   * on every keyboard, because the node it would return can have died in a redraw.
   */
  public static @Nullable AccessibilityNodeInfo freshKey(long windowMs) {
    AccessibilityNodeInfo key = lastKey;
    if (key == null || SystemClock.uptimeMillis() - lastKeyAt > windowMs) {
      return null;
    }
    return key.refresh() ? key : null;
  }

  /** Whether a key he is on was focused recently and still exists. */
  public static boolean hasFreshKey(long windowMs) {
    return freshKey(windowMs) != null;
  }

  /** Records that a touch gesture started or ended. */
  public static void setTouchInProgress(boolean inProgress) {
    touchInProgress = inProgress;
  }

  /** Whether a touch gesture is in progress right now. */
  public static boolean isTouchInProgress() {
    return touchInProgress;
  }

  /** Forgets the key, for example when the keyboard closes. */
  public static void forget() {
    lastKey = null;
    lastKeyAt = 0;
    typingWindowId = -1;
  }

  /**
   * Whether a focus event is the app taking the focus out of the keyboard while the user is typing.
   *
   * <p>It is deliberately narrow: only when a key was focused moments ago, the keyboard is still
   * up, and the new focus is in another window. A dialog or another window taking the focus
   * normally is left alone.
   */
  public static boolean shouldRestore(
      @Nullable AccessibilityEvent event, AccessibilityService service) {
    AccessibilityNodeInfo key = lastKey;
    AccessibilityNodeInfo source = event == null ? null : event.getSource();
    AccessibilityWindowInfo sourceWindow = source == null ? null : source.getWindow();
    boolean isFocusEvent =
        event != null && event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED;
    ContainmentDecision.Reason reason =
        ContainmentDecision.decide(
            /* hasKey= */ key != null,
            /* touchInProgress= */ touchInProgress,
            isFocusEvent,
            /* msSinceKeyFocus= */ SystemClock.uptimeMillis() - lastKeyAt,
            HOLD_MS,
            /* hasSource= */ source != null,
            /* sourceWindowKnown= */ sourceWindow != null,
            /* sourceInKeyboard= */ sourceWindow != null
                && sourceWindow.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD,
            /* keyboardOnScreen= */ service != null && isKeyboardVisible(service),
            /* sourceEditable= */ source != null && source.isEditable(),
            /* sourceInOurOwnApp= */ source != null
                && service != null
                && samePackage(source, service),
            /* sameWindowAsLastAppFocus= */ sourceWindow != null
                && sourceWindow.getId() == typingWindowId,
            /* keyRefreshes= */ key != null && key.refresh());
    if (reason == ContainmentDecision.Reason.KEYBOARD_GONE) {
      forget();
    }
    if (sourceWindow != null) {
      // Remembered after the decision, so a field in a window he just opened is compared against
      // the window he was typing into before it appeared, not against itself.
      typingWindowId = sourceWindow.getId();
    }
    if (reason != ContainmentDecision.Reason.RESTORE) {
      // Printed into the trace so a keyboard that keeps losing the focus says which gate let it go,
      // instead of the containment looking like it does nothing at all.
      FocusTrace.logNote("containment", "skipped: " + reason);
      return false;
    }
    return true;
  }

  /** Whether a node belongs to TalkBack OV itself. */
  private static boolean samePackage(AccessibilityNodeInfo node, AccessibilityService service) {
    CharSequence pkg = node.getPackageName();
    return pkg != null && pkg.toString().contentEquals(service.getPackageName());
  }

  /** Puts the accessibility focus back on the key. Returns whether it was done. */
  public static boolean restore() {
    AccessibilityNodeInfo key = lastKey;
    if (key == null || !key.refresh() || key.isAccessibilityFocused()) {
      return false;
    }
    FocusTrace.setCaller("containment", "put the focus back on the key");
    FocusTrace.logAction("containment", "put the focus back on the key", key);
    return key.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS);
  }

  private static boolean isKeyboardVisible(AccessibilityService service) {
    for (AccessibilityWindowInfo window : service.getWindows()) {
      if (window != null && window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
        return true;
      }
    }
    return false;
  }
}
