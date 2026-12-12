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

  /** Forgets the key, for example when the keyboard closes. */
  public static void forget() {
    lastKey = null;
    lastKeyAt = 0;
  }

  /**
   * Whether a focus event is the app taking the focus out of the keyboard while the user is typing.
   *
   * <p>It is deliberately narrow: only when a key was focused moments ago, the keyboard is still
   * up, and the new focus is in another window. A dialog or another window taking the focus
   * normally is left alone.
   */
  public static boolean shouldRestore(@Nullable AccessibilityEvent event, AccessibilityService service) {
    AccessibilityNodeInfo key = lastKey;
    if (key == null || service == null || event == null) {
      return false;
    }
    if (event.getEventType() != AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) {
      return false;
    }
    if (SystemClock.uptimeMillis() - lastKeyAt > HOLD_MS) {
      return false;
    }
    AccessibilityNodeInfo source = event.getSource();
    if (source == null) {
      // No source means we cannot tell where the focus went. Restoring here is what pinned the
      // focus to the last typed key and made every swipe announce it again.
      return false;
    }
    AccessibilityWindowInfo eventWindow = source.getWindow();
    if (eventWindow == null) {
      return false;
    }
    if (eventWindow.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
      // The focus is moving inside the keyboard itself: nothing to do.
      return false;
    }
    if (!isKeyboardVisible(service)) {
      forget();
      return false;
    }
    // Only the app's text field taking the focus is the case we hold the keyboard against. A button,
    // a list item or a link taking it is him navigating the app, and stealing that back would trap
    // him in the keyboard.
    if (!source.isEditable()) {
      return false;
    }
    return key.refresh();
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
