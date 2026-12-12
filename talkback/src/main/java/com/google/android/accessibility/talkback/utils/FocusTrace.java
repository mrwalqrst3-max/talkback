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
import android.content.Intent;
import android.net.Uri;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import androidx.core.content.FileProvider;
import com.google.android.accessibility.talkback.BuildConfig;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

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
  private static final long MAX_BYTES = 512 * 1024;

  private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

  private static volatile boolean enabled;
  private static File traceFile;
  private static final Map<Integer, Integer> nodeNumbers = new HashMap<>();
  private static int nextNodeNumber = 1;
  private static int lastNodeNumber = 0;
  private static String caller = "none";
  private static String action = "none";

  private FocusTrace() {}

  /** Turns tracing on or off and points it at the app's own files directory. */
  public static void setEnabled(Context context, boolean on) {
    if (on && context != null) {
      File dir = context.getExternalFilesDir(null);
      if (dir == null) {
        dir = context.getFilesDir();
      }
      traceFile = new File(dir, FILE_NAME);
      nodeNumbers.clear();
      nextNodeNumber = 1;
      lastNodeNumber = 0;
      append("trace", "start", "version=" + BuildConfig.VERSION_NAME);
    }
    enabled = on;
  }

  public static boolean isEnabled() {
    return enabled;
  }

  /** The file the user shares, or null when tracing has not been started. */
  public static File file() {
    return traceFile;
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
    AccessibilityWindowInfo window = event.getWindow();
    String windowType = windowType(window == null ? -1 : window.getType());
    String pkg = event.getPackageName() == null ? "?" : event.getPackageName().toString();
    StringBuilder line = new StringBuilder();
    line.append("event=").append(type == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED
        ? "focused" : "cleared");
    line.append(" window=").append(windowType);
    line.append(" pkg=").append(pkg);
    AccessibilityNodeInfo source = event.getSource();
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

  /** Builds the share intent for the trace file, or null when there is nothing to share. */
  public static Intent shareIntent(Context context) {
    if (context == null || traceFile == null || !traceFile.exists()) {
      return null;
    }
    Uri uri =
        FileProvider.getUriForFile(
            context, context.getPackageName() + ".providers.FileProvider", traceFile);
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
    try {
      if (traceFile.length() > MAX_BYTES) {
        // Start again rather than grow; the newest typing is what matters.
        try (FileOutputStream reset = new FileOutputStream(traceFile, false)) {
          reset.write("trace restarted\n".getBytes(StandardCharsets.UTF_8));
        }
      }
      try (FileOutputStream out = new FileOutputStream(traceFile, true)) {
        out.write(line.toString().getBytes(StandardCharsets.UTF_8));
      }
    } catch (IOException e) {
      // A trace that cannot be written must never break the screen reader.
      enabled = false;
    }
  }
}
