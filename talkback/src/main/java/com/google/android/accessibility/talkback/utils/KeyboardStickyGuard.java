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

package com.google.android.accessibility.talkback.utils;

import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * TalkBack OV: for a short time after a key is clicked, any accessibility focus that lands outside
 * the keyboard is sent back to the key.
 *
 * <p>Typing on a soft keyboard changes the app behind it on every key, and the focus restore that
 * follows those changes pulls focus out of the keyboard. The guards in the screen-state paths
 * decline to run while focus is inside the keyboard, but the restore has more than one way in, so
 * this is the backstop: one second after a key click, focus belongs to the keyboard.
 */
public final class KeyboardStickyGuard {

  /** How long after a key click focus is kept in the keyboard. */
  private static final long STICKY_MS = 1000;

  private static @Nullable AccessibilityNodeInfo key;
  private static long keyClickedAt;
  private static boolean pulledBack;

  private KeyboardStickyGuard() {}

  /** Remembers the key that was just clicked, and starts the sticky window. */
  public static void onKeyClicked(@Nullable AccessibilityNodeInfo node) {
    key = node == null ? null : AccessibilityNodeInfo.obtain(node);
    keyClickedAt = SystemClock.uptimeMillis();
    pulledBack = false;
  }

  /** Whether this event is a focus gain leaving the keyboard inside the sticky window. */
  public static boolean shouldPullBack(@Nullable AccessibilityEvent event) {
    if (key == null || pulledBack || event == null) {
      return false;
    }
    if (event.getEventType() != AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) {
      return false;
    }
    if (SystemClock.uptimeMillis() - keyClickedAt > STICKY_MS) {
      return false;
    }
    AccessibilityNodeInfo source = event.getSource();
    AccessibilityWindowInfo window = source == null ? null : source.getWindow();
    return window == null || window.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD;
  }

  /** Sends accessibility focus back to the key. Returns whether the action was performed. */
  public static boolean pullBack() {
    if (key == null || pulledBack) {
      return false;
    }
    pulledBack = true;
    if (!key.refresh() || key.isAccessibilityFocused()) {
      return false;
    }
    return key.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS);
  }
}
