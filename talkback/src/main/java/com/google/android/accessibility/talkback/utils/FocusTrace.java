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

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import androidx.core.content.FileProvider;
import com.google.android.accessibility.talkback.BuildConfig;
import com.google.android.accessibility.talkback.R;
import com.google.android.accessibility.utils.SharedPreferencesUtils;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * TalkBack OV: an opt-in trace of what moves accessibility focus, written for diagnosing a focus
 * problem on a real device.
 *
 * <p>It records structure only: time, event type, window type, package, node class, a per-run
 * number for the node and for the previous node, whether the node is editable, which of our own
 * code last acted, and what it did. It never records node text, content descriptions, typed
 * characters, clipboard content or key labels, because a trace of a focus jump can otherwise carry
 * chat messages, field contents or a password into a file that leaves the device.
 */
public final class FocusTrace {

  /** Name of the trace file, in the app's own external files directory. */
  public static final String FILE_NAME = "focus-trace.txt";

  /** Above this the file is started again, so a minute of typing cannot grow without limit. */
  private static final long MAX_BYTES = 2 * 1024 * 1024;

  private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

  private static volatile boolean enabled;
  private static File traceFile;
  private static final Map<Integer, Integer> nodeNumbers = new HashMap<>();
  private static int nextNodeNumber = 1;
  private static int lastNodeNumber = 0;
  private static String caller = "none";
  /** Set when a focus event lands in a keyboard window, so the tree can be dumped next. */
  private static boolean imeFocusPending;
  private static long lastTreeDumpAt;
  private static String lastTreeSignature = "";
  /** Caps: a keyboard is one window, but a custom one can hold many nodes. */
  private static final int TREE_MAX_NODES = 120;
  private static final int TREE_MAX_DEPTH = 6;
  private static final long TREE_MIN_INTERVAL_MS = 1500;
  private static String action = "none";
  /** The name of this recording, carrying the build and the session start. */
  private static String sessionName;
  /** What the last save produced, so share hands over that exact file. */
  private static @Nullable Uri lastExportedUri;
  private static @Nullable File lastExportedFile;

  private FocusTrace() {}

  /**
   * Names the build and the settings this trace came from. Without it a trace file cannot be tied
   * to a build, which has already sent us reading the wrong code twice.
   */
  private static String header(Context context) {
    return "build="
        + BuildConfig.BUILD_NUMBER
        + " version="
        + versionName(context)
        + " mode="
        + (TraceOnlyMode.isOn(context) ? "passive" : "active")
        + " containment="
        + switchState(
            context,
            R.string.pref_keyboard_focus_containment_key,
            R.bool.pref_keyboard_focus_containment_default)
        + " intercept="
        + switchState(
            context, R.string.pref_keyboard_swipe_intercept_key, R.bool.pref_keyboard_swipe_intercept_default)
        + " android="
        + Build.VERSION.SDK_INT
        + " device="
        + Build.MODEL;
  }

  /** The version string of the installed app, which carries the build's timestamp. */
  private static String versionName(Context context) {
    try {
      String name =
          context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
      return name == null ? "?" : name;
    } catch (Exception e) {
      return "?";
    }
  }

  /** Whether one of our developer switches is on. */
  private static String switchState(Context context, int keyRes, int defaultRes) {
    boolean on =
        SharedPreferencesUtils.getBooleanPref(
            SharedPreferencesUtils.getSharedPreferences(context),
            context.getResources(),
            keyRes,
            defaultRes);
    return on ? "on" : "off";
  }

