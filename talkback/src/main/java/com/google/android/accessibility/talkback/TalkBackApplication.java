/*
 * Copyright (C) 2023 Google Inc.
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

package com.google.android.accessibility.talkback;

import com.google.android.accessibility.talkback.training.PageConfigMapperImpl;
import com.google.android.accessibility.talkback.training.TalkBackDisabledWarmingDialogImpl;
import com.google.android.accessibility.talkback.training.TrainingConfigMapperImpl;
import com.google.android.accessibility.talkback.training.TrainingSectionLoggerImpl;
import com.google.android.accessibility.talkback.training.content.TutorialContentSupplierImpl;
import com.google.android.accessibility.talkback.trainingcommon.TrainingActivityInterfaceInjector;
import com.google.android.accessibility.talkback.trainingcommon.content.TutorialContentInterfaceInjector;
import android.util.Log;
import com.google.android.accessibility.utils.FormFactorUtils;
import com.google.android.play.core.splitcompat.SplitCompatApplication;

/**
 * A top level Application for TalkBack. It extends SplitCompatApplication to enable SplitCompat,
 * which allows our app to access code and resources from a downloaded module.
 */
public class TalkBackApplication extends SplitCompatApplication {

  @Override
  public void onCreate() {
    // TalkBack OV: installed before anything else, so a crash in our own startup is reported too.
    com.google.android.accessibility.talkback.crash.CrashReporter.install(this);
    super.onCreate();

    // TalkBack OV: our plugin host must never be able to stop the screen reader from starting.
    try {
      com.google.android.accessibility.talkback.plugins.PluginRuntime.initialize(this);
    } catch (RuntimeException | LinkageError e) {
      Log.w("TalkBackApplication", "Plugin runtime did not start: " + e);
    }

    FormFactorUtils.initialize(this);
    PackageNameProvider.initialize(this);
    TrainingActivityInterfaceInjector.initialize(
        new TrainingConfigMapperImpl(),
        new PageConfigMapperImpl(),
        TrainingSectionLoggerImpl::new,
        TalkBackDisabledWarmingDialogImpl::new);
    TutorialContentInterfaceInjector.initialize(new TutorialContentSupplierImpl());
  }
}
