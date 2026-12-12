/*
 * Copyright (C) 2026 The TalkBack fork authors
 * Licensed under the Apache License, Version 2.0.
 */

package com.google.android.accessibility.talkback.plugins;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;
import com.google.android.accessibility.talkback.R;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.luaj.vm2.LuaFunction;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

/**
 * Jieshuo-compatible service facade for the TalkBack fork.
 *
 * <p>Nodes crossing the boundary are platform AccessibilityNodeInfo objects, never compat
 * wrappers. The object is registered as both globals "service" and "this" before every call,
 * and "node"/"cmd" are set per call and cleared afterwards. Boolean returns mean the action was
 * issued, never that it completed.
 *
 * <p>Deliberate deviations from Jieshuo: per-plugin namespaced storage instead of a global store,
 * and no TLS bypass anywhere.
 */
public class JieshuoServiceFacade {

  private static final String PREFS_NAME = "talkback_plugin_shared_data";

  private final PluginHost host;
  private final Handler mainHandler;
  private final Context context;
  private final Map<String, LuaFunction> eventHooks = new HashMap<>();
  private final SharedPreferences prefs;
  private final ClipboardManager clipboard;
  private volatile TextToSpeech tts;

  private volatile boolean ttsReady;
  private String lastSpokenText = "";
  private String currentPlugin = "";
  private String appendBuffer = "";

  public JieshuoServiceFacade(PluginHost host, Handler mainHandler, Context context) {
    this.host = host;
    this.mainHandler = mainHandler;
    this.context = context.getApplicationContext();
    this.prefs = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    this.clipboard = (ClipboardManager) this.context.getSystemService(Context.CLIPBOARD_SERVICE);
    this.tts = new TextToSpeech(this.context, status -> {
      ttsReady = status == TextToSpeech.SUCCESS;
      TextToSpeech engine = this.tts;
      if (ttsReady && engine != null) {
        try {
          engine.setLanguage(Locale.getDefault());
        } catch (RuntimeException e) {
          // A missing voice for the locale is not fatal.
        }
      }
    });
  }

  /** Which plugin is running; namespaces storage and stops a plugin calling itself. */
  public void setCurrentPlugin(String name) {
    currentPlugin = name == null ? "" : name;
  }

  public String getCurrentPlugin() {
    return currentPlugin;
  }

  public void shutdown() {
    if (tts != null) {
      tts.stop();
      tts.shutdown();
    }
  }

  /** The fork side: speech, focus and gestures. */
  public interface PluginHost {
    void speak(String text);

    void speakResource(int resId);

    void stopSpeech();

    void stopEverything(boolean includeAutomation);

    boolean isSpeaking();

    AccessibilityNodeInfo currentFocusNode();

    AccessibilityNodeInfo activeWindowRoot();

    AccessibilityNodeInfo rootOf(AccessibilityNodeInfo node);

    String composeNodeText(AccessibilityNodeInfo node);

    String composePageText(int minLength);

    List<AccessibilityNodeInfo> pageTextNodes();

    boolean performNamedAction(String actionName, AccessibilityNodeInfo node);

    boolean clickNode(AccessibilityNodeInfo node);

    boolean clickPoint(int x, int y);

    boolean longClickNode(AccessibilityNodeInfo node);

    boolean longClickPoint(int x, int y);

    boolean press(int x, int y, int ms);

    boolean swipe(int x1, int y1, int x2, int y2, int ms);

    boolean scroll(AccessibilityNodeInfo node, boolean forward);

    int displayWidth();

    int displayHeight();

    File pluginDir(String name);

    File pluginsRoot();

    File dataRoot();
  }

  // ------------------------------------------------------------------
  // 1. Speech and stop
  // ------------------------------------------------------------------

  public void speak(String text) {
    lastSpokenText = text == null ? "" : text;
    host.speak(lastSpokenText);
  }

  /** Keep the int overload: a resource id must never be spoken as a number. */
  public void speak(int resId) {
    host.speakResource(resId);
  }

  public void asyncSpeak(String text) {
    lastSpokenText = text == null ? "" : text;
    final String value = lastSpokenText;
    mainHandler.post(() -> host.speak(value));
  }

  public void appendSpeak(String text) {
    // The fork has no queue-append yet: hold the text briefly and speak the joined result.
    if (text == null || text.isEmpty()) {
      return;
    }
    appendBuffer = appendBuffer.isEmpty() ? text : appendBuffer + ", " + text;
    final String value = appendBuffer;
    mainHandler.post(() -> host.speak(value));
    mainHandler.postDelayed(() -> appendBuffer = "", 1500);
  }

  public void postSpeak(long delayMs, String text) {
    mainHandler.postDelayed(() -> speak(text), Math.max(0, delayMs));
  }

