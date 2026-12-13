/*
 * Copyright (C) 2017 The Android Open Source Project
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

package com.google.android.accessibility.talkback.focusmanagement;

import static androidx.core.view.accessibility.AccessibilityWindowInfoCompat.TYPE_INPUT_METHOD;
import static com.google.android.accessibility.talkback.Interpretation.Touch.Action.LIFT;
import static com.google.android.accessibility.talkback.Interpretation.Touch.Action.LONG_PRESS;
import static com.google.android.accessibility.talkback.Interpretation.Touch.Action.TAP;
import static com.google.android.accessibility.talkback.Interpretation.Touch.Action.TOUCH_ENTERED_UNFOCUSED_NODE;
import static com.google.android.accessibility.talkback.Interpretation.Touch.Action.TOUCH_FOCUSED_NODE;
import static com.google.android.accessibility.talkback.Interpretation.Touch.Action.TOUCH_NOTHING;
import static com.google.android.accessibility.talkback.Interpretation.Touch.Action.TOUCH_START;
import static com.google.android.accessibility.talkback.Interpretation.Touch.Action.TOUCH_UNFOCUSED_NODE;
import static com.google.android.accessibility.talkback.analytics.TalkBackAnalytics.GESTURE_LIFT_TO_TYPE;
import static com.google.android.accessibility.talkback.compositor.Compositor.EVENT_INPUT_DESCRIBE_NODE;
import static com.google.android.accessibility.utils.Performance.EVENT_ID_UNTRACKED;

import android.content.Context;
import android.os.Message;
import android.os.SystemClock;
import android.view.ViewConfiguration;
import androidx.annotation.IntDef;
import androidx.annotation.Nullable;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.view.accessibility.AccessibilityWindowInfoCompat;
import com.google.android.accessibility.talkback.ActorState;
import com.google.android.accessibility.talkback.eventprocessor.EventState;
import com.google.android.accessibility.talkback.keyboard.KeyboardSwipeInterceptor;
import com.google.android.accessibility.talkback.utils.FocusTrace;
import com.google.android.accessibility.talkback.Interpretation;
import com.google.android.accessibility.talkback.Pipeline;
import com.google.android.accessibility.talkback.analytics.TalkBackAnalytics;
import com.google.android.accessibility.talkback.flags.FeatureFlagReader;
import com.google.android.accessibility.talkback.focusmanagement.action.TouchExplorationAction;
import com.google.android.accessibility.utils.AccessibilityNodeInfoUtils;
import com.google.android.accessibility.utils.AccessibilityWindowInfoUtils;
import com.google.android.accessibility.utils.FeatureSupport;
import com.google.android.accessibility.utils.Performance.EventId;
import com.google.android.accessibility.utils.Role;
import com.google.android.accessibility.utils.WeakReferenceHandler;
import java.util.Locale;

/** Event interpreter to handle accessibility focus during touch interaction. */
public class FocusProcessorForTapAndTouchExploration {
  /** This specifies TalkBack supported type confirmation */
  public static final int DOUBLE_TAP = 0;
  public static final int LIFT_TO_TYPE = 1;
  // When set to this mode, all keys(including the function keys) from the input type window are
  // interpreted as text entry keys.
  public static final int FORCE_LIFT_TO_TYPE_ON_IME = 2;

  /** Typing method options: can be DOUBLE_TAP, LIFT_TO_TYPE or FORCE_LIFT_TO_TYPE_ON_IME. */
  @IntDef({DOUBLE_TAP, LIFT_TO_TYPE, FORCE_LIFT_TO_TYPE_ON_IME})
  public @interface TypingMethod {}

  /** The timeout after which an event is no longer considered a tap. */
  private static final long TAP_TIMEOUT_MS = ViewConfiguration.getJumpTapTimeout();

  // It is copied from  Gboard's code.
  private static final long LIFT_TO_TYPE_LONG_PRESS_DELAY_MS = 3000;

  // TalkBack OV: keyboard fast typing. Inside an input method window a key is clicked while the
  // finger is still down, after this short dwell, and the delete key repeats while it is held.
  private static final long KEY_DOWN_CLICK_DELAY_MS = 200;
  private static final long DELETE_REPEAT_INTERVAL_MS = 150;
  // The app often pulls accessibility focus back to its text field once the text changes, so the key
  // is focused again shortly after the click.
  private static final long KEY_REFOCUS_DELAY_MS = 120;

