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

import android.content.Context;
import com.google.android.accessibility.talkback.R;
import com.google.android.accessibility.utils.SharedPreferencesUtils;

/**
 * TalkBack OV: a passive mode that only writes the focus trace.
 *
 * <p>It exists so the same trace can be recorded while another screen reader does the reading. In
 * this mode the service never feeds the feedback pipeline, so it cannot speak, cannot play an
 * earcon or a vibration, and cannot perform an action; and it does not ask for touch exploration,
 * so it does not take a gesture that belongs to the other screen reader.
 */
public final class TraceOnlyMode {

  private TraceOnlyMode() {}

  /** Whether passive trace-only mode is switched on. */
  public static boolean isOn(Context context) {
    if (context == null) {
      return false;
    }
    return SharedPreferencesUtils.getBooleanPref(
        SharedPreferencesUtils.getSharedPreferences(context),
        context.getResources(),
        R.string.pref_trace_only_key,
        R.bool.pref_trace_only_default);
  }
}