  public void rawSpeak(String text) {
    speak(text);
  }

  public void ttsSpeak(String text) {
    speak(text);
  }

  public void splitSpeak(String text) {
    splitSpeak(text, false);
  }

  public void splitSpeak(String text, boolean slow) {
    if (text == null) {
      return;
    }
    String[] parts = text.split("(?<=[.!?;:,\u060C\u061B\u061F\u3002\uFF01\uFF1F])\\s+");
    StringBuilder joined = new StringBuilder();
    for (String part : parts) {
      if (part.trim().isEmpty()) {
        continue;
      }
      if (joined.length() > 0) {
        joined.append(", ");
      }
      joined.append(part.trim());
    }
    speak(joined.length() == 0 ? text : joined.toString());
  }

  public void stop() {
    host.stopSpeech();
  }

  public void allStop() {
    host.stopEverything(true);
  }

  public void cancelAll() {
    host.stopEverything(true);
  }

  public void cancelAll(boolean includeAutomation) {
    host.stopEverything(includeAutomation);
  }

  public boolean isSpeaking() {
    return host.isSpeaking();
  }

  public String getLastSpeakText() {
    return lastSpokenText;
  }

  public void beep() {
    try {
      ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
      tone.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
      mainHandler.postDelayed(tone::release, 400);
    } catch (RuntimeException e) {
      // Audio focus can refuse a cue.
    }
  }

  /** The int is an intensity step, not milliseconds. */
  public void vibrate(int intensity) {
    Vibrator vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
    if (vibrator == null || !vibrator.hasVibrator()) {
      return;
    }
    long ms = Math.max(1, Math.min(4, intensity)) * 40L;
    vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
  }

  public void play(String name) {
    // No sound scheme in this build; unknown names are ignored rather than thrown.
  }

  // ------------------------------------------------------------------
  // 2. Focus and node reading
  // ------------------------------------------------------------------

  /** Falls back to the active window root, which is what scripts rely on. */
  public AccessibilityNodeInfo getFocusView() {
    AccessibilityNodeInfo node = host.currentFocusNode();
    return node != null ? node : host.activeWindowRoot();
  }

  public AccessibilityNodeInfo findFocusView() {
    return host.currentFocusNode();
  }

  public AccessibilityNodeInfo findFocusView(AccessibilityNodeInfo def) {
    AccessibilityNodeInfo node = host.currentFocusNode();
    return node != null ? node : def;
  }

  public AccessibilityNodeInfo getRootInActiveWindow() {
    return host.activeWindowRoot();
  }

  public AccessibilityNodeInfo getRootInActiveWindow(AccessibilityNodeInfo node) {
    return node != null ? host.rootOf(node) : host.activeWindowRoot();
  }

  public AccessibilityNodeInfo getRootNode(AccessibilityNodeInfo node) {
    return host.rootOf(node);
  }

  public AccessibilityNodeInfo getRootNodeInfo() {
    return host.activeWindowRoot();
  }

  public String getText(AccessibilityNodeInfo node) {
    return node == null ? "" : host.composeNodeText(node);
  }

  public String getRawNodeInfoText(AccessibilityNodeInfo node) {
    if (node == null) {
      return "";
    }
    CharSequence desc = node.getContentDescription();
    if (desc != null && desc.length() > 0) {
      return desc.toString();
    }
    CharSequence text = node.getText();
    return text == null ? "" : text.toString();
  }

  public String getNodeInfoText(AccessibilityNodeInfo node) {
    return getText(node);
  }

  public String getNodeInfoLabel(AccessibilityNodeInfo node) {
    // No label store in this build.
    return "";
  }

  public String getAllText(int minLength) {
    return host.composePageText(minLength);
  }

  public List<AccessibilityNodeInfo> getAllTextList() {
    return host.pageTextNodes();
  }

  public AccessibilityNodeInfo getEditText() {
    List<AccessibilityNodeInfo> all = new ArrayList<>();
    collectAll(host.activeWindowRoot(), all);
    for (AccessibilityNodeInfo node : all) {
      if (node.isEditable()) {
        return node;
      }
    }
    return null;
  }

  /** Phase 1: plain text and #index. The %action and >app prefixes are refused, not faked. */
  public AccessibilityNodeInfo findAccessibilityNodeInfo(String selector) {
    if (selector == null || selector.isEmpty()) {
      return null;
    }
    if (selector.startsWith("%") || selector.startsWith(">") || selector.contains("@")) {
      throw new UnsupportedOperationException(
          "selector prefixes (%, >, @) are not implemented in this build: " + selector);
    }
    String text = selector;
    int index = -99;
    int hash = selector.lastIndexOf('#');
    if (hash > 0) {
      try {
        index = Integer.parseInt(selector.substring(hash + 1).trim());
        text = selector.substring(0, hash);
      } catch (NumberFormatException e) {
        // Not an index; keep the whole selector as text.
      }
    }
    return findAccessibilityNodeInfoByText(text, index);
  }