  //////////////////////////////////////////////////////////////////////////////////////////////////
  // Member variables

  private Pipeline.InterpretationReceiver interpretationReceiver;
  private ActorState actorState;
  private long longPressDuration = LIFT_TO_TYPE_LONG_PRESS_DELAY_MS;
  private final PostDelayHandler postDelayHandler;

  /** TalkBack OV: the service, when this processor was built with one, for keyboard lookups. */
  private final @Nullable android.accessibilityservice.AccessibilityService service;

  //////////////////////////////////////////////////////////////////////////////////////////////////
  // Settings

  private boolean isSingleTapEnabled = false;

  /** Indicates the current input type. */
  @TypingMethod private int typingMethod = LIFT_TO_TYPE;

  //////////////////////////////////////////////////////////////////////////////////////////////////
  // Boolean values representing states in the state machine.

  /**
   * Whether the interaction might lead to refocus action.
   *
   * <p>It's initially set to {@code true}. It's set to {@code false} if:
   *
   * <ul>
   *   <li>{@link SpeechController} is speaking on {@link
   *       TouchExplorationAction#TOUCH_INTERACTION_START} action
   *   <li>When the first non-null focusable node is touched, the node is not accessibility focused.
   * </ul>
   */
  private boolean mayBeRefocusAction = true;

  /**
   * Whether the interaction might lead to single tap(click) action.
   *
   * <p>It's initially set to {@code true}. It's set to {@code false} if:
   *
   * <ul>
   *   <li>The first focusable node being touched is not already accessibilityy focused.
   *   <li>The user touches on more than on focusable node during the interaction.
   * </ul>
   */
  private boolean mayBeSingleTap = true;

  //////////////////////////////////////////////////////////////////////////////////////////////////
  // Important nodes during the touch interaction.

  // Whether the user hovers enter any node during touch exploration.
  private boolean hasHoveredEnterNode = false;

  // The last focusable node being touched.
  @Nullable private AccessibilityNodeInfoCompat lastFocusableNodeBeingTouched;

  /**
   * Whether the interaction might lead to a click action.
   *
   * <p>It's initially set to {@code true}. It's set to {@code false} if the last touched node
   * performs a long click action:
   */
  private boolean mayBeLiftToType = true;

  // When Split-tapping triggered, we record & skip the Lift-to-type decision, to avoid the double
  // input phenomenon, until the touch interaction end.
  private boolean isSplitTap = false;

  // TalkBack OV: set when the current touch already clicked a keyboard key, so that lifting the
  // finger does not click it a second time.
  private boolean keyClickedOnTouchDown = false;

  // The key focus is put back twice, and the dropped input-focus event is released on the second
  // pass, so a flag that was never used cannot swallow a later, real focus event.
  private int keyRefocusStage = 0;

  private long touchInteractionStartTime;
  private final TalkBackAnalytics analytics;
  private final boolean splitTapEverywhere;

  //////////////////////////////////////////////////////////////////////////////////////////////////
  // Contstructor methods

  public FocusProcessorForTapAndTouchExploration(Context context, TalkBackAnalytics analytics) {
    // TalkBack OV: kept so the tap path can look inside a keyboard window.
    this.service = context instanceof android.accessibilityservice.AccessibilityService
        ? (android.accessibilityservice.AccessibilityService) context
        : null;
    this.analytics = analytics;
    this.splitTapEverywhere =
        FeatureSupport.supportSplitTapEverywhere() && FeatureFlagReader.splitTapEverywhere(context);
    postDelayHandler = new PostDelayHandler(this, longPressDuration);
  }

  public boolean isEnableLiftToType() {
    return typingMethod != DOUBLE_TAP;
  }

  public void setInterpretationReceiver(Pipeline.InterpretationReceiver interpretationReceiver) {
    this.interpretationReceiver = interpretationReceiver;
  }

  public void setActorState(ActorState actorState) {
    this.actorState = actorState;
  }

  //////////////////////////////////////////////////////////////////////////////////////////////////
  // Setters and getters for Setting values.

