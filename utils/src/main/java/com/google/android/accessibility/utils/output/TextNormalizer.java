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

package com.google.android.accessibility.utils.output;

import java.util.Collections;
import java.util.List;

/**
 * The one place the pronunciation layer sits: every text about to be spoken passes through it.
 *
 * <p>It lives here, as an interface, because the speech controller is in this module and the rules
 * and their settings belong to the app. The controller calls it for every utterance, so no speech
 * path can skip it, and it is told whether the text is a literal reading, which it must return
 * unchanged.
 */
public interface TextNormalizer {

  /**
   * The text to speak.
   *
   * @param text what would otherwise be spoken
   * @param literalReading true when the user asked for the text as written
   */
  String normalize(CharSequence text, boolean literalReading);

  /**
   * Splits already-normalized text into the runs that should be spoken one after another, which is
   * how a sentence that mixes Arabic with Latin words or numbers keeps its reading order on engines
   * that reorder mixed text.
   *
   * <p>The default is one run, which is what every text got before this existed. The speech
   * controller falls back to one run whenever the split gives it nothing usable, so a broken split
   * can only cost the split, never the speech.
   */
  default List<String> splitForSpeech(String normalizedText) {
    return Collections.singletonList(normalizedText);
  }
}