  public AccessibilityNodeInfo findAccessibilityNodeInfoByText(String text, int index) {
    List<AccessibilityNodeInfo> matches = findAccessibilityNodeInfoByText(text);
    if (matches.isEmpty()) {
      return null;
    }
    int resolved = index < 0 ? matches.size() - 1 : index;
    if (resolved < 0 || resolved >= matches.size()) {
      return null;
    }
    return matches.get(resolved);
  }

  public List<AccessibilityNodeInfo> findAccessibilityNodeInfoByText(String text) {
    List<AccessibilityNodeInfo> out = new ArrayList<>();
    collectByText(host.activeWindowRoot(), text == null ? "" : text, out);
    return out;
  }

  public List<AccessibilityNodeInfo> findAccessibilityNodeInfoById(String viewId) {
    List<AccessibilityNodeInfo> out = new ArrayList<>();
    collectById(host.activeWindowRoot(), viewId == null ? "" : viewId, out);
    return out;
  }

  public List<AccessibilityNodeInfo> findAccessibilityNodeInfoByPinyin(String pinyin) {
    // No pinyin table in this build; an empty list is honest, a guess is not.
    return new ArrayList<>();
  }

  public boolean check(String type, AccessibilityNodeInfo node) {
    return false;
  }

  public boolean isEditView(AccessibilityNodeInfo node) {
    if (node == null) {
      return false;
    }
    CharSequence className = node.getClassName();
    return node.isEditable()
        || (className != null && className.toString().contains("EditText"));
  }

  public boolean isEditable(AccessibilityNodeInfo node) {
    return isEditView(node);
  }

  public boolean isListView(AccessibilityNodeInfo node) {
    if (node == null) {
      return false;
    }
    CharSequence className = node.getClassName();
    return className != null
        && (className.toString().contains("ListView")
            || className.toString().contains("RecyclerView"));
  }

  public boolean isInListView(AccessibilityNodeInfo node) {
    AccessibilityNodeInfo current = node;
    while (current != null) {
      if (isListView(current)) {
        return true;
      }
      current = current.getParent();
    }
    return false;
  }

  public boolean isInScrollView(AccessibilityNodeInfo node) {
    return hasAncestorContaining(node, "ScrollView");
  }

  public boolean isInWebView(AccessibilityNodeInfo node) {
    return hasAncestorContaining(node, "WebView");
  }

  public boolean isClickable(AccessibilityNodeInfo node) {
    return node != null && node.isClickable();
  }

  public boolean isSeekBar(AccessibilityNodeInfo node) {
    if (node == null) {
      return false;
    }
    CharSequence className = node.getClassName();
    return className != null && className.toString().contains("SeekBar");
  }

  public boolean isAccessibilityFocusable(AccessibilityNodeInfo node) {
    return node != null && node.isAccessibilityFocused();
  }