  public void setSingleTapEnabled(boolean enabled) {
    isSingleTapEnabled = enabled;
  }

  public boolean getSingleTapEnabled() {
    return isSingleTapEnabled;
  }

  public boolean onTouchExplorationAction(
      TouchExplorationAction touchExplorationAction, EventId eventId) {

    return switch (touchExplorationAction.type) {
      case TouchExplorationAction.TOUCH_INTERACTION_START -> handleTouchInteractionStart(eventId);
      case TouchExplorationAction.HOVER_ENTER ->
          handleHoverEnterNode(touchExplorationAction.touchedFocusableNode, eventId);
      case TouchExplorationAction.TOUCH_INTERACTION_END -> handleTouchInteractionEnd(eventId);
      default ->
          // Do nothing.
          false;
    };
  }

  /**
   * Handles the beginning of a new touch interaction event. It cancels the ongoing speech and reset
   * variables.
   *
   * @return {@code true} if successfully performs an accessibility action.
   */
  private boolean handleTouchInteractionStart(EventId eventId) {
    // Reset cached information at the beginning of a new touch interaction cycle.
    reset();

    touchInteractionStartTime = SystemClock.uptimeMillis();

    interpretationReceiver.input(eventId, null, Interpretation.TouchInteraction.create(true));
    if (actorState.getSpeechState().isSpeaking()) {
      // We refocus and re-announce a node if TalkBack is currently speaking.
      mayBeRefocusAction = true;
      interpretationReceiver.input(
          eventId, /* event= */ null, Interpretation.Touch.create(TOUCH_START));
    }
    // Always return false because no accessibility action is performed.
    return false;
  }

  /** Resets the cached information of the current touch interaction. */
  private void reset() {
    postDelayHandler.cancelKeyDownClick();
    postDelayHandler.cancelDeleteRepeat();
    keyClickedOnTouchDown = false;
    lastFocusableNodeBeingTouched = null;

    hasHoveredEnterNode = false;

    // Everything is possible at the beginning.
    mayBeRefocusAction = true;
    mayBeSingleTap = true;
    mayBeLiftToType = true;
    isSplitTap = false;
  }

  /**
   * Handles hover enter events.
   *
   * @return {@code true} if successfully performs an accessibility action.
   */
  private boolean handleHoverEnterNode(
      @Nullable AccessibilityNodeInfoCompat touchedFocusableNode, EventId eventId) {
    postDelayHandler.cancelLongPress();
    postDelayHandler.cancelRefocusTimeout();
    // TalkBack OV: a new key under the finger replaces any pending key click or delete repeat.
    postDelayHandler.cancelKeyDownClick();
    postDelayHandler.cancelDeleteRepeat();
    postDelayHandler.cancelKeyRefocus();
    keyClickedOnTouchDown = false;
    if (isEnableLiftToType() && isImeKey(touchedFocusableNode)) {
      postDelayHandler.keyDownClickAfterDelay(KEY_DOWN_CLICK_DELAY_MS);
    }
    // TalkBack OV: remember the key the finger is on, so a following swipe starts from it.
    if (touchedFocusableNode != null && isImeKey(touchedFocusableNode)) {
      KeyboardSwipeInterceptor.rememberKey(touchedFocusableNode.unwrap());
    }
    if (touchedFocusableNode != null && !touchedFocusableNode.isAccessibilityFocused()) {
      // TalkBack do not enter the focused view with Split-typing & Lift-to-type the same time. When
      // focused moved into a new node, by default, TalkBack assumes the lift-to-type until a
      // split-typing gesture detected.
      isSplitTap = false;
      interpretationReceiver.input(
          eventId, /* event= */ null, Interpretation.Touch.create(TOUCH_ENTERED_UNFOCUSED_NODE));
    }
    boolean result;
    if (!hasHoveredEnterNode) {
      hasHoveredEnterNode = true;
      // Handle the first node being touched.
      result = onHoverEnterFirstNode(touchedFocusableNode, eventId);
    } else {
      result = onHoverEnterGeneralNode(touchedFocusableNode, eventId);
    }

    // Reset it when last touched node is changed.
    mayBeLiftToType = true;
    lastFocusableNodeBeingTouched = touchedFocusableNode;
    return result;
  }

