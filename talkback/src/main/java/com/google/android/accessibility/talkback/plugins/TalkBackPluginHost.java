/*
 * Copyright (C) 2026 The TalkBack fork authors
 * Licensed under the Apache License, Version 2.0.
 */

package com.google.android.accessibility.talkback.plugins;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.graphics.Path;
import android.speech.tts.TextToSpeech;
import android.util.Log;
import org.checkerframework.checker.nullness.qual.Nullable;
import android.view.accessibility.AccessibilityNodeInfo;
import com.google.android.accessibility.talkback.TalkBackService;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The fork side of the plugin facade: speech, focus reading and gesture dispatch. */
public final class TalkBackPluginHost implements JieshuoServiceFacade.PluginHost {

  private static final String TAG = "TalkBackPlugins";

  private final Context context;
  private final PluginManager manager;
  private volatile TextToSpeech tts;
  private volatile boolean ttsReady;

  public TalkBackPluginHost(Context context) {
    this.context = context.getApplicationContext();
    this.manager = new PluginManager(this.context);
    // TalkBack OV: no speech engine here. The host is created when the app process starts, and a
    // second engine at that moment is heavy enough to hurt on a low-memory device. It is created
    // on the first plugin that actually speaks, and a failure there is not fatal.
  }

  /** The speech engine, created the first time a plugin speaks. */
  private @Nullable TextToSpeech ensureTts() {
    TextToSpeech engine = tts;
    if (engine != null) {
      return engine;
    }
    synchronized (this) {
      if (tts == null) {
        try {
          tts =
              new TextToSpeech(
                  context,
                  status -> {
                    ttsReady = status == TextToSpeech.SUCCESS;
                    TextToSpeech created = tts;
                    if (ttsReady && created != null) {
                      try {
                        created.setLanguage(Locale.getDefault());
                      } catch (RuntimeException e) {
                        // Missing voice data for the locale is not fatal.
                      }
                    }
                  });
        } catch (RuntimeException | LinkageError e) {
          Log.w(TAG, "Could not start the plugin speech engine: " + e);
          return null;
        }
      }
      return tts;
    }
  }

  // Speech ------------------------------------------------------------

  @Override
  public void speak(String text) {
    if (text == null || text.isEmpty()) {
      return;
    }
    TextToSpeech engine = ensureTts();
    if (engine != null && ttsReady) {
      try {
        engine.speak(text, TextToSpeech.QUEUE_ADD, null, "talkback-plugin");
      } catch (RuntimeException e) {
        Log.w(TAG, "Plugin speech failed: " + e);
      }
    }
  }

  @Override
  public void speakResource(int resId) {
    try {
      speak(context.getString(resId));
    } catch (RuntimeException e) {
      Log.w(TAG, "unknown string resource " + resId, e);
    }
  }

  @Override
  public void stopSpeech() {
    if (tts != null) {
      tts.stop();
    }
    TalkBackService service = TalkBackService.getInstance();
    if (service != null) {
      service.interruptAllFeedback(false);
    }
  }

  @Override
  public void stopEverything(boolean includeAutomation) {
    stopSpeech();
  }

  @Override
  public boolean isSpeaking() {
    return tts != null && tts.isSpeaking();
  }

  // Focus and nodes ---------------------------------------------------

  @Override
  public AccessibilityNodeInfo currentFocusNode() {
    AccessibilityNodeInfo root = activeWindowRoot();
    if (root == null) {
      return null;
    }
    AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
    if (focused == null) {
      focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
    }
    return focused;
  }

  @Override
  public AccessibilityNodeInfo activeWindowRoot() {
    TalkBackService service = TalkBackService.getInstance();
    return service == null ? null : service.getRootInActiveWindow();
  }

  @Override
  public AccessibilityNodeInfo rootOf(AccessibilityNodeInfo node) {
    if (node == null) {
      return null;
    }
    AccessibilityNodeInfo current = node;
    while (current.getParent() != null) {
      current = current.getParent();
    }
    return current;
  }

  @Override
  public String composeNodeText(AccessibilityNodeInfo node) {
    if (node == null) {
      return "";
    }
    String text = node.getText() == null ? "" : node.getText().toString();
    String description =
        node.getContentDescription() == null ? "" : node.getContentDescription().toString();
    String hint = node.getHintText() == null ? "" : node.getHintText().toString();
    String combined = text;
    if (!description.isEmpty() && !description.equals(text)) {
      combined = combined.isEmpty() ? description : combined + " " + description;
    }
    if (combined.isEmpty()) {
      combined = hint;
    }
    return combined.trim();
  }

