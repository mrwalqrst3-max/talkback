/*
 * Copyright (C) 2023 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.android.accessibility.utils.gestures;

import android.view.ViewConfiguration;

/** This class contains timeout values that control the behavior of gesture detection. */
public final class GestureConfiguration {

  /**
   * The maximum number of milliseconds that can be between two taps for them to count as a
   * multi-tap gesture.
   */
  public static final int DOUBLE_TAP_TIMEOUT_MS = ViewConfiguration.getDoubleTapTimeout() - 50;

  // TalkBack OV: the multi-tap window and the legacy touch-exploration delay can be tuned at
  // runtime by the user's "response speed" preference. Zero means "use the default value".
  private static volatile int multiTapTimeoutOverrideMs = 0;
  private static volatile int legacyTouchDelayOverrideMs = 0;

  /** Sets the multi-tap window in milliseconds, or 0 to use the platform default. */
  public static void setMultiTapTimeoutMs(int timeoutMs) {
    // A window shorter than this makes a double tap impossible, so it is never used.
    multiTapTimeoutOverrideMs = timeoutMs <= 0 ? 0 : Math.max(250, timeoutMs);
  }

  /** Returns the multi-tap window in milliseconds. */
  public static int getDoubleTapTimeoutMs() {
    int override = multiTapTimeoutOverrideMs;
    return override > 0 ? override : DOUBLE_TAP_TIMEOUT_MS;
  }

  /** Sets the legacy (pre-Android 13) touch exploration delay, or 0 to use the default. */
  public static void setLegacyTouchDelayMs(int delayMs) {
    legacyTouchDelayOverrideMs = Math.max(0, delayMs);
  }

  /** Returns the legacy (pre-Android 13) touch exploration delay in milliseconds. */
  public static int getLegacyTouchDelayMs() {
    int override = legacyTouchDelayOverrideMs;
    return override > 0 ? override : DOUBLE_TAP_TIMEOUT_MS;
  }

  private GestureConfiguration() {}
}