  /** Turns tracing on or off and points it at the app's own files directory. */
  public static void setEnabled(Context context, boolean on) {
    if (on && context != null) {
      File dir = context.getExternalFilesDir(null);
      if (dir == null) {
        dir = context.getFilesDir();
      }
      // Every session gets its own file, named with the build and the time it started. A fixed name
      // meant the old recording stayed in Downloads and the share handed that one over, which cost
      // us two rounds of arguing about which build a file came from.
      sessionName =
          "focus-trace-build"
              + BuildConfig.BUILD_NUMBER
              + "-"
              + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date())
              + ".txt";
      traceFile = new File(dir, sessionName);
      lastExportedUri = null;
      lastExportedFile = null;
      nodeNumbers.clear();
      nextNodeNumber = 1;
      lastNodeNumber = 0;
      append("trace", "start", "tracing on");
      append("header", header(context), null);
    }
    enabled = on;
  }

  public static boolean isEnabled() {
    return enabled;
  }

  /** The file the user shares, or null when tracing has not been started. */
  public static @Nullable File file() {
    return traceFile;
  }

  /**
   * The trace file, looked up on disk when tracing is off. A trace recorded in an earlier session,
   * or before the app restarted, is still there and still worth exporting.
   */
  private static @Nullable File resolveFile(Context context) {
    if (traceFile != null && traceFile.exists()) {
      return traceFile;
    }
    if (context == null) {
      return null;
    }
    File external = context.getExternalFilesDir(null);
    File newest = newestTraceFile(external);
    if (newest != null) {
      return newest;
    }
    File internal = context.getFilesDir();
    return newestTraceFile(internal);
  }

  /** The most recent trace file in a directory, whatever it is called. */
  private static @Nullable File newestTraceFile(@Nullable File dir) {
    if (dir == null || !dir.isDirectory()) {
      return null;
    }
    File[] files = dir.listFiles((d, name) -> name.startsWith("focus-trace") && name.endsWith(".txt"));
    if (files == null || files.length == 0) {
      return null;
    }
    File newest = null;
    for (File file : files) {
      if (newest == null || file.lastModified() > newest.lastModified()) {
        newest = file;
      }
    }
    return newest;
  }

  /** The name this recording is saved under, with the build and the session start in it. */
  private static String exportName(@Nullable File source) {
    if (sessionName != null) {
      return sessionName;
    }
    if (source != null && source.getName().startsWith("focus-trace")) {
      return source.getName();
    }
    return "focus-trace-build"
        + BuildConfig.BUILD_NUMBER
        + "-"
        + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date())
        + ".txt";
  }

  /** Records which of our own code is about to act, and what it means to do. */
  public static void setCaller(String tag, String what) {
    if (!enabled) {
      return;
    }
    caller = tag;
    action = what;
  }

  /**
   * Records one accessibility focus event. Structural fields only; the node's text and content
   * description are never read.
   */
  public static void logEvent(AccessibilityEvent event) {
    if (!enabled || event == null) {
      return;
    }
    int type = event.getEventType();
    if (type != AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED
        && type != AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED) {
      return;
    }
    AccessibilityNodeInfo source = event.getSource();
    AccessibilityWindowInfo window = source == null ? null : source.getWindow();
    String windowType = windowType(window == null ? -1 : window.getType());
    String pkg = event.getPackageName() == null ? "?" : event.getPackageName().toString();
    StringBuilder line = new StringBuilder();
    line.append("event=").append(type == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED
        ? "focused" : "cleared");
    line.append(" window=").append(windowType);
    line.append(" wid=").append(window == null ? -1 : window.getId());
    line.append(" pkg=").append(pkg);
    if (source != null) {
      CharSequence className = source.getClassName();
      line.append(" class=").append(className == null ? "?" : className.toString());
      line.append(" node=").append(numberFor(source));
      line.append(" editable=").append(source.isEditable());
    } else {
      line.append(" class=? node=0 editable=?");
    }
    line.append(" prev=").append(lastNodeNumber);
    line.append(" caller=").append(caller);
    line.append(" action=").append(action);
    append("focus", line.toString(), null);
    if ("IME".contentEquals(windowType)) {
      imeFocusPending = true;
    }
  }

  /** Records a focus action our own code took, with no node content. */
  public static void logAction(String tag, String what, AccessibilityNodeInfo node) {
    if (!enabled) {
      return;
    }
    StringBuilder line = new StringBuilder();
    line.append("window=").append(node == null ? "?" : windowTypeOf(node));
    line.append(" node=").append(node == null ? 0 : numberFor(node));
    line.append(" prev=").append(lastNodeNumber);
    line.append(" caller=").append(tag);
    line.append(" action=").append(what);
    append("action", line.toString(), null);
  }

  /** Records a note that has no node at all, such as a guard declining to move focus. */
  public static void logNote(String tag, String what) {
    if (!enabled) {
      return;
    }
    append("note", "caller=" + tag + " action=" + what, null);
  }

  /**
   * Copies the trace into the public Downloads folder under its own name, so it can be found from
   * any file app or messaging app without the share sheet.
   *
   * @return where it was written, for the user to read, or null when there was nothing to write or
   *     the write failed
   */
  public static @Nullable String exportToDownloads(Context context) {
    if (context == null) {
      return null;
    }
    File source = resolveFile(context);
    if (source == null || source.length() == 0) {
      // Nothing was recorded, but he asked to save: write a file that says so, with the build and
      // the switches in it, instead of silently doing nothing. A file that names its build and
      // says the session was empty is worth more than a missing file and a toast.
      File dir = context.getExternalFilesDir(null);
      if (dir == null) {
        dir = context.getFilesDir();
      }
      if (dir == null) {
        return null;
      }
      source = new File(dir, exportName(null));
      try (OutputStream out = new FileOutputStream(source, false)) {
        String line =
            "trace start "
                + new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date())
                + " empty session: nothing was recorded before saving\n"
                + "header "
                + header(context)
                + "\n";
        out.write(line.getBytes(StandardCharsets.UTF_8));
      } catch (IOException | RuntimeException e) {
        return null;
      }
    }
    String name = exportName(source);
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ContentResolver resolver = context.getContentResolver();
        Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        Uri target = resolver.insert(collection, values);
        if (target == null) {
          return null;
        }
        try (InputStream in = new FileInputStream(source);
            OutputStream out = resolver.openOutputStream(target)) {
          if (out == null) {
            return null;
          }
          copy(in, out);
        }
        lastExportedUri = target;
        lastExportedFile = null;
        return "Downloads/" + name;
      }
      // Android 8 and 9: the public Downloads folder directly.
      File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
      if (downloads == null) {
        return null;
      }
      if (!downloads.exists() && !downloads.mkdirs()) {
        return null;
      }
      File target = new File(downloads, name);
      try (InputStream in = new FileInputStream(source);
          OutputStream out = new FileOutputStream(target, false)) {
        copy(in, out);
      }
      lastExportedFile = target;
      lastExportedUri = null;
      return target.getAbsolutePath();
    } catch (IOException | RuntimeException e) {
      // Export is a convenience; a failure must never break the screen reader.
      return null;
    }
  }

  private static void copy(InputStream in, OutputStream out) throws IOException {
    byte[] buffer = new byte[8 * 1024];
    int read;
    while ((read = in.read(buffer)) > 0) {
      out.write(buffer, 0, read);
    }
  }

  /** Builds the share intent for the trace file, or null when there is nothing to share. */
  public static Intent shareIntent(Context context) {
    if (context == null) {
      return null;
    }
    // The file this session saved, not the newest one by name: a fixed name is what made the share
    // hand over an old recording twice.
    Uri uri = lastExportedUri;
    if (uri == null && lastExportedFile != null && lastExportedFile.exists()) {
      uri =
          FileProvider.getUriForFile(
              context, context.getPackageName() + ".providers.FileProvider", lastExportedFile);
    }
    if (uri == null) {
      // Nothing saved yet: save now, so the share always carries this session's recording.
      exportToDownloads(context);
      uri = lastExportedUri;
      if (uri == null && lastExportedFile != null && lastExportedFile.exists()) {
        uri =
            FileProvider.getUriForFile(
                context, context.getPackageName() + ".providers.FileProvider", lastExportedFile);
      }
    }
    if (uri == null) {
      File source = resolveFile(context);
      if (source == null) {
        return null;
      }
      uri =
          FileProvider.getUriForFile(
              context, context.getPackageName() + ".providers.FileProvider", source);
    }
    Intent intent = new Intent(Intent.ACTION_SEND);
    intent.setType("text/plain");
    intent.putExtra(Intent.EXTRA_STREAM, uri);
    intent.putExtra(Intent.EXTRA_SUBJECT, "TalkBack OV focus trace");
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
    return intent;
  }

  private static synchronized int numberFor(AccessibilityNodeInfo node) {
    int key = System.identityHashCode(node);
    Integer known = nodeNumbers.get(key);
    int number;
    if (known != null) {
      number = known;
    } else {
      number = nextNodeNumber++;
      nodeNumbers.put(key, number);
    }
    lastNodeNumber = number;
    return number;
  }

  private static String windowTypeOf(AccessibilityNodeInfo node) {
    AccessibilityWindowInfo window = node.getWindow();
    return windowType(window == null ? -1 : window.getType());
  }

  private static String windowType(int type) {
    switch (type) {
      case AccessibilityWindowInfo.TYPE_INPUT_METHOD:
        return "IME";
      case AccessibilityWindowInfo.TYPE_APPLICATION:
        return "app";
      case AccessibilityWindowInfo.TYPE_SYSTEM:
        return "system";
      case AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY:
        return "overlay";
      default:
        return "other";
    }
  }

  /** Whether a keyboard tree dump is due: tracing on, and focus just landed in a keyboard. */
  public static boolean shouldDumpKeyboard() {
    return enabled && imeFocusPending;
  }

  /**
   * Writes the keyboard window's node tree, structure only: depth, class, view id, clickable,
   * focusable, accessibility focusable, bounds and child count, for the first nodes up to a cap,
   * then the focused node's chain of parents.
   *
   * <p>It says nothing about text, content descriptions or key labels: what matters is whether the
   * keys exist as separate nodes at all, and which of their flags are set.
   */
  public static synchronized void dumpKeyboardTree(@Nullable AccessibilityService service) {
    imeFocusPending = false;
    if (!enabled || service == null) {
      return;
    }
    long now = SystemClock.uptimeMillis();
    if (now - lastTreeDumpAt < TREE_MIN_INTERVAL_MS) {
      return;
    }
    AccessibilityWindowInfo keyboard = null;
    for (AccessibilityWindowInfo window : service.getWindows()) {
      if (window != null && window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
        keyboard = window;
        break;
      }
    }
    if (keyboard == null) {
      return;
    }
    AccessibilityNodeInfo root = keyboard.getRoot();
    if (root == null) {
      return;
    }
    List<String> lines = new ArrayList<>();
    Deque<Object[]> queue = new ArrayDeque<>();
    queue.add(new Object[] {root, 0});
    int written = 0;
    while (!queue.isEmpty() && written < TREE_MAX_NODES) {
      Object[] item = queue.removeFirst();
      AccessibilityNodeInfo node = (AccessibilityNodeInfo) item[0];
      int depth = (Integer) item[1];
      lines.add(describe(node, depth));
      written++;
      if (depth >= TREE_MAX_DEPTH) {
        continue;
      }
      for (int i = 0; i < node.getChildCount(); i++) {
        AccessibilityNodeInfo child = node.getChild(i);
        if (child != null) {
          queue.add(new Object[] {child, depth + 1});
        }
      }
    }
    // The focused node and the parents it sits in, which is what TalkBack actually focuses.
    AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
    if (focused != null) {
      lines.add("focused-chain:");
      AccessibilityNodeInfo walk = focused;
      int depth = 0;
      while (walk != null && depth < TREE_MAX_DEPTH) {
        lines.add("  up" + depth + " " + describe(walk, 0));
        walk = walk.getParent();
        depth++;
      }
    }
    String signature = Integer.toHexString(lines.toString().hashCode());
    if (signature.equals(lastTreeSignature)) {
      // The same keyboard, unchanged: no need to write it again.
      return;
    }
    lastTreeSignature = signature;
    lastTreeDumpAt = now;
    lines.add(0, "ime nodes=" + written + " pkg=" + (root.getPackageName() == null
        ? "?" : root.getPackageName().toString()) + " sig=" + signature);
    appendLines("tree", lines);
  }

  /** One structural line for a node: no text, no content description. */
  private static String describe(AccessibilityNodeInfo node, int depth) {
    Rect bounds = new Rect();
    node.getBoundsInScreen(bounds);
    CharSequence className = node.getClassName();
    CharSequence viewId = node.getViewIdResourceName();
    StringBuilder line = new StringBuilder();
    line.append("  d=").append(depth);
    line.append(" ").append(className == null ? "?" : className.toString());
    line.append(" id=").append(viewId == null ? "-" : viewId.toString());
    line.append(" click=").append(node.isClickable());
    line.append(" focus=").append(node.isFocusable());
    line.append(" a11yfocus=").append(node.isAccessibilityFocused());
    line.append(" children=").append(node.getChildCount());
    line.append(" bounds=")
        .append(bounds.left).append(',')
        .append(bounds.top).append(',')
        .append(bounds.right).append(',')
        .append(bounds.bottom);
    return line.toString();
  }

  /** Writes several lines in one go, so a tree dump does not open the file per node. */
  private static synchronized void appendLines(String kind, List<String> lines) {
    if (traceFile == null || lines.isEmpty()) {
      return;
    }
    StringBuilder block = new StringBuilder();
    for (String line : lines) {
      block.append(TIME.format(new Date())).append(' ').append(kind).append(' ').append(line)
          .append('\n');
    }
    write(block.toString());
  }

  private static synchronized void append(String kind, String detail, String extra) {
    if (traceFile == null) {
      return;
    }
    StringBuilder line = new StringBuilder();
    line.append(TIME.format(new Date())).append(' ').append(kind).append(' ').append(detail);
    if (extra != null) {
      line.append(' ').append(extra);
    }
    line.append('\n');
    write(line.toString());
  }

  /** One place that touches the file, so every write shares the same cap and failure handling. */
  private static synchronized void write(String text) {
    if (traceFile == null) {
      return;
    }
    try {
      if (traceFile.length() > MAX_BYTES) {
        // Start again rather than grow; the newest typing is what matters.
        try (FileOutputStream reset = new FileOutputStream(traceFile, false)) {
          reset.write("trace restarted\n".getBytes(StandardCharsets.UTF_8));
        }
      }
      try (FileOutputStream out = new FileOutputStream(traceFile, true)) {
        out.write(text.getBytes(StandardCharsets.UTF_8));
      }
    } catch (IOException e) {
      // A trace that cannot be written must never break the screen reader.
      enabled = false;
    }
  }
}
