/*
 * Copyright 2026 Backtalk contributors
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

package com.google.android.accessibility.talkback.actor;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import com.google.android.accessibility.talkback.Feedback;
import com.google.android.accessibility.talkback.Pipeline;
import com.google.android.accessibility.talkback.R;
import com.google.android.accessibility.talkback.whereami.RegionMath;
import com.google.android.accessibility.utils.AccessibilityNodeInfoUtils;
import com.google.android.accessibility.utils.AccessibilityServiceCompatUtils;
import com.google.android.accessibility.utils.Performance.EventId;
import com.google.android.accessibility.utils.output.SpeechController.SpeakOptions;
import java.util.ArrayList;
import java.util.List;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Says where the focused item is, in words a person can use: its place in the reading order, then
 * the part of the screen it is in.
 *
 * <p>It answers "the fourth item of twelve, middle of the screen", and adds "right" or "left" only
 * when the item is clearly to one side. It never speaks a coordinate, a pixel count or a bounding
 * box, and it never reads the item's text: the user already heard that, and what he is asking for
 * is where he is.
 */
public class WhereAmIActor {

  private final AccessibilityService service;

  private Pipeline.FeedbackReturner pipeline;

  public WhereAmIActor(AccessibilityService service) {
    this.service = service;
  }

  /** Read-only state, for event-interpreters to read this actor's state. */
  public final class State {

    /** How many items the last answer counted in the reading order, 0 when it could not tell. */
    public int getLastItemCount() {
      return lastItemCount;
    }
  }

  public final State state = new State();

  private int lastItemCount;

  public void setPipeline(Pipeline.FeedbackReturner pipeline) {
    this.pipeline = pipeline;
  }

  /** Says where the focused item is, and nothing about what it says. */
  public void describe(EventId eventId) {
    lastItemCount = 0;
    @Nullable AccessibilityNodeInfoCompat root =
        AccessibilityServiceCompatUtils.getRootInActiveWindow(service);
    if (root == null) {
      speak(service.getString(R.string.where_am_i_unknown), eventId);
      return;
    }
    @Nullable AccessibilityNodeInfoCompat focused = findFocusedNode(root);
    if (focused == null) {
      speak(service.getString(R.string.where_am_i_unknown), eventId);
      return;
    }

    List<String> parts = new ArrayList<>();

    // Where it is in the reading order comes first, because that is what he is usually asking.
    List<AccessibilityNodeInfoCompat> items = new ArrayList<>();
    collectItems(root, items);
    lastItemCount = items.size();
    int position = indexOf(items, focused);
    if (position >= 0) {
      parts.add(service.getString(R.string.where_am_i_position, position + 1, items.size()));
    }

    // Then the coarse region of the screen.
    Rect bounds = new Rect();
    focused.getBoundsInScreen(bounds);
    DisplayMetrics metrics = service.getResources().getDisplayMetrics();
    int vertical = RegionMath.vertical(bounds.top, bounds.bottom, metrics.heightPixels);
    switch (vertical) {
      case RegionMath.TOP -> parts.add(service.getString(R.string.where_am_i_top));
      case RegionMath.BOTTOM -> parts.add(service.getString(R.string.where_am_i_bottom));
      default -> parts.add(service.getString(R.string.where_am_i_middle));
    }
    int side = RegionMath.side(bounds.left, bounds.right, metrics.widthPixels);
    if (side == RegionMath.RIGHT) {
      parts.add(service.getString(R.string.where_am_i_right));
    } else if (side == RegionMath.LEFT) {
      parts.add(service.getString(R.string.where_am_i_left));
    }

    if (parts.isEmpty()) {
      speak(service.getString(R.string.where_am_i_unknown), eventId);
      return;
    }
    speak(TextUtils.join(service.getString(R.string.where_am_i_separator), parts), eventId);
  }

  /** The focused item: the accessibility focus if there is one, otherwise the input focus. */
  private static @Nullable AccessibilityNodeInfoCompat findFocusedNode(
      AccessibilityNodeInfoCompat root) {
    @Nullable
    AccessibilityNodeInfoCompat accessibilityFocus =
        root.findFocus(AccessibilityNodeInfoCompat.FOCUS_ACCESSIBILITY);
    if (accessibilityFocus != null) {
      return accessibilityFocus;
    }
    return root.findFocus(AccessibilityNodeInfoCompat.FOCUS_INPUT);
  }

  /**
   * Collects the items in reading order: the same order the screen reading uses, so "the fourth
   * item" means the fourth item he would hear when the screen is read to him.
   */
  private static void collectItems(
      AccessibilityNodeInfoCompat node, List<AccessibilityNodeInfoCompat> out) {
    @Nullable CharSequence nodeText = AccessibilityNodeInfoUtils.getNodeText(node);
    if (!TextUtils.isEmpty(nodeText) && AccessibilityNodeInfoUtils.isVisible(node)) {
      out.add(node);
    }
    for (int i = 0; i < node.getChildCount(); i++) {
      @Nullable AccessibilityNodeInfoCompat child = node.getChild(i);
      if (child != null) {
        collectItems(child, out);
      }
    }
  }

  /** Where {@code focused} sits in the collected items, or -1 when it is not one of them. */
  private static int indexOf(
      List<AccessibilityNodeInfoCompat> items, AccessibilityNodeInfoCompat focused) {
    for (int i = 0; i < items.size(); i++) {
      AccessibilityNodeInfoCompat item = items.get(i);
      if (item.equals(focused)) {
        return i;
      }
    }
    // A node that carries its text in a child is not collected itself, so fall back to the nearest
    // collected item that contains it.
    for (int i = 0; i < items.size(); i++) {
      if (isWithin(items.get(i), focused)) {
        return i;
      }
    }
    return -1;
  }

  private static boolean isWithin(
      AccessibilityNodeInfoCompat outer, AccessibilityNodeInfoCompat inner) {
    Rect outerBounds = new Rect();
    Rect innerBounds = new Rect();
    outer.getBoundsInScreen(outerBounds);
    inner.getBoundsInScreen(innerBounds);
    return outerBounds.contains(innerBounds);
  }

  private void speak(String message, EventId eventId) {
    if (pipeline == null) {
      return;
    }
    pipeline.returnFeedback(
        eventId,
        Feedback.speech(
            message,
            SpeakOptions.create()
                .setQueueMode(
                    com.google.android.accessibility.utils.output.SpeechController
                        .QUEUE_MODE_INTERRUPT_AND_UNINTERRUPTIBLE_BY_NEW_SPEECH)));
  }
}
