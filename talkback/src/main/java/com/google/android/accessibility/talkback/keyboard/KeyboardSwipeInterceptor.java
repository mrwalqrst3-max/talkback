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
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import com.google.android.accessibility.talkback.R;
import com.google.android.accessibility.utils.SharedPreferencesUtils;
import com.google.android.accessibility.talkback.utils.FocusTrace;
import java.util.ArrayList;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * TalkBack OV: moves the focus key to key inside a keyboard, from our own memory of where the last
 * key was, instead of from wherever the app has since put the focus.
 *
 * <p>A keyboard changes the app behind it on every key, and the focus restore that follows pulls
 * the focus out of the keyboard. Asking the traversal where to go next therefore starts from the
 * app, not the keyboard. This keeps the last key we focused, and on a swipe it walks the keyboard
 * window's own node tree to find that key and takes the next or previous key from there.
 */
public final class KeyboardSwipeInterceptor {

  /** How long the remembered key stays usable. */
  private static final long MEMORY_MS = 5000;

  /** A keyboard is one window; a custom one can hold a lot of nodes. */
  private static final int MAX_KEYS = 200;

  private static @Nullable Rect lastKeyBounds;
  private static @Nullable String lastKeyViewId;
  private static long lastKeyAt;

  private KeyboardSwipeInterceptor() {}

  /** Whether the user has the interception switched on. */
  public static boolean isEnabled(AccessibilityService service) {
    return SharedPreferencesUtils.getBooleanPref(
        SharedPreferencesUtils.getSharedPreferences(service),
        service.getResources(),
        R.string.pref_keyboard_swipe_intercept_key,
        R.bool.pref_keyboard_swipe_intercept_default);
  }

  /** Remembers the key the focus is on, so the next swipe knows where it started. */
  public static void rememberKey(@Nullable AccessibilityNodeInfo key) {
    if (key == null) {
      return;
    }
    Rect bounds = new Rect();
    key.getBoundsInScreen(bounds);
    if (bounds.isEmpty()) {
      return;
    }
    lastKeyBounds = bounds;
    CharSequence viewId = key.getViewIdResourceName();
    lastKeyViewId = viewId == null ? null : viewId.toString();
    lastKeyAt = SystemClock.uptimeMillis();
  }

  /** Forgets the remembered key, for example when the keyboard closes. */
  public static void forget() {
    lastKeyBounds = null;
    lastKeyViewId = null;
    lastKeyAt = 0;
  }

  /**
   * Handles a swipe inside a keyboard from our own memory of the last key.
   *
   * @param forward true for the next key, false for the previous one
   * @return true when the swipe was handled here and the normal navigation must not run
   */
  public static boolean intercept(AccessibilityService service, boolean forward) {
    if (service == null || !isEnabled(service)) {
      return false;
    }
    if (lastKeyBounds == null || SystemClock.uptimeMillis() - lastKeyAt > MEMORY_MS) {
      return false;
    }
    AccessibilityWindowInfo keyboard = null;
    for (AccessibilityWindowInfo window : service.getWindows()) {
      if (window != null && window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
        keyboard = window;
        break;
      }
    }
    if (keyboard == null) {
      forget();
      return false;
    }
    AccessibilityNodeInfo root = keyboard.getRoot();
    if (root == null) {
      return false;
    }
    // Only take the swipe when the focus is in the keyboard now, or he has just been typing in it.
    // Otherwise a keyboard that happens to be open would swallow the swipes that move through the
    // app behind it.
    boolean focusInKeyboard =
        root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY) != null;
    if (!focusInKeyboard && SystemClock.uptimeMillis() - lastKeyAt > 2000) {
      return false;
    }
    List<AccessibilityNodeInfo> keys = new ArrayList<>();
    collectKeys(root, keys, 0);
    if (keys.isEmpty()) {
      // Some keyboards expose only accessibility focusable nodes rather than clickable ones.
      collectFocusable(root, keys, 0);
    }
    if (keys.isEmpty()) {
      return false;
    }
    int remembered = indexOfRemembered(keys);
    if (remembered < 0) {
      return false;
    }
    int targetIndex = forward ? remembered + 1 : remembered - 1;
    if (targetIndex < 0) {
      targetIndex = keys.size() - 1;
    } else if (targetIndex >= keys.size()) {
      targetIndex = 0;
    }
    AccessibilityNodeInfo target = keys.get(targetIndex);
    FocusTrace.setCaller("swipeIntercept", forward ? "next key" : "previous key");
    FocusTrace.logAction("swipeIntercept", forward ? "next key" : "previous key", target);
    boolean moved =
        target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS);
    if (moved) {
      rememberKey(target);
    }
    return moved;
  }

  /** Collects the keys of a keyboard in tree order, which for a keyboard is row order. */
  private static void collectKeys(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out, int depth) {
    if (node == null || depth > 8 || out.size() >= MAX_KEYS) {
      return;
    }
    if (isKey(node)) {
      out.add(node);
      return;
    }
    for (int i = 0; i < node.getChildCount() && out.size() < MAX_KEYS; i++) {
      collectKeys(node.getChild(i), out, depth + 1);
    }
  }

  /**
   * A key is a clickable, visible node that is not the keyboard container itself. Keys sometimes
   * carry their label as a child, so a clickable node counts as a key even with children: the walk
   * stops there instead of descending into it.
   */
  private static boolean isKey(AccessibilityNodeInfo node) {
    return node.isVisibleToUser() && node.isClickable();
  }

  /** Second pass for keyboards whose keys are focusable rather than clickable. */
  private static void collectFocusable(
      AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out, int depth) {
    if (node == null || depth > 8 || out.size() >= MAX_KEYS) {
      return;
    }
    if (node.isVisibleToUser() && node.isAccessibilityFocusable() && node.getChildCount() == 0) {
      out.add(node);
      return;
    }
    for (int i = 0; i < node.getChildCount() && out.size() < MAX_KEYS; i++) {
      collectFocusable(node.getChild(i), out, depth + 1);
    }
  }

  private static int indexOfRemembered(List<AccessibilityNodeInfo> keys) {
    Rect bounds = new Rect();
    for (int i = 0; i < keys.size(); i++) {
      AccessibilityNodeInfo node = keys.get(i);
      node.getBoundsInScreen(bounds);
      if (lastKeyBounds != null && bounds.equals(lastKeyBounds)) {
        return i;
      }
    }
    if (lastKeyViewId != null) {
      for (int i = 0; i < keys.size(); i++) {
        CharSequence viewId = keys.get(i).getViewIdResourceName();
        if (viewId != null && lastKeyViewId.contentEquals(viewId)) {
          return i;
        }
      }
    }
    return -1;
  }
}
