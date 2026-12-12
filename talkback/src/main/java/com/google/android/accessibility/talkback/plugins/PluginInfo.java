/*
 * Copyright (C) 2026 The TalkBack fork authors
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

package com.google.android.accessibility.talkback.plugins;

import java.io.File;

/** One installed plugin: a directory holding main.lua. */
public final class PluginInfo {

  public final String name;
  public final boolean enabled;
  public final File mainLua;

  public PluginInfo(String name, boolean enabled, File mainLua) {
    this.name = name;
    this.enabled = enabled;
    this.mainLua = mainLua;
  }

  public String displayLabel(android.content.Context context) {
    return enabled
        ? name
        : context.getString(
            com.google.android.accessibility.talkback.R.string.plugin_disabled_suffix, name);
  }
}