  /**
   * Handles the first node being touched during touch exploration.
   *
   * @return {@code true} if successfully performs an accessibility action.
   */
  private boolean onHoverEnterFirstNode(
      @Nullable AccessibilityNodeInfoCompat touchedFocusableNode, EventId eventId) {
    if (touchedFocusableNode == null || !touchedFocusableNode.isAccessibilityFocused()) {
      return onHoverEnterGeneralNode(touchedFocusableNode, eventId);
    }

    if (isEnableLiftToType() && supportsLiftToType(touchedFocusableNode)) {
      if (touchedFocusableNode.isAccessibilityFocused()) {
        mayBeRefocusAction = false;
        if (AccessibilityNodeInfoUtils.isLongClickable(touchedFocusableNode)) {
          postDelayHandler.longPressAfterTimeout();
        }

        interpretationReceiver.input(
            EVENT_ID_UNTRACKED,
            /* event= */ null,
            new Interpretation.CompositorID(EVENT_INPUT_DESCRIBE_NODE),
            touchedFocusableNode);

      } else {
        mayBeRefocusAction = true;
        if (AccessibilityNodeInfoUtils.isLongClickable(touchedFocusableNode)) {
          postDelayHandler.longPressAfterTimeout();
        }
      }
      return false;
    }

    if (isSingleTapEnabled) {
      // Post delay to refocus on it.
      // If user hovers enter another node before timeout, cancel refocus action.
      // If user lifts finger before timeout, cancel refocus action and click(single-tap) on the
      // node.
      postDelayHandler.refocusAfterTimeout();
    } else {
      return touchFocusedNode(touchedFocusableNode, eventId);
    }
    return false;
  }

  /** @return {@code true} if the role of node support lift-to-type functionality. */
  private boolean supportsLiftToType(AccessibilityNodeInfoCompat accessibilityNodeInfoCompat) {
    if (Role.getRole(accessibilityNodeInfoCompat) == Role.ROLE_TEXT_ENTRY_KEY) {
      return true;
    } else if (typingMethod != FORCE_LIFT_TO_TYPE_ON_IME) {
      return false;
    }

    AccessibilityWindowInfoCompat window =
        AccessibilityNodeInfoUtils.getWindow(accessibilityNodeInfoCompat);
    return (AccessibilityWindowInfoUtils.getType(window) == TYPE_INPUT_METHOD);
  }

  /** @return {@code true} if successfully performs an accessibility action. */
  private boolean onHoverEnterGeneralNode(
      AccessibilityNodeInfoCompat touchedFocusableNode, EventId eventId) {
    // We'll try to focus on some node, it must not be a single tap action, nor a refocus action.
    mayBeSingleTap = false;
    mayBeRefocusAction = false;
    if (touchedFocusableNode == null) {
      interpretationReceiver.input(
          eventId, /* event= */ null, Interpretation.Touch.create(TOUCH_NOTHING));
      return false;
    } else {
      return touchNewNode(touchedFocusableNode, eventId);
    }
  }