  @Override
  public String composePageText(int minLength) {
    List<String> parts = new ArrayList<>();
    for (AccessibilityNodeInfo node : pageTextNodes()) {
      String text = composeNodeText(node);
      if (!text.isEmpty() && text.length() >= minLength) {
        parts.add(text);
      }
    }
    return String.join(", ", parts);
  }

  @Override
  public List<AccessibilityNodeInfo> pageTextNodes() {
    List<AccessibilityNodeInfo> out = new ArrayList<>();
    collect(activeWindowRoot(), out);
    return out;
  }

  private static void collect(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out) {
    if (node == null) {
      return;
    }
    CharSequence text = node.getText();
    CharSequence description = node.getContentDescription();
    if ((text != null && text.length() > 0)
        || (description != null && description.length() > 0)) {
      out.add(node);
    }
    for (int i = 0; i < node.getChildCount(); i++) {
      collect(node.getChild(i), out);
    }
  }

  // Actions -----------------------------------------------------------

  @Override
  public boolean performNamedAction(String actionName, AccessibilityNodeInfo node) {
    if (actionName == null) {
      return false;
    }
    TalkBackService service = TalkBackService.getInstance();
    if (service == null) {
      return false;
    }
    switch (actionName.toLowerCase(Locale.ROOT)) {
      case "back":
        return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
      case "home":
        return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
      case "recents":
        return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS);
      case "notifications":
        return service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
      case "nextpage":
        return node != null && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
      case "previouspage":
        return node != null && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
      default:
        Log.i(TAG, "action not mapped in this build: " + actionName);
        return false;
    }
  }

  @Override
  public boolean clickNode(AccessibilityNodeInfo node) {
    if (node == null) {
      return false;
    }
    android.graphics.Rect bounds = new android.graphics.Rect();
    node.getBoundsInScreen(bounds);
    if (!bounds.isEmpty() && clickPoint(bounds.centerX(), bounds.centerY())) {
      return true;
    }
    return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
  }

  @Override
  public boolean clickPoint(int x, int y) {
    return dispatchGesture(tap(x, y, 60));
  }

  @Override
  public boolean longClickNode(AccessibilityNodeInfo node) {
    if (node == null) {
      return false;
    }
    android.graphics.Rect bounds = new android.graphics.Rect();
    node.getBoundsInScreen(bounds);
    if (bounds.isEmpty()) {
      return node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK);
    }
    return press(bounds.centerX(), bounds.centerY(), 600);
  }

  @Override
  public boolean longClickPoint(int x, int y) {
    return press(x, y, 600);
  }

  @Override
  public boolean press(int x, int y, int ms) {
    return dispatchGesture(tap(x, y, Math.max(50, ms)));
  }

  @Override
  public boolean swipe(int x1, int y1, int x2, int y2, int ms) {
    Path path = new Path();
    path.moveTo(x1, y1);
    path.lineTo(x2, y2);
    GestureDescription.StrokeDescription stroke =
        new GestureDescription.StrokeDescription(path, 0, Math.max(50, ms));
    return dispatchGesture(new GestureDescription.Builder().addStroke(stroke).build());
  }

  @Override
  public boolean scroll(AccessibilityNodeInfo node, boolean forward) {
    if (node == null) {
      return false;
    }
    return node.performAction(
        forward
            ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
  }

  private static GestureDescription tap(int x, int y, int durationMs) {
    Path path = new Path();
    path.moveTo(x, y);
    GestureDescription.StrokeDescription stroke =
        new GestureDescription.StrokeDescription(path, 0, durationMs);
    return new GestureDescription.Builder().addStroke(stroke).build();
  }

  private static boolean dispatchGesture(GestureDescription gesture) {
    TalkBackService service = TalkBackService.getInstance();
    if (service == null) {
      return false;
    }
    return service.dispatchGesture(gesture, null, null);
  }

  // Display and paths -------------------------------------------------

  @Override
  public int displayWidth() {
    return context.getResources().getDisplayMetrics().widthPixels;
  }

  @Override
  public int displayHeight() {
    return context.getResources().getDisplayMetrics().heightPixels;
  }

  @Override
  public File pluginDir(String name) {
    return manager.pluginDir(name);
  }

  @Override
  public File pluginsRoot() {
    return manager.pluginsDir();
  }

  @Override
  public File dataRoot() {
    return context.getExternalFilesDir(null);
  }
}
