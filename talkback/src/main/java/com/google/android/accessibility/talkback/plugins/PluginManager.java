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

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Installs, lists, edits and removes Lua plugins.
 *
 * <p>A plugin is a directory under the app's private files directory containing main.lua. A .ppk
 * package is a plain zip whose root holds main.lua, exactly like the format used by Jieshuo.
 */
public final class PluginManager {

  private static final String ROOT_DIR = "plugins";
  private static final String MAIN_LUA = "main.lua";
  private static final String DISABLED_MARKER = ".disabled";

  private final Context context;

  public PluginManager(Context context) {
    this.context = context.getApplicationContext();
  }

  /** Root directory that holds one sub-directory per plugin. */
  public File pluginsDir() {
    File dir = new File(context.getFilesDir(), ROOT_DIR);
    if (!dir.exists()) {
      //noinspection ResultOfMethodCallIgnored
      dir.mkdirs();
    }
    return dir;
  }

  public File pluginDir(String name) {
    return new File(pluginsDir(), sanitize(name));
  }

  public File mainLua(String name) {
    return new File(pluginDir(name), MAIN_LUA);
  }

  /** Every installed plugin, sorted by name. A directory without main.lua is not a plugin. */
  public List<PluginInfo> list() {
    List<PluginInfo> result = new ArrayList<>();
    File[] children = pluginsDir().listFiles();
    if (children == null) {
      return result;
    }
    for (File child : children) {
      if (!child.isDirectory()) {
        continue;
      }
      File main = new File(child, MAIN_LUA);
      if (!main.isFile()) {
        continue;
      }
      result.add(new PluginInfo(child.getName(), !new File(child, DISABLED_MARKER).exists(), main));
    }
    Collections.sort(result, (left, right) -> left.name.compareToIgnoreCase(right.name));
    return result;
  }

  public PluginInfo find(String name) {
    for (PluginInfo info : list()) {
      if (info.name.equalsIgnoreCase(sanitize(name))) {
        return info;
      }
    }
    return null;
  }

  /** Unpacks a .ppk into its own directory. Fails when the package has no main.lua at its root. */
  public PluginInfo install(String rawName, InputStream zipStream) throws IOException {
    String name = sanitize(rawName);
    if (name.isEmpty()) {
      throw new IOException("empty plugin name");
    }
    File target = pluginDir(name);
    deleteRecursive(target);
    if (!target.mkdirs()) {
      throw new IOException("cannot create the plugin directory");
    }
    String targetPrefix = target.getCanonicalPath() + File.separator;
    boolean hasMain = false;
    ZipInputStream zip = new ZipInputStream(zipStream);
    try {
      ZipEntry entry;
      while ((entry = zip.getNextEntry()) != null) {
        if (entry.isDirectory()) {
          continue;
        }
        String entryName = entry.getName().replace('\\', '/');
        while (entryName.startsWith("./")) {
          entryName = entryName.substring(2);
        }
        if (entryName.startsWith("/")) {
          entryName = entryName.substring(1);
        }
        if (entryName.isEmpty()) {
          continue;
        }
        File out = new File(target, entryName);
        // Zip-slip guard: every entry must land inside the plugin directory.
        if (!out.getCanonicalPath().startsWith(targetPrefix)) {
          continue;
        }
        File parent = out.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
          continue;
        }
        try (OutputStream os = new FileOutputStream(out)) {
          copy(zip, os);
        }
        if (entryName.equals(MAIN_LUA)) {
          hasMain = true;
        }
      }
    } finally {
      zip.close();
    }
    if (!hasMain) {
      deleteRecursive(target);
      throw new IOException("the package has no main.lua at its root");
    }
    return new PluginInfo(name, true, mainLua(name));
  }

  /** Installs a package shipped inside the APK, used by the sample plugin. */
  public PluginInfo installBundledSample() throws IOException {
    try (InputStream in = context.getAssets().open("samples/hello-tts.ppk")) {
      return install("hello-tts", in);
    }
  }

  public void setEnabled(String name, boolean enabled) {
    File marker = new File(pluginDir(name), DISABLED_MARKER);
    if (enabled) {
      //noinspection ResultOfMethodCallIgnored
      marker.delete();
    } else {
      try {
        //noinspection ResultOfMethodCallIgnored
        marker.createNewFile();
      } catch (IOException e) {
        // Nothing useful to do; the plugin simply stays enabled.
      }
    }
  }

  public void delete(String name) {
    deleteRecursive(pluginDir(name));
  }

  public String readSource(String name) throws IOException {
    File file = mainLua(name);
    try (InputStream in = new FileInputStream(file)) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      copy(in, out);
      return out.toString(StandardCharsets.UTF_8.name());
    }
  }

  public void writeSource(String name, String source) throws IOException {
    File file = mainLua(name);
    File parent = file.getParentFile();
    if (parent != null && !parent.exists() && !parent.mkdirs()) {
      throw new IOException("cannot create the plugin directory");
    }
    try (OutputStream out = new FileOutputStream(file)) {
      out.write(source.getBytes(StandardCharsets.UTF_8));
    }
  }

  /** Packs a plugin directory back into a .ppk file. */
  public File export(String name) throws IOException {
    File dir = pluginDir(name);
    File out = new File(context.getCacheDir(), sanitize(name) + ".ppk");
    try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(out))) {
      addToZip(zip, dir, "");
    }
    return out;
  }

  private static void addToZip(ZipOutputStream zip, File dir, String prefix) throws IOException {
    File[] children = dir.listFiles();
    if (children == null) {
      return;
    }
    for (File child : children) {
      String entryName = prefix + child.getName();
      if (child.isDirectory()) {
        addToZip(zip, child, entryName + "/");
      } else {
        zip.putNextEntry(new ZipEntry(entryName));
        try (InputStream in = new FileInputStream(child)) {
          copy(in, zip);
        }
        zip.closeEntry();
      }
    }
  }

  private static void copy(InputStream in, OutputStream out) throws IOException {
    byte[] buffer = new byte[8192];
    int read;
    while ((read = in.read(buffer)) != -1) {
      out.write(buffer, 0, read);
    }
  }

  private static void deleteRecursive(File file) {
    if (!file.exists()) {
      return;
    }
    File[] children = file.listFiles();
    if (children != null) {
      for (File child : children) {
        deleteRecursive(child);
      }
    }
    //noinspection ResultOfMethodCallIgnored
    file.delete();
  }

  /** Keeps plugin directory names safe and predictable. */
  public static String sanitize(String rawName) {
    if (rawName == null) {
      return "";
    }
    String name = rawName.trim();
    int underscore = name.indexOf('_');
    if (underscore > 0) {
      name = name.substring(0, underscore);
    }
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < name.length(); i++) {
      char c = name.charAt(i);
      boolean ok =
          (c >= 'a' && c <= 'z')
              || (c >= 'A' && c <= 'Z')
              || (c >= '0' && c <= '9')
              || c == '-'
              || c == '.'
              || c == ' '
              || c == '_';
      out.append(ok ? c : '_');
    }
    String cleaned = out.toString().trim().replace(' ', '-');
    while (cleaned.startsWith(".")) {
      cleaned = cleaned.substring(1);
    }
    return cleaned;
  }
}
