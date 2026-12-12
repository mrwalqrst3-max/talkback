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

package com.google.android.accessibility.talkback.preference.base;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import androidx.annotation.Nullable;
import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;
import com.google.android.accessibility.talkback.R;
import com.google.android.accessibility.talkback.speech.PronunciationTableActivity;

/**
 * The pronunciation layer's settings: what is changed before the text reaches the speech engine.
 *
 * <p>It sits inside the text-to-speech settings, where the fork already keeps its speech settings,
 * rather than in a place of its own. Every switch says in plain Arabic what it changes, because a
 * switch the user cannot see is only as good as its label.
 */
public class PronunciationSettingsFragment extends TalkbackBaseFragment {

  public PronunciationSettingsFragment() {
    super(R.xml.pronunciation_preferences);
  }

  @Override
  public CharSequence getTitle() {
    return getText(R.string.title_pref_pronunciation);
  }

  @Override
  public void onCreatePreferences(@Nullable Bundle savedInstanceState, String rootKey) {
    super.onCreatePreferences(savedInstanceState, rootKey);
    PreferenceScreen screen = getPreferenceScreen();
    if (screen == null) {
      return;
    }
    Preference dictionary =
        screen.findPreference(getString(R.string.pref_pronunciation_dictionary_key));
    if (dictionary != null) {
      dictionary.setOnPreferenceClickListener(
          preference -> {
            openTable(PronunciationTableActivity.TABLE_DICTIONARY);
            return true;
          });
    }
    Preference removals = screen.findPreference(getString(R.string.pref_pronunciation_removals_key));
    if (removals != null) {
      removals.setOnPreferenceClickListener(
          preference -> {
            openTable(PronunciationTableActivity.TABLE_REMOVALS);
            return true;
          });
    }
    Preference symbols = screen.findPreference(getString(R.string.pref_pronunciation_symbols_key));
    if (symbols != null) {
      symbols.setOnPreferenceClickListener(
          preference -> {
            openTable(PronunciationTableActivity.TABLE_SYMBOLS);
            return true;
          });
    }
  }

  /** Says one line without taking speech away from anything: an announcement, not an utterance. */
  private void announce(CharSequence text) {
    Context context = getActivity();
    if (context == null) {
      return;
    }
    new android.os.Handler(android.os.Looper.getMainLooper())
        .post(
        () -> {
          AccessibilityManager manager =
              (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
          if (manager == null || !manager.isEnabled()) {
            return;
          }
          AccessibilityEvent event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_ANNOUNCEMENT);
          event.getText().add(text);
          event.setPackageName(context.getPackageName());
          event.setClassName(getClass().getName());
          manager.sendAccessibilityEvent(event);
        });
  }

  private void openTable(String table) {
    Intent intent = new Intent(getActivity(), PronunciationTableActivity.class);
    intent.putExtra(PronunciationTableActivity.EXTRA_TABLE, table);
    startActivity(intent);
  }
}