  /**
   * Handles the end of an ongoing touch interaction event. Tries to perform click action in
   * single-tap mode or lift-to-type mode.
   *
   * @return {@code true} if successfully performs an accessibility action.
   */
  private boolean handleTouchInteractionEnd(EventId eventId) {
    // Touch interaction end, clear all the post-delayed actions.
    // TODO: Shall we also cancel empty touch feedback?
    postDelayHandler.cancelRefocusTimeout();
    postDelayHandler.cancelLongPress();
    postDelayHandler.cancelKeyDownClick();
    postDelayHandler.cancelDeleteRepeat();

    long currentTime = SystemClock.uptimeMillis();

    boolean result = false;
    if (isEnableLiftToType()
        && supportsLiftToType(lastFocusableNodeBeingTouched)
        && mayBeLiftToType
        && !isSplitTap
        && !keyClickedOnTouchDown) {
      // Perform click action for lift-to-type mode.
      analytics.onGesture(GESTURE_LIFT_TO_TYPE);
      result =
          interpretationReceiver.input(
              eventId,
              /* event= */ null,
              Interpretation.Touch.create(LIFT, lastFocusableNodeBeingTouched));
    } else if (isSingleTapEnabled
        && mayBeSingleTap
        && !keyClickedOnTouchDown
        && (currentTime - touchInteractionStartTime < TAP_TIMEOUT_MS)) {
      // TalkBack OV: after a swipe focused a key, the double tap must activate that key, not the
      // node under the finger or the app behind the keyboard.
      // TalkBack OV: on a keyboard the double tap acts on the key the focus is on, re-resolved at
      // click time, whichever containment switch is set. It used to be skipped when containment was
      // on, and the normal path then clicked whatever node the touch had picked, which after a key
      // press is often a container that cannot be clicked, so the tap ended in the failure earcon.
      boolean tapOnKeyboard = isImeKey(lastFocusableNodeBeingTouched);
      boolean tapOnNothing =
          lastFocusableNodeBeingTouched == null
              && KeyboardSwipeInterceptor.keyboardTyping(service);
      // The node the touch picked is the one he means, so the normal tap path acts on it. Our
      // recorded key is only used when the touch picked nothing, which happens when the keyboard
      // redrew under the finger.
      boolean tookTap = false;
      if (service != null && tapOnNothing) {
        tookTap = KeyboardSwipeInterceptor.clickFocusedKey(service);
      }
      FocusTrace.logNote(
          "keyTap",
          "tap: touch="
              + (lastFocusableNodeBeingTouched == null
                  ? "null"
                  : KeyboardSwipeInterceptor.describe(lastFocusableNodeBeingTouched.unwrap()))
              + " tapOnKeyboard="
              + tapOnKeyboard
              + " tapOnNothing="
              + tapOnNothing
              + " took="
              + tookTap
              + " containmentTouching="
              + com.google.android.accessibility.talkback.keyboard.KeyboardFocusContainment.isTouchInProgress()
              + " liftToType="
              + isEnableLiftToType()
              + " mayBeSingleTap="
              + mayBeSingleTap
              + " sinceTouchStart="
              + (currentTime - touchInteractionStartTime));
      if (tookTap) {
        result = true;
      } else {
        // Perform click for single-tap mode.
        result =
            interpretationReceiver.input(
                eventId,
                /* event= */ null,
                Interpretation.Touch.create(TAP, lastFocusableNodeBeingTouched));
      }
    }
    // Perform Custom Action menu switching in reading control
    interpretationReceiver.input(eventId, null, Interpretation.TouchInteraction.create(false));

    reset();
    return result;
  }

  /**
   * If the focused node exists, then 1. When splitTapEverywhere is configured and either it set
   * text entry key or the window type is IME, perform click action. 2. Otherwise, perform click
   * action for all clickable nodes.
   *
   * @return {@code true} if successfully performs click action.
   */
  public boolean performSplitTap(EventId eventId) {
    if (lastFocusableNodeBeingTouched != null) {
      if (splitTapEverywhere
          || (Role.getRole(lastFocusableNodeBeingTouched) == Role.ROLE_TEXT_ENTRY_KEY
              || AccessibilityWindowInfoUtils.getType(
                      AccessibilityNodeInfoUtils.getWindow(lastFocusableNodeBeingTouched))
                  == TYPE_INPUT_METHOD)) {
        // Perform click action for lift-to-type mode.
        interpretationReceiver.input(
            eventId,
            /* event= */ null,
            Interpretation.Touch.create(LIFT, lastFocusableNodeBeingTouched));
        isSplitTap = true;
        return true;
      }
    }
    return false;
  }

  private boolean touchFocusedNode(AccessibilityNodeInfoCompat node, @Nullable EventId eventId) {
    return mayBeRefocusAction
        && (node != null)
        && interpretationReceiver.input(
            eventId, /* event= */ null, Interpretation.Touch.create(TOUCH_FOCUSED_NODE, node));
  }

  private boolean touchNewNode(AccessibilityNodeInfoCompat node, EventId eventId) {

    boolean result =
        interpretationReceiver.input(
            eventId, /* event= */ null, Interpretation.Touch.create(TOUCH_UNFOCUSED_NODE, node));

    if (result
        && isEnableLiftToType()
        && supportsLiftToType(node)
        && AccessibilityNodeInfoUtils.isLongClickable(node)) {
      postDelayHandler.longPressAfterTimeout();
    }
    return result;
  }