  public boolean accessibilityFocus(AccessibilityNodeInfo node) {
    return node != null && node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS);
  }

  public boolean setAccessibilityFocus(AccessibilityNodeInfo node) {
    return accessibilityFocus(node);
  }

  public boolean clearAccessibilityFocus(AccessibilityNodeInfo node) {
    return node != null
        && node.performAction(AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS);
  }

  // ------------------------------------------------------------------
  // 3. Dispatch, clicking, navigation, editing
  // ------------------------------------------------------------------

  public boolean execute(String actionName) {
    return host.performNamedAction(actionName, null);
  }

  public boolean execute(String actionName, AccessibilityNodeInfo node) {
    return host.performNamedAction(actionName, node);
  }

  public void postExecute(long delayMs, String actionName, AccessibilityNodeInfo node) {
    mainHandler.postDelayed(() -> execute(actionName, node), Math.max(0, delayMs));
  }

  public void postExecute(
      long delayMs, String actionName, AccessibilityNodeInfo node, LuaFunction callback) {
    mainHandler.postDelayed(
        () -> {
          boolean ok = execute(actionName, node);
          if (callback != null) {
            callback.call(
                LuaValue.valueOf(ok),
                LuaValue.NIL,
                node == null ? LuaValue.NIL : org.luaj.vm2.lib.jse.CoerceJavaToLua.coerce(node));
          }
        },
        Math.max(0, delayMs));
  }

  public boolean click(AccessibilityNodeInfo node) {
    return node != null && host.clickNode(node);
  }

  public boolean click(int x, int y) {
    return host.clickPoint(x, y);
  }

  /** Ratios when both coordinates are at most 1, pixels otherwise. Scripts depend on this. */
  public void click(double x, double y) {
    if (x <= 1.0d && y <= 1.0d) {
      host.clickPoint((int) (x * host.displayWidth()), (int) (y * host.displayHeight()));
    } else {
      host.clickPoint((int) x, (int) y);
    }
  }

  public boolean toClick(AccessibilityNodeInfo node) {
    if (node == null) {
      return false;
    }
    accessibilityFocus(node);
    return click(node);
  }

  public boolean toClick() {
    return toClick(getFocusView());
  }

  public boolean toClick(int x, int y) {
    return click(x, y);
  }

  public boolean click(LuaTable table) {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "multi-step click tables are not implemented in this build"));
  }

  public boolean click(LuaTable table, LuaFunction callback) {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "multi-step click tables are not implemented in this build"));
  }

  public boolean toLongClick(AccessibilityNodeInfo node) {
    return node != null && host.longClickNode(node);
  }

  public boolean toLongClick() {
    return toLongClick(getFocusView());
  }

  public boolean longClick(AccessibilityNodeInfo node) {
    return toLongClick(node);
  }

  public boolean longClick(int x, int y) {
    return host.longClickPoint(x, y);
  }

  public boolean press(int x, int y, int ms) {
    return host.press(x, y, ms);
  }

  public boolean press(AccessibilityNodeInfo node, int ms) {
    if (node == null) {
      return false;
    }
    android.graphics.Rect bounds = new android.graphics.Rect();
    node.getBoundsInScreen(bounds);
    return host.press(bounds.centerX(), bounds.centerY(), ms);
  }

  public boolean swipe(int x1, int y1, int x2, int y2, int ms) {
    return host.swipe(x1, y1, x2, y2, ms);
  }

  public boolean swipe(double x1, double y1, double x2, double y2, int ms) {
    if (x1 <= 1.0d && y1 <= 1.0d && x2 <= 1.0d && y2 <= 1.0d) {
      return host.swipe(
          (int) (x1 * host.displayWidth()),
          (int) (y1 * host.displayHeight()),
          (int) (x2 * host.displayWidth()),
          (int) (y2 * host.displayHeight()),
          ms);
    }
    return host.swipe((int) x1, (int) y1, (int) x2, (int) y2, ms);
  }

  public boolean scrollForward(AccessibilityNodeInfo node) {
    return host.scroll(node, true);
  }

  public boolean scrollBackward(AccessibilityNodeInfo node) {
    return host.scroll(node, false);
  }

  public boolean toNext() {
    return host.performNamedAction("next", null);
  }

  public boolean toPrevious() {
    return host.performNamedAction("previous", null);
  }

  public boolean toNext(AccessibilityNodeInfo node, boolean child) {
    return host.performNamedAction("next", node);
  }

  public boolean toPrevious(AccessibilityNodeInfo node, boolean child) {
    return host.performNamedAction("previous", node);
  }

  public boolean toNextChar() {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "character granularity is not implemented"));
  }

  public boolean toPreviousChar() {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "character granularity is not implemented"));
  }

  public boolean toNextWord() {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "word granularity is not implemented"));
  }

  public boolean toPreviousWord() {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "word granularity is not implemented"));
  }

  public boolean toNextLine() {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "line granularity is not implemented"));
  }

  public boolean toPreviousLine() {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "line granularity is not implemented"));
  }

  public boolean toNextParagraph() {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "paragraph granularity is not implemented"));
  }

  public boolean toPreviousParagraph() {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "paragraph granularity is not implemented"));
  }

  public boolean toNextRow() {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "row moves are not implemented"));
  }

  public boolean toPreviousRow() {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "row moves are not implemented"));
  }

  public boolean toNextPage() {
    return host.performNamedAction("nextPage", null);
  }

  public boolean toPreviousPage() {
    return host.performNamedAction("previousPage", null);
  }

  public boolean toTextStart() {
    return host.performNamedAction("textStart", null);
  }

  public boolean toTextEnd() {
    return host.performNamedAction("textEnd", null);
  }

  public boolean toListViewStart(AccessibilityNodeInfo node) {
    return host.scroll(node, false);
  }

  public boolean toListViewEnd(AccessibilityNodeInfo node) {
    return host.scroll(node, true);
  }

  public void toBack() {
    host.performNamedAction("back", null);
  }

  public void toHome() {
    host.performNamedAction("home", null);
  }

  public void toRecents() {
    host.performNamedAction("recents", null);
  }

  public void toNotifications() {
    host.performNamedAction("notifications", null);
  }

  public boolean setText(String text) {
    return setText(getFocusView(), text);
  }

  public boolean setText(AccessibilityNodeInfo node, String text) {
    if (node == null) {
      return false;
    }
    Bundle bundle = new Bundle();
    bundle.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
    return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle);
  }

  public boolean insert(AccessibilityNodeInfo node, String text) {
    if (node == null) {
      return false;
    }
    CharSequence existing = node.getText();
    String base = existing == null ? "" : existing.toString();
    int end = node.getTextSelectionEnd();
    if (end < 0 || end > base.length()) {
      end = base.length();
    }
    return setText(node, base.substring(0, end) + (text == null ? "" : text) + base.substring(end));
  }

  public boolean insertText(AccessibilityNodeInfo node, String text) {
    return insert(node, text);
  }

  public boolean paste() {
    return paste(getFocusView());
  }

  public boolean paste(AccessibilityNodeInfo node) {
    if (node == null) {
      return false;
    }
    CharSequence text = clipboardText();
    return text != null && insert(node, text.toString());
  }

  public boolean paste(AccessibilityNodeInfo node, CharSequence text) {
    copy(text);
    return paste(node);
  }

  public boolean paste(CharSequence text) {
    return paste(getFocusView(), text);
  }

  public boolean copy() {
    AccessibilityNodeInfo node = getFocusView();
    String text = node == null ? "" : getText(node);
    if (text.isEmpty()) {
      return false;
    }
    return copy(text);
  }

  public boolean copy(CharSequence text) {
    if (text == null || clipboard == null) {
      return false;
    }
    clipboard.setPrimaryClip(ClipData.newPlainText("TalkBack plugin", text));
    return true;
  }

  public boolean appendCopy() {
    AccessibilityNodeInfo node = getFocusView();
    return appendCopy(node == null ? "" : getText(node));
  }

  public boolean appendCopy(CharSequence text) {
    if (text == null || clipboard == null) {
      return false;
    }
    CharSequence existing = clipboardText();
    String joined = existing == null ? text.toString() : existing + "\n" + text;
    return copy(joined);
  }

  public List<CharSequence> getClipboardList() {
    List<CharSequence> out = new ArrayList<>();
    CharSequence text = clipboardText();
    if (text != null) {
      out.add(text);
    }
    return out;
  }

  public boolean clear(AccessibilityNodeInfo node) {
    return setText(node, "");
  }

  public String getSelectionText() {
    AccessibilityNodeInfo node = getFocusView();
    if (node == null) {
      return "";
    }
    CharSequence text = node.getText();
    if (text == null) {
      return "";
    }
    int start = Math.max(0, node.getTextSelectionStart());
    int end = Math.min(text.length(), node.getTextSelectionEnd());
    if (start >= end) {
      return "";
    }
    return text.subSequence(start, end).toString();
  }

  public int getSelectionStart() {
    AccessibilityNodeInfo node = getFocusView();
    return node == null ? -1 : node.getTextSelectionStart();
  }

  public int getSelectionEnd() {
    AccessibilityNodeInfo node = getFocusView();
    return node == null ? -1 : node.getTextSelectionEnd();
  }

  public void setSelection(AccessibilityNodeInfo node, int index) {
    if (node == null) {
      return;
    }
    Bundle bundle = new Bundle();
    bundle.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, index);
    bundle.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, index);
    node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, bundle);
  }

  public boolean addFavorites(String text) {
    return false;
  }

  public List<String> getFavoritesList() {
    return new ArrayList<>();
  }

  public Object doFile(String path) {
    return doFile(path, null, null);
  }

  public Object doFile(String path, AccessibilityNodeInfo node) {
    return doFile(path, node, null);
  }

  public Object doFile(String path, AccessibilityNodeInfo node, String cmd) {
    return PluginRuntime.runFile(context, path, node, cmd, this);
  }

  public boolean doBooleanFile(String path, AccessibilityNodeInfo node) {
    Object result = doFile(path, node, null);
    return result instanceof Boolean && (Boolean) result;
  }

  public boolean doBooleanFile(String path, AccessibilityNodeInfo node, String cmd) {
    Object result = doFile(path, node, cmd);
    return result instanceof Boolean && (Boolean) result;
  }

  public boolean doGestureFile(int gestureId, AccessibilityNodeInfo node) {
    return false;
  }

  public int getGestureId() {
    return -1;
  }

  // ------------------------------------------------------------------
  // 4. Plugin utilities
  // ------------------------------------------------------------------

  public void showToast(String text) {
    if (text == null || text.isEmpty()) {
      return;
    }
    mainHandler.post(() -> Toast.makeText(context, text, Toast.LENGTH_SHORT).show());
  }

  public void sendMsg(String text) {
    showToast(text);
  }

  public void sendError(String title, Exception e) {
    showToast(title + ": " + (e == null ? "" : e.getMessage()));
  }

  /** Keys are namespaced by plugin name; Jieshuo's store is global and collides. */
  public Object getSharedData(String key) {
    return getSharedData(key, null);
  }

  public Object getSharedData(String key, Object def) {
    String namespaced = namespaced(key);
    if (!prefs.contains(namespaced)) {
      return def;
    }
    return prefs.getString(namespaced, def == null ? null : def.toString());
  }

  public boolean setSharedData(String key, Object value) {
    String namespaced = namespaced(key);
    if (value == null) {
      prefs.edit().remove(namespaced).apply();
      return true;
    }
    prefs.edit().putString(namespaced, value.toString()).apply();
    return true;
  }

  public String getLuaDir() {
    return host.pluginsRoot().getAbsolutePath();
  }

  public String getLuaDir(String name) {
    return new File(host.pluginsRoot(), name).getAbsolutePath();
  }

  public String getLuaExtDir() {
    return host.dataRoot().getAbsolutePath();
  }

  public String getLuaExtDir(String name) {
    return new File(host.dataRoot(), name).getAbsolutePath();
  }

  public String getLuaExtPath(String path) {
    return new File(host.dataRoot(), path).getAbsolutePath();
  }

  public String getLuaExtPath(String dir, String name) {
    return new File(new File(host.dataRoot(), dir), name).getAbsolutePath();
  }

  public String getLuaPath() {
    return getLuaDir();
  }

  public String getLuaPath(String path) {
    return new File(host.pluginsRoot(), path).getAbsolutePath();
  }

  public String getLuaPath(String dir, String name) {
    return new File(new File(host.pluginsRoot(), dir), name).getAbsolutePath();
  }

  public Object plugin(String name, AccessibilityNodeInfo node) {
    return plugin("", name, node);
  }

  public Object plugin(String dir, String name, AccessibilityNodeInfo node) {
    if (name == null || name.isEmpty()) {
      return null;
    }
    if (name.equalsIgnoreCase(currentPlugin)) {
      showToast(context.getString(R.string.plugin_cannot_call_itself, name));
      return null;
    }
    return PluginRuntime.runPlugin(context, name, node, this);
  }

  public boolean checkPluginPath(String name) {
    return host.pluginDir(name).isDirectory();
  }

  public Object cmd(String name) {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "the command language is not implemented in this build"));
  }

  public Object cmd(String dir, String name) {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "the command language is not implemented in this build"));
  }

  public boolean tool(String name) {
    return false;
  }

  public boolean tool(String dir, String name) {
    return false;
  }

  public LuaValue task(long delayMs, LuaFunction callback) {
    if (callback == null) {
      return LuaValue.NIL;
    }
    mainHandler.postDelayed(callback::call, Math.max(0, delayMs));
    return LuaValue.NIL;
  }

  public LuaValue task(LuaFunction worker) {
    return task(worker, null);
  }

  public LuaValue task(LuaFunction worker, LuaFunction callback) {
    if (worker == null) {
      return LuaValue.NIL;
    }
    mainHandler.post(
        () -> {
          try {
            worker.call();
          } catch (Throwable t) {
            sendMsg(context.getString(R.string.plugin_task_error, String.valueOf(t.getMessage())));
          }
          if (callback != null) {
            callback.call();
          }
        });
    return LuaValue.NIL;
  }

  public LuaValue task(LuaFunction worker, LuaFunction update, LuaFunction callback) {
    return task(worker, callback);
  }

  public LuaValue thread(LuaFunction worker) {
    return task(worker, null);
  }

  public LuaValue thread(LuaFunction worker, Object[] args) {
    return task(worker, null);
  }

  public LuaValue timer(LuaFunction worker, long period) {
    return timer(worker, period, period);
  }

  public LuaValue timer(LuaFunction worker, long delay, long period) {
    if (worker == null) {
      return LuaValue.NIL;
    }
    final boolean[] stopped = {false};
    final long interval = Math.max(50L, period);
    final Runnable[] holder = new Runnable[1];
    holder[0] =
        () -> {
          if (stopped[0]) {
            return;
          }
          try {
            worker.call();
          } catch (Throwable t) {
            sendMsg(context.getString(R.string.plugin_timer_error, String.valueOf(t.getMessage())));
            stopped[0] = true;
            return;
          }
          mainHandler.postDelayed(holder[0], interval);
        };
    mainHandler.postDelayed(holder[0], Math.max(0L, delay));
    LuaTable handle = new LuaTable();
    handle.set("stop", new org.luaj.vm2.lib.ZeroArgFunction() {
      @Override
      public LuaValue call() {
        stopped[0] = true;
        return LuaValue.NIL;
      }
    });
    handle.set("cancel", handle.get("stop"));
    return handle;
  }

  public LuaValue ticker(LuaFunction callback, long period) {
    return timer(callback, period, period);
  }

  public Handler getHandler() {
    return mainHandler;
  }

  public LuaDialog createDialog() {
    return new LuaDialog(context, mainHandler, "", null, null);
  }

  public LuaDialog createDialog(String title, String message) {
    return new LuaDialog(context, mainHandler, title, message, null);
  }

  public LuaDialog createDialog(String title, String[] items) {
    return new LuaDialog(context, mainHandler, title, null, items);
  }

  public LuaDialog createDialog(String title, List items) {
    String[] array = new String[items == null ? 0 : items.size()];
    for (int i = 0; i < array.length; i++) {
      array[i] = String.valueOf(items.get(i));
    }
    return new LuaDialog(context, mainHandler, title, null, array);
  }

  public String getAppName() {
    AccessibilityNodeInfo node = getFocusView();
    return getAppName(node);
  }

  public String getAppName(AccessibilityNodeInfo node) {
    if (node == null) {
      return "";
    }
    return getAppName(String.valueOf(node.getPackageName()));
  }

  public String getAppName(String packageName) {
    if (packageName == null || packageName.isEmpty()) {
      return "";
    }
    try {
      android.content.pm.PackageManager pm = context.getPackageManager();
      return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)));
    } catch (Exception e) {
      return packageName;
    }
  }

  public String getPackageName(AccessibilityNodeInfo node) {
    return node == null ? "" : String.valueOf(node.getPackageName());
  }

  public List<String> getAllAppList() {
    List<String> out = new ArrayList<>();
    android.content.pm.PackageManager pm = context.getPackageManager();
    for (android.content.pm.ApplicationInfo info :
        pm.getInstalledApplications(android.content.pm.PackageManager.GET_META_DATA)) {
      out.add(String.valueOf(pm.getApplicationLabel(info)));
    }
    return out;
  }

  public boolean startApp(String appName) {
    if (appName == null || appName.isEmpty()) {
      return false;
    }
    android.content.pm.PackageManager pm = context.getPackageManager();
    android.content.Intent intent = pm.getLaunchIntentForPackage(appName);
    if (intent == null) {
      for (android.content.pm.ApplicationInfo info :
          pm.getInstalledApplications(android.content.pm.PackageManager.GET_META_DATA)) {
        if (appName.contentEquals(pm.getApplicationLabel(info))) {
          intent = pm.getLaunchIntentForPackage(info.packageName);
          break;
        }
      }
    }
    if (intent == null) {
      return false;
    }
    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
    context.startActivity(intent);
    return true;
  }

  public void openUrl(String url) {
    if (url == null || url.isEmpty()) {
      return;
    }
    android.content.Intent intent =
        new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url));
    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
    context.startActivity(intent);
  }

  public String toPinyin(String text) {
    return "";
  }

  public int getWidth() {
    return host.displayWidth();
  }

  public int getHeight() {
    return host.displayHeight();
  }

  public int getDisplayWidth() {
    return host.displayWidth();
  }

  public int getDisplayHeight() {
    return host.displayHeight();
  }

  public boolean isLandscape() {
    return host.displayWidth() > host.displayHeight();
  }

  public boolean isEnabled() {
    return true;
  }

  public boolean isScreenOn() {
    PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
    return power != null && power.isInteractive();
  }

  public boolean sendKeyEvent(int keycode) {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "key events are not implemented in this build"));
  }

  public boolean sendKeyEvent(int keycode, int meta) {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "key events are not implemented in this build"));
  }

  public void sendKey(String text) {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "key events are not implemented in this build"));
  }

  public boolean commitText(String text) {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "IME text commit is not implemented in this build"));
  }

  public void startInput() {}

  public void startInput(AccessibilityNodeInfo node) {}

  public void startInputting() {}

  public void stopInputting() {}

  public void getScreenShot(ScreenCaptureListener listener) {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "screen capture is not implemented in this build"));
  }

  public void ocrScreen(OcrResult.OCRListener listener) {
    throw new UnsupportedOperationException(context.getString(R.string.plugin_not_implemented, "OCR is not implemented in this build"));
  }

  public void regEvent(String packageName, LuaFunction function) {
    eventHooks.put(packageName, function);
  }

  public LuaFunction getEventFunc(String packageName) {
    return eventHooks.get(packageName);
  }

  /** Call from the accessibility service on TYPE_WINDOW_CONTENT_CHANGED. */
  public void dispatchEventHook(String packageName) {
    final LuaFunction function = eventHooks.get(packageName);
    if (function == null) {
      return;
    }
    mainHandler.post(
        () -> {
          try {
            function.call();
          } catch (Throwable t) {
            sendMsg(context.getString(R.string.plugin_event_error, packageName, String.valueOf(t.getMessage())));
          }
        });
  }

  public boolean hasEventHook(String packageName) {
    return eventHooks.containsKey(packageName);
  }

  private String namespaced(String key) {
    String plugin = currentPlugin == null || currentPlugin.isEmpty() ? "shared" : currentPlugin;
    return plugin + "::" + (key == null ? "" : key);
  }

  private CharSequence clipboardText() {
    if (clipboard == null) {
      return null;
    }
    ClipData clip = clipboard.getPrimaryClip();
    if (clip == null || clip.getItemCount() == 0) {
      return null;
    }
    return clip.getItemAt(0).coerceToText(context);
  }

  private boolean hasAncestorContaining(AccessibilityNodeInfo node, String classNamePart) {
    AccessibilityNodeInfo current = node;
    while (current != null) {
      CharSequence className = current.getClassName();
      if (className != null && className.toString().contains(classNamePart)) {
        return true;
      }
      current = current.getParent();
    }
    return false;
  }

  private static void collectAll(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out) {
    if (node == null) {
      return;
    }
    out.add(node);
    for (int i = 0; i < node.getChildCount(); i++) {
      collectAll(node.getChild(i), out);
    }
  }

  private static void collectByText(
      AccessibilityNodeInfo node, String needle, List<AccessibilityNodeInfo> out) {
    if (node == null) {
      return;
    }
    CharSequence text = node.getText();
    CharSequence desc = node.getContentDescription();
    String haystack =
        (text == null ? "" : text.toString()) + " " + (desc == null ? "" : desc.toString());
    if (!needle.isEmpty() && haystack.contains(needle)) {
      out.add(node);
    }
    for (int i = 0; i < node.getChildCount(); i++) {
      collectByText(node.getChild(i), needle, out);
    }
  }

  private static void collectById(
      AccessibilityNodeInfo node, String viewId, List<AccessibilityNodeInfo> out) {
    if (node == null) {
      return;
    }
    if (viewId.equals(node.getViewIdResourceName())) {
      out.add(node);
    }
    for (int i = 0; i < node.getChildCount(); i++) {
      collectById(node.getChild(i), viewId, out);
    }
  }

  /** Interface, like Jieshuo's, so Lua can pass a proxy or a table of callbacks. */
  public interface ScreenCaptureListener {
    void onScreenCaptureDone(android.graphics.Bitmap bitmap);

    void onScreenCaptureError(String message);
  }

  public static final class OcrResult {
    public interface OCRListener {
      void onDone(Result result);

      void onError(String message);
    }

    public static final class Result {
      public String getString() {
        return "";
      }

      public String[] getStringList() {
        return new String[0];
      }
    }
  }

  /** Thin AlertDialog wrapper; callbacks receive (dialog, which). */
  public static final class LuaDialog {
    private final Context context;
    private final Handler handler;
    private final AlertDialog.Builder builder;
    private final String[] items;
    private String title;
    private String message;
    private String positiveText = "OK";
    private LuaFunction positiveAction;
    private String negativeText;
    private LuaFunction negativeAction;
    private String neutralText;
    private LuaFunction neutralAction;
    private AlertDialog shown;

    LuaDialog(
        Context context, Handler handler, String title, String message, String[] items) {
      this.context = context;
      this.handler = handler;
      this.title = title;
      this.message = message;
      this.items = items;
      this.builder = new AlertDialog.Builder(context);
    }

    public void setTitle(String title) {
      this.title = title;
    }

    public void setMessage(String message) {
      this.message = message;
    }

    public void setPositiveButton(String text, LuaFunction onClick) {
      this.positiveText = text;
      this.positiveAction = onClick;
    }

    public void setNegativeButton(String text, LuaFunction onClick) {
      this.negativeText = text;
      this.negativeAction = onClick;
    }

    public void setNeutralButton(String text, LuaFunction onClick) {
      this.neutralText = text;
      this.neutralAction = onClick;
    }

    public void show() {
      handler.post(
          () -> {
            builder.setTitle(title == null ? "" : title);
            if (items != null) {
              builder.setItems(items, null);
            } else {
              builder.setMessage(message == null ? "" : message);
            }
            if (positiveAction != null) {
              builder.setPositiveButton(positiveText, (d, which) -> positiveAction.call());
            }
            if (negativeAction != null) {
              builder.setNegativeButton(negativeText, (d, which) -> negativeAction.call());
            }
            if (neutralAction != null) {
              builder.setNeutralButton(neutralText, (d, which) -> neutralAction.call());
            }
            shown = builder.show();
          });
    }

    public void dismiss() {
      handler.post(
          () -> {
            if (shown != null) {
              shown.dismiss();
            }
          });
    }
  }
}
