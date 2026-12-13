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

  /** A keyboard is one window; a custom one can hold a lot of nodes. */
  private static final int MAX_KEYS = 200;

  private static @Nullable AccessibilityNodeInfo lastKeyNode;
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
    lastKeyNode = AccessibilityNodeInfo.obtain(key);
    lastKeyBounds = bounds;
    CharSequence viewId = key.getViewIdResourceName();
    lastKeyViewId = viewId == null ? null : viewId.toString();
    lastKeyAt = SystemClock.uptimeMillis();
  }

  /** Forgets the remembered key, for example when the keyboard closes. */
  public static void forget() {
    lastKeyNode = null;
    lastKeyBounds = null;
    lastKeyViewId = null;
    lastKeyAt = 0;
  }

  /**
   * Clicks the key our swipe last focused, if there is one and it is still in a keyboard.
   *
   * <p>This is what makes a double tap activate the key that was swiped to: the normal click path
   * acts on whatever node it considers current, which after a key press is the app behind the
   * keyboard, so the tap would go there instead of to the key.
   *
   * @return true when the key was clicked, so the caller can leave the normal click alone
   */
  public static boolean clickFocusedKey(AccessibilityService service) {
    // The key that has the focus right now wins: he may have moved it since our last swipe. The
    // window's own findFocus is tried first, then the key containment recorded, then the key the
    // last swipe landed on, because findFocus does not reach the focused key on every keyboard.
    String source = "windowFocus";
    AccessibilityNodeInfo key = focusedKey(service);
    if (key == null) {
      source = "containmentKey";
      key = KeyboardFocusContainment.freshKey(TYPING_WINDOW_MS);
    }
    if (key == null) {
      source = "lastSwipe";
      key = lastKeyNode;
      if (key == null || SystemClock.uptimeMillis() - lastKeyAt > MEMORY_MS) {
        FocusTrace.logNote(
            "keyTap",
            "no key: windowFocus=null containmentKey=null lastSwipe="
                + (lastKeyNode == null ? "null" : "stale"));
        return false;
      }
    }
    if (!key.refresh()) {
      // The node died in the keyboard's redraw. Ask the keyboard for the key at the same place
      // instead of clicking a dead node, which is what ends in the failure earcon.
      String dead = describe(key);
      AccessibilityNodeInfo replacement = keyAtBounds(service, key);
      if (replacement == null) {
        FocusTrace.logNote("keyTap", "dead key, nothing at its place source=" + source + " " + dead);
        return false;
      }
      key = replacement;
      source = "sameBounds";
    }
    AccessibilityWindowInfo window = key.getWindow();
    if (window == null || window.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
      FocusTrace.logNote("keyTap", "not in a keyboard source=" + source + " " + describe(key));
      return false;
    }
    FocusTrace.setCaller("keyTap", "click the focused key");
    FocusTrace.logAction("keyTap", "click the focused key", key);
    boolean clicked = key.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    FocusTrace.logNote("keyTap", "source=" + source + " " + describe(key) + " clicked=" + clicked);
    return clicked;
  }

  /**
   * A node in structural terms only: window, class, view id, bounds, clickable and visible.
   *
   * <p>Never its text or content description, which on a keyboard are the key labels.
   */
  public static String describe(@Nullable AccessibilityNodeInfo node) {
    if (node == null) {
      return "node=null";
    }
    StringBuilder line = new StringBuilder();
    AccessibilityWindowInfo window = node.getWindow();
    line.append("window=");
    line.append(window == null ? "?" : (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD ? "IME" : String.valueOf(window.getType())));
    line.append(" wid=").append(window == null ? -1 : window.getId());
    CharSequence className = node.getClassName();
    line.append(" class=").append(className == null ? "?" : className.toString());
    CharSequence viewId = node.getViewIdResourceName();
    line.append(" id=").append(viewId == null ? "-" : viewId.toString());
    Rect bounds = new Rect();
    node.getBoundsInScreen(bounds);
    line.append(" bounds=")
        .append(bounds.left)
        .append(',')
        .append(bounds.top)
        .append(',')
        .append(bounds.right)
        .append(',')
        .append(bounds.bottom);
    line.append(" clickable=").append(node.isClickable());
    line.append(" visible=").append(node.isVisibleToUser());
    return line.toString();
  }

  /**
   * The key the keyboard currently shows at the same place as a node that no longer exists.
   *
   * <p>The keyboard redraws its keys on every press, so a node we recorded a moment ago can be
   * dead by the time he double taps. The key at the same bounds is the one he means.
   */
  private static @Nullable AccessibilityNodeInfo keyAtBounds(
      AccessibilityService service, AccessibilityNodeInfo dead) {
    if (service == null) {
      return null;
    }
    Rect wanted = new Rect();
    dead.getBoundsInScreen(wanted);
    if (wanted.isEmpty()) {
      return null;
    }
    for (AccessibilityWindowInfo window : service.getWindows()) {
      if (window == null || window.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
        continue;
      }
      AccessibilityNodeInfo root = window.getRoot();
      if (root == null) {
        return null;
      }
      List<AccessibilityNodeInfo> keys = new ArrayList<>();
      collectKeys(root, keys, 0);
      if (keys.isEmpty()) {
        collectFocusable(root, keys, 0);
      }
      for (AccessibilityNodeInfo candidate : keys) {
        Rect bounds = new Rect();
        candidate.getBoundsInScreen(bounds);
        if (bounds.equals(wanted)) {
          return candidate;
        }
      }
      return null;
    }
    return null;
  }

  /** The node that has accessibility focus inside the keyboard window, or null. */
  public static @Nullable AccessibilityNodeInfo focusedKey(AccessibilityService service) {
    if (service == null) {
      return null;
    }
    for (AccessibilityWindowInfo window : service.getWindows()) {
      if (window == null || window.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
        continue;
      }
      AccessibilityNodeInfo root = window.getRoot();
      if (root == null) {
        continue;
      }
      AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
      if (focused != null && focused.isClickable()) {
        return focused;
      }
    }
    return null;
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
    List<Integer> order = KeyboardKeyOrder.order(boundsOf(keys));
    List<AccessibilityNodeInfo> ordered = new ArrayList<>(keys.size());
    for (int index : order) {
      ordered.add(keys.get(index));
    }
    keys = ordered;
    int base = indexOfRemembered(keys);
    if (base < 0 && focusedInKeyboard != null) {
      base = indexOfBounds(keys, focusedInKeyboard);
    }
    // TalkBack OV: at the end of the keyboard the focus wraps to the other end. It used to hand the
    // swipe back to the normal navigation here, which walked the focus out of the input-method
    // window and that is what closed the keyboard on him mid-typing.
    int targetIndex;
    boolean onActionKey = base >= 0 && KeyboardKeyOrder.isImeActionId(viewIdOf(keys.get(base)));
    if (onActionKey) {
      // Past the action key the swipe leaves the keyboard, as it does in Google's TalkBack; every
      // other edge wraps instead.
      targetIndex = KeyboardKeyOrder.step(keys.size(), base, forward);
      if (targetIndex < 0) {
        FocusTrace.setCaller("swipeIntercept", "leaving the keyboard from the action key");
        return null;
      }
    } else {
      targetIndex = KeyboardKeyOrder.stepWrapping(keys.size(), base, forward);
    }
    AccessibilityNodeInfo target = keys.get(targetIndex);
    FocusTrace.setCaller("swipeIntercept", forward ? "next key" : "previous key");
    FocusTrace.logAction("swipeIntercept", forward ? "next key" : "previous key", target);
    rememberKey(target);
    return AccessibilityNodeInfoCompat.wrap(target);
  }

  /**
   * The key a swipe should go to, taken from the keyboard window's own tree.
   *
   * <p>This is the search space question answered the narrow way: the keys are read from the
   * input-method window only, ordered the way they look, and the step wraps inside that list. A
   * traversal that searched from the pivot instead could walk out of the keyboard into an overlay
   * window, which is what the only-ours trace shows happening on every other swipe.
   *
   * @return the key to focus, or null when there is no keyboard, no keys, or the swipe is the one
   *     that leaves the keyboard from its action key
   */
  public static @Nullable AccessibilityNodeInfoCompat keyAfter(
      AccessibilityService service, @Nullable AccessibilityNodeInfoCompat pivot, boolean forward) {
    if (service == null) {
      return null;
    }
    for (AccessibilityWindowInfo window : service.getWindows()) {
      if (window == null || window.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
        continue;
      }
      AccessibilityNodeInfo root = window.getRoot();
      if (root == null) {
        return null;
      }
      List<AccessibilityNodeInfo> keys = new ArrayList<>();
      collectKeys(root, keys, 0);
      if (keys.isEmpty()) {
        collectFocusable(root, keys, 0);
      }
      if (keys.isEmpty()) {
        return null;
      }
      List<Integer> order = KeyboardKeyOrder.order(boundsOf(keys));
      List<AccessibilityNodeInfo> ordered = new ArrayList<>(keys.size());
      for (int index : order) {
        ordered.add(keys.get(index));
      }
      int base = pivot == null ? -1 : indexOfBounds(ordered, pivot.unwrap());
      if (base < 0) {
        // The focus is on a container inside the keyboard rather than on a key, which PixelBoard
        // does as it traverses. Carry on from the key he was on last instead of jumping to an end.
        base = indexOfRemembered(ordered);
      }
      int targetIndex;
      if (base >= 0 && KeyboardKeyOrder.isImeActionId(viewIdOf(ordered.get(base)))) {
        targetIndex = KeyboardKeyOrder.step(ordered.size(), base, forward);
        if (targetIndex < 0) {
          FocusTrace.setCaller("keyboardNav", "leaving the keyboard from the action key");
          return null;
        }
      } else {
        targetIndex = KeyboardKeyOrder.stepWrapping(ordered.size(), base, forward);
      }
      if (targetIndex < 0 || targetIndex >= ordered.size()) {
        return null;
      }
      AccessibilityNodeInfo target = ordered.get(targetIndex);
      rememberKey(target);
      // Which key of how many, and its view id: enough to compare our order with what he hears
      // without ever logging a key label.
      FocusTrace.logNote(
          "keyboardNav",
          "key "
              + (targetIndex + 1)
              + " of "
              + ordered.size()
              + " id="
              + (viewIdOf(target) == null ? "?" : viewIdOf(target)));
      return AccessibilityNodeInfoCompat.wrap(target);
    }
    return null;
  }

  /** The key that holds the accessibility focus, as a compat node, or null. */
  public static @Nullable AccessibilityNodeInfoCompat focusedKeyCompat(AccessibilityService service) {
    AccessibilityNodeInfo key = focusedKey(service);
    return key == null ? null : AccessibilityNodeInfoCompat.wrap(key);
  }

  /**
   * Whether a keyboard is on screen and holds the accessibility focus right now.
   *
   * <p>Used instead of trusting the navigation pivot: the keyboard redraws its keys on every press,
   * so the node TalkBack hands us as a pivot can be stale, and the keyboard branch would then be
   * skipped even though the user is typing on a key.
   */
  public static boolean keyboardHoldsFocus(AccessibilityService service) {
    return keyboardFocusReport(service).startsWith("ime=true root=true focus=true");
  }

  /** How long after a key was focused the keyboard still counts as the thing he is typing on. */
  private static final long TYPING_WINDOW_MS = 5000;

  /**
   * Whether a swipe belongs to the keyboard, decided from our own record instead of a query.
   *
   * <p>An input-method window on screen, and a key he was on that was focused in the last five
   * seconds and still exists. Five seconds covers the pauses a slow typist takes between keys and
   * still lets go quickly when he has moved on. The window's own findFocus is unreliable on keyboards that redraw
   * their keys, so it is used as confirmation in the trace, never as this gate.
   */
  public static boolean keyboardTyping(AccessibilityService service) {
    return hasInputMethodWindow(service) && KeyboardFocusContainment.hasFreshKey(TYPING_WINDOW_MS);
  }

  /** The key he is on, from our own record, or null. */
  public static @Nullable AccessibilityNodeInfoCompat recordedKeyCompat() {
    AccessibilityNodeInfo key = KeyboardFocusContainment.freshKey(TYPING_WINDOW_MS);
    return key == null ? null : AccessibilityNodeInfoCompat.wrap(key);
  }

  /** Whether any input-method window is on screen. */
  private static boolean hasInputMethodWindow(AccessibilityService service) {
    if (service == null) {
      return false;
    }
    for (AccessibilityWindowInfo window : service.getWindows()) {
      if (window != null && window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
        return true;
      }
    }
    return false;
  }

  /**
   * What the keyboard focus query actually found, for the trace.
   *
   * <p>It is a string because the interesting part is which step failed: no input-method window at
   * all, a window with no root, a root with no accessibility focus, or an accessibility focus on a
   * node that is not clickable. A single boolean cannot tell those apart, and that is what made the
   * keyboard branch look like it was skipped for no reason.
   */
  public static String keyboardFocusReport(AccessibilityService service) {
    boolean keyAlive = KeyboardFocusContainment.hasFreshKey(TYPING_WINDOW_MS);
    if (service == null) {
      return "ime=false root=false focus=false clickable=false imeWindows=0 keyAlive=" + keyAlive;
    }
    int imeWindows = 0;
    String result = null;
    for (AccessibilityWindowInfo window : service.getWindows()) {
      if (window == null || window.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
        continue;
      }
      imeWindows++;
      if (result != null) {
        // More than one input-method window: keep counting, the first one is reported.
        continue;
      }
      AccessibilityNodeInfo root = window.getRoot();
      if (root == null) {
        result = "ime=true root=false focus=false clickable=false";
        continue;
      }
      AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
      if (focused == null) {
        result = "ime=true root=true focus=false clickable=false";
        continue;
      }
      result = "ime=true root=true focus=true clickable=" + focused.isClickable();
    }
    if (result == null) {
      result = "ime=false root=false focus=false clickable=false";
    }
    return result + " imeWindows=" + imeWindows + " keyAlive=" + keyAlive;
  }

  /** Whether a node is the keyboard's action key, the one a swipe leaves the keyboard from. */
  public static boolean isImeActionKey(@Nullable AccessibilityNodeInfoCompat node) {
    return node != null && KeyboardKeyOrder.isImeActionId(viewIdOf(node.unwrap()));
  }

  /** The view id of a node, or null. */
  private static @Nullable String viewIdOf(@Nullable AccessibilityNodeInfo node) {
    if (node == null) {
      return null;
    }
    CharSequence id = node.getViewIdResourceName();
    return id == null ? null : id.toString();
  }

  /**
   * The first or the last key of the keyboard on screen, in reading order.
   *
   * <p>Used to wrap a swipe at the edge of the keyboard back to its other end.
   *
   * @param first true for the first key, false for the last one
   */
  public static @Nullable AccessibilityNodeInfoCompat keyAtEnd(
      AccessibilityService service, boolean first) {
    if (service == null) {
      return null;
    }
    for (AccessibilityWindowInfo window : service.getWindows()) {
      if (window == null || window.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
        continue;
      }
      AccessibilityNodeInfo root = window.getRoot();
      if (root == null) {
        return null;
      }
      List<AccessibilityNodeInfo> keys = new ArrayList<>();
      collectKeys(root, keys, 0);
      if (keys.isEmpty()) {
        collectFocusable(root, keys, 0);
      }
      if (keys.isEmpty()) {
        return null;
      }
      List<Integer> order = KeyboardKeyOrder.order(boundsOf(keys));
      return AccessibilityNodeInfoCompat.wrap(keys.get(first ? order.get(0) : order.get(order.size() - 1)));
    }
    return null;
  }

  /** One {left, top, right, bottom} rectangle per key, for the ordering rule. */
  private static int[][] boundsOf(List<AccessibilityNodeInfo> keys) {
    int[][] bounds = new int[keys.size()][4];
    Rect rect = new Rect();
    for (int i = 0; i < keys.size(); i++) {
      keys.get(i).getBoundsInScreen(rect);
      bounds[i][0] = rect.left;
      bounds[i][1] = rect.top;
      bounds[i][2] = rect.right;
      bounds[i][3] = rect.bottom;
    }
    return bounds;
  }

  /** Collects the keys of a keyboard in tree order, which for a keyboard is row order. */
  private static void collectKeys(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out, int depth) {
    if (node == null || depth > 8 || out.size() >= MAX_KEYS) {
      return;
    }
    if (isKey(node)) {
      // Two clickable nodes with the same bounds are one key on screen, sometimes a wrapper and its
      // label. Keeping both made a key announce twice in the list.
      Rect bounds = new Rect();
      node.getBoundsInScreen(bounds);
      for (AccessibilityNodeInfo existing : out) {
        Rect other = new Rect();
        existing.getBoundsInScreen(other);
        if (other.equals(bounds)) {
          return;
        }
      }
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