  /** TalkBack OV: returns whether the node is a clickable key inside an input method window. */
  private boolean isImeKey(@Nullable AccessibilityNodeInfoCompat node) {
    if (node == null || !node.isClickable()) {
      return false;
    }
    AccessibilityWindowInfoCompat window = AccessibilityNodeInfoUtils.getWindow(node);
    return AccessibilityWindowInfoUtils.getType(window) == TYPE_INPUT_METHOD;
  }

  /** TalkBack OV: returns whether the node is the delete or backspace key of a keyboard. */
  private static boolean isDeleteKey(@Nullable AccessibilityNodeInfoCompat node) {
    if (node == null) {
      return false;
    }
    CharSequence viewId = node.getViewIdResourceName();
    if (viewId != null && viewId.toString().toLowerCase(Locale.ROOT).contains("delete")) {
      return true;
    }
    CharSequence description = node.getContentDescription();
    if (description == null) {
      return false;
    }
    String text = description.toString().trim().toLowerCase(Locale.ROOT);
    return text.equals("delete")
        || text.equals("backspace")
        || text.equals("delete key")
        || text.equals("delete character")
        || text.equals("حذف")
        || text.equals("مسح")
        || text.equals("حذف حرف");
  }

  /** TalkBack OV: clicks a keyboard key while the finger is still down. */
  private void clickKeyOnTouchDown() {
    AccessibilityNodeInfoCompat node = lastFocusableNodeBeingTouched;
    if (!isEnableLiftToType() || !isImeKey(node)) {
      return;
    }
    FocusTrace.setCaller("keyClick", "click the key under the finger");
    FocusTrace.logAction("keyClick", "focus the key", node.unwrap());
    // Keep the focus on the key itself, so a following swipe continues from it inside the keyboard.
    if (!node.isAccessibilityFocused()) {
      node.performAction(AccessibilityNodeInfoCompat.ACTION_ACCESSIBILITY_FOCUS);
    }
    // The keyboard's click makes the app take input focus back, and TalkBack would follow it out of
    // the keyboard; drop that one focus event.
    EventState.getInstance().setFlag(EventState.EVENT_SKIP_FOCUS_SYNC_FROM_VIEW_FOCUSED);
    interpretationReceiver.input(
        EVENT_ID_UNTRACKED, /* event= */ null, Interpretation.Touch.create(LIFT, node));
    keyClickedOnTouchDown = true;
    keyRefocusStage = 0;
    postDelayHandler.keyRefocusAfterDelay(KEY_REFOCUS_DELAY_MS);
    if (isDeleteKey(node)) {
      postDelayHandler.deleteRepeatAfterDelay(DELETE_REPEAT_INTERVAL_MS);
    }
  }

  /**
   * TalkBack OV: puts accessibility focus back on the key after the click, because the app's text
   * change pulls it out of the keyboard. It does nothing if the key is gone or already focused.
   */
  private void keepFocusOnKey() {
    FocusTrace.setCaller("keyRefocus", "put focus back on the key");
    if (keyRefocusStage == 0) {
      keyRefocusStage = 1;
      postDelayHandler.keyRefocusAfterDelay(KEY_REFOCUS_DELAY_MS * 3);
    } else {
      keyRefocusStage = 0;
      EventState.getInstance().clearFlag(EventState.EVENT_SKIP_FOCUS_SYNC_FROM_VIEW_FOCUSED);
    }
    AccessibilityNodeInfoCompat node = lastFocusableNodeBeingTouched;
    if (isImeKey(node) && node.refresh() && !node.isAccessibilityFocused()) {
      node.performAction(AccessibilityNodeInfoCompat.ACTION_ACCESSIBILITY_FOCUS);
    }
  }

  /** TalkBack OV: repeats the delete key while the finger stays on it. */
  private void repeatDeleteKey() {
    AccessibilityNodeInfoCompat node = lastFocusableNodeBeingTouched;
    if (!isEnableLiftToType() || !isImeKey(node) || !isDeleteKey(node) || !node.refresh()) {
      return;
    }
    FocusTrace.setCaller("deleteRepeat", "press the delete key again");
    interpretationReceiver.input(
        EVENT_ID_UNTRACKED, /* event= */ null, Interpretation.Touch.create(LIFT, node));
    postDelayHandler.deleteRepeatAfterDelay(DELETE_REPEAT_INTERVAL_MS);
  }

