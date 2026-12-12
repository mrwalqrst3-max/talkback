/*
 * Copyright (C) 2026 The TalkBack fork authors
 * Licensed under the Apache License, Version 2.0.
 */

package com.google.android.accessibility.talkback.plugins;

import android.content.Context;
import android.content.SharedPreferences;
import com.google.android.accessibility.talkback.R;

/**
 * Binds one installed plugin to TalkBack's "Run plugin" gesture shortcut.
 *
 * <p>The shortcut itself is a normal TalkBack action, so the user assigns it to any gesture or
 * keyboard shortcut through TalkBack's own "Customize gestures" screen; this class only remembers
 * which plugin that action runs.
 */
public final class PluginGestures {

  private static final String PREFS = "talkback_plugin_gesture";
  private static final String KEY_PLUGIN = "plugin_name";

  private PluginGestures() {}

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  public static void assign(Context context, String pluginName) {
    prefs(context).edit().putString(KEY_PLUGIN, pluginName == null ? "" : pluginName).apply();
  }

  public static String assigned(Context context) {
    return prefs(context).getString(KEY_PLUGIN, "");
  }

  /** Called from the gesture dispatch when the "Run plugin" action fires. */
  public static boolean runAssignedPlugin(Context context) {
    PluginRuntime.initialize(context);
    String name = assigned(context);
    JieshuoServiceFacade facade = PluginRuntime.facade();
    if (name == null || name.isEmpty()) {
      if (facade != null) {
        facade.sendMsg(context.getString(R.string.plugin_no_gesture_plugin));
      }
      return false;
    }
    return PluginRuntime.runPlugin(
        context, name, PluginRuntime.host().currentFocusNode(), facade);
  }
}
