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
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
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

  /** Height of one row bucket when the keys are put into reading order. */
  private static final int ROW_BUCKET_PX = 12;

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
   * Finds the key a swipe should go to, from the keyboard's own node tree.
   *
   * <p>The caller focuses the returned node through TalkBack's own focus path, so the key also
   * becomes the node a double tap acts on.
   *
   * @param forward true for the next key, false for the previous one
   * @return the key to focus, or null when this swipe is not ours to handle
   */
  public static @Nullable AccessibilityNodeInfoCompat findNextKey(
      AccessibilityService service, boolean forward) {
    if (service == null || !isEnabled(service)) {
      return null;
    }
    boolean memoryFresh =
        lastKeyBounds != null && SystemClock.uptimeMillis() - lastKeyAt <= MEMORY_MS;
    AccessibilityWindowInfo keyboard = null;
    for (AccessibilityWindowInfo window : service.getWindows()) {
      if (window != null && window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
        keyboard = window;
        break;
      }
    }
    if (keyboard == null) {
      forget();
      return null;
    }
    AccessibilityNodeInfo root = keyboard.getRoot();
    if (root == null) {
      return null;
    }
    // Take the swipe when the focus is in the keyboard now, or he has just been typing in it.
    // Otherwise a keyboard that happens to be open would swallow the swipes that move through the
    // app behind it.
    AccessibilityNodeInfo focusedInKeyboard =
        root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
    boolean focusInKeyboard = focusedInKeyboard != null;
    if (!focusInKeyboard && !memoryFresh) {
      return null;
    }
    if (!focusInKeyboard && SystemClock.uptimeMillis() - lastKeyAt > 2000) {
      return null;
    }
    List<AccessibilityNodeInfo> keys = new ArrayList<>();
    collectKeys(root, keys, 0);
    if (keys.isEmpty()) {
      // Some keyboards expose only accessibility focusable nodes rather than clickable ones.
      collectFocusable(root, keys, 0);
    }
    if (keys.isEmpty()) {
      return null;
    }
    // Reading order first, so a keyboard whose tree order is not its visual order still moves the
    // way the keys look.
    sortIntoReadingOrder(keys, isRtl(service));
    int base = indexOfRemembered(keys);
    if (base < 0 && focusedInKeyboard != null) {
      base = indexOfBounds(keys, focusedInKeyboard);
    }
    int targetIndex;
    if (base < 0) {
      // Nothing to start from: the next swipe starts at the beginning or the end of the keyboard.
      targetIndex = forward ? 0 : keys.size() - 1;
    } else {
      targetIndex = forward ? base + 1 : base - 1;
    }
    if (targetIndex < 0 || targetIndex >= keys.size()) {
      if (focusInKeyboard) {
        // He has swiped past the end of the keyboard himself. Let the normal navigation take it, so
        // he can always leave the keyboard and reach the app behind it.
        return null;
      }
      // Otherwise the focus was pulled out of the keyboard by the app, and he is still typing: stay
      // in the keyboard and start again from the other end.
      targetIndex = targetIndex < 0 ? keys.size() - 1 : 0;
    }
    AccessibilityNodeInfo target = keys.get(targetIndex);
    FocusTrace.setCaller("swipeIntercept", forward ? "next key" : "previous key");
    FocusTrace.logAction("swipeIntercept", forward ? "next key" : "previous key", target);
    rememberKey(target);
    return AccessibilityNodeInfoCompat.wrap(target);
  }

  /** Whether the keyboard is laid out right to left, so a row reads from the right. */
  private static boolean isRtl(AccessibilityService service) {
    try {
      return service.getResources().getConfiguration().getLayoutDirection()
          == android.view.View.LAYOUT_DIRECTION_RTL;
    } catch (RuntimeException e) {
      return false;
    }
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
    if (node.isVisibleToUser() && node.isFocusable() && node.getChildCount() == 0) {
      out.add(node);
      return;
    }
    for (int i = 0; i < node.getChildCount() && out.size() < MAX_KEYS; i++) {
      collectFocusable(node.getChild(i), out, depth + 1);
    }
  }

  /** The index of the key that has the given bounds, or -1. */
  private static int indexOfBounds(List<AccessibilityNodeInfo> keys, AccessibilityNodeInfo wanted) {
    Rect wantedBounds = new Rect();
    wanted.getBoundsInScreen(wantedBounds);
    if (wantedBounds.isEmpty()) {
      return -1;
    }
    Rect bounds = new Rect();
    for (int i = 0; i < keys.size(); i++) {
      keys.get(i).getBoundsInScreen(bounds);
      if (bounds.equals(wantedBounds)) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Orders the keys the way they read: by row from the top, then left to right inside a row. Rows
   * are bucketed by vertical centre, so a key that sits a little higher than its neighbours on the
   * same row does not jump to the row above.
   */
  private static void sortIntoReadingOrder(List<AccessibilityNodeInfo> keys, boolean rtl) {
    keys.sort(
        (left, right) -> {
          Rect a = new Rect();
          Rect b = new Rect();
          left.getBoundsInScreen(a);
          right.getBoundsInScreen(b);
          int rowA = (a.top + a.bottom) / 2 / ROW_BUCKET_PX;
          int rowB = (b.top + b.bottom) / 2 / ROW_BUCKET_PX;
          if (rowA != rowB) {
            return Integer.compare(rowA, rowB);
          }
          return rtl ? Integer.compare(b.left, a.left) : Integer.compare(a.left, b.left);
        });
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
