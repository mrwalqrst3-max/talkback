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

package com.google.android.accessibility.talkback.crash;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * TalkBack OV: writes an uncaught exception to a plain text file the user can send, because a
 * screen reader user has no other way to report a crash.
 *
 * <p>It records the exception and the device facts that matter for reading it: app version, build,
 * Android version, device model and the time. It never records what was on screen, and every step
 * is guarded, because a crash reporter that throws is worse than no crash reporter.
 */
public final class CrashReporter {

  private static final String TAG = "TalkBackCrash";

  private static volatile boolean installed;

  private CrashReporter() {}

  /** Installs the handler once, before anything else in the process runs. */
  public static void install(Context context) {
    if (installed || context == null) {
      return;
    }
    installed = true;
    final Context appContext = context.getApplicationContext();
    final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler(
        (thread, throwable) -> {
          try {
            write(appContext, thread, throwable);
          } catch (Throwable ignored) {
            // Never let the reporter change what happens to the crash itself.
          }
          if (previous != null) {
            previous.uncaughtException(thread, throwable);
          }
        });
  }

  private static void write(Context context, Thread thread, Throwable throwable) {
    String fileName = "crash-talkback-ov-" + stamp() + ".txt";
    String text = describe(context, thread, throwable);
    // Public Downloads first: that is where a file app can reach it.
    if (writeToDownloads(context, fileName, text)) {
      return;
    }
    // Then the app's own folder, which is still reachable through a file app on most devices.
    try {
      File dir = context.getExternalFilesDir(null);
      if (dir == null) {
        dir = context.getFilesDir();
      }
      try (FileOutputStream out = new FileOutputStream(new File(dir, fileName), false)) {
        out.write(text.getBytes(StandardCharsets.UTF_8));
      }
    } catch (Throwable e) {
      Log.w(TAG, "Could not write the crash file: " + e);
    }
  }

  private static boolean writeToDownloads(Context context, String fileName, String text) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
      return false;
    }
    try {
      ContentResolver resolver = context.getContentResolver();
      ContentValues values = new ContentValues();
      values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
      values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
      values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
      Uri target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
      if (target == null) {
        return false;
      }
      try (OutputStream out = resolver.openOutputStream(target)) {
        if (out == null) {
          return false;
        }
        out.write(text.getBytes(StandardCharsets.UTF_8));
      }
      return true;
    } catch (IOException | RuntimeException e) {
      Log.w(TAG, "Could not write the crash file to Downloads: " + e);
      return false;
    }
  }

  /** The report itself: device facts and the exception, and nothing about the screen. */
  private static String describe(Context context, Thread thread, Throwable throwable) {
    StringBuilder report = new StringBuilder();
    report.append("TalkBack OV crash report\n");
    report.append("time: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)
        .format(new Date())).append('\n');
    report.append("package: ").append(context.getPackageName()).append('\n');
    try {
      android.content.pm.PackageInfo info =
          context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
      report.append("version: ").append(info.versionName).append('\n');
      // TalkBack OV: getLongVersionCode needs API 28, and this is the crash reporter itself, so it
      // must not throw on the older phones we still support.
      long versionCode =
          Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? info.getLongVersionCode() : info.versionCode;
      report.append("version code: ").append(versionCode).append('\n');
    } catch (Throwable e) {
      report.append("version: unknown\n");
    }
    report.append("android: ").append(Build.VERSION.RELEASE)
        .append(" (sdk ").append(Build.VERSION.SDK_INT).append(")\n");
    report.append("device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
        .append('\n');
    report.append("thread: ").append(thread == null ? "?" : thread.getName()).append('\n');
    report.append("\n");
    StringWriter stack = new StringWriter();
    try (PrintWriter writer = new PrintWriter(stack)) {
      throwable.printStackTrace(writer);
    }
    report.append(stack);
    return report.toString();
  }

  private static String stamp() {
    return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
  }
}