  /** Delays for detecting long-presses and unique touches */
  private static class PostDelayHandler
      extends WeakReferenceHandler<FocusProcessorForTapAndTouchExploration> {
    private static final int MSG_REFOCUS = 1;
    private static final int MSG_LONG_CLICK_LAST_NODE = 2;
    private static final int MSG_KEY_DOWN_CLICK = 3;
    private static final int MSG_DELETE_REPEAT = 4;
    private static final int MSG_KEY_REFOCUS = 5;

    private long longPressDelayMs;

    private PostDelayHandler(
        FocusProcessorForTapAndTouchExploration parent, long longPressDelayMs) {
      super(parent);
      this.longPressDelayMs = longPressDelayMs;
    }

    @Override
    protected void handleMessage(Message msg, FocusProcessorForTapAndTouchExploration parent) {
      if (parent == null) {
        return;
      }
      switch (msg.what) {
        case MSG_REFOCUS ->
            parent.touchFocusedNode(parent.lastFocusableNodeBeingTouched, /* eventId= */ null);
        case MSG_LONG_CLICK_LAST_NODE -> {
          if (parent.supportsLiftToType(parent.lastFocusableNodeBeingTouched)) {
            parent.interpretationReceiver.input(
                /* eventId= */ null,
                /* event= */ null,
                Interpretation.Touch.create(LONG_PRESS, parent.lastFocusableNodeBeingTouched));
            parent.mayBeLiftToType = false;
          }
        }
        case MSG_KEY_DOWN_CLICK -> parent.clickKeyOnTouchDown();
        case MSG_DELETE_REPEAT -> parent.repeatDeleteKey();
        case MSG_KEY_REFOCUS -> parent.keepFocusOnKey();
        default -> {}
      }
    }

    private void longPressAfterTimeout() {
      removeMessages(MSG_LONG_CLICK_LAST_NODE);
      sendEmptyMessageDelayed(MSG_LONG_CLICK_LAST_NODE, longPressDelayMs);
    }

    private void keyDownClickAfterDelay(long delayMs) {
      removeMessages(MSG_KEY_DOWN_CLICK);
      sendEmptyMessageDelayed(MSG_KEY_DOWN_CLICK, delayMs);
    }

    private void cancelKeyDownClick() {
      removeMessages(MSG_KEY_DOWN_CLICK);
    }

    private void deleteRepeatAfterDelay(long delayMs) {
      removeMessages(MSG_DELETE_REPEAT);
      sendEmptyMessageDelayed(MSG_DELETE_REPEAT, delayMs);
    }

    private void cancelDeleteRepeat() {
      removeMessages(MSG_DELETE_REPEAT);
    }

    private void keyRefocusAfterDelay(long delayMs) {
      removeMessages(MSG_KEY_REFOCUS);
      sendEmptyMessageDelayed(MSG_KEY_REFOCUS, delayMs);
    }

    private void cancelKeyRefocus() {
      removeMessages(MSG_KEY_REFOCUS);
    }

    private void cancelLongPress() {
      removeMessages(MSG_LONG_CLICK_LAST_NODE);
    }

    private void refocusAfterTimeout() {
      removeMessages(MSG_REFOCUS);

      final Message msg = obtainMessage(MSG_REFOCUS);
      sendMessageDelayed(msg, TAP_TIMEOUT_MS);
    }

    private void cancelRefocusTimeout() {
      removeMessages(MSG_REFOCUS);
    }
  }

  public void setTypingMethod(@TypingMethod int type) {
    if (!splitTapEverywhere || typingMethod != type) {
      reset();
      typingMethod = type;
    }
  }

  @TypingMethod
  public int getTypingMethod() {
    return typingMethod;
  }

  public void setTypingLongPressDurationMs(int duration) {
    longPressDuration = (long) duration;
    if (postDelayHandler != null) {
      postDelayHandler.longPressDelayMs = longPressDuration;
    }
  }
}
