/*
 * Copyright (C) 2026 The TalkBack fork authors
 * Licensed under the Apache License, Version 2.0.
 */

package com.google.android.accessibility.talkback.plugins;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import com.google.android.accessibility.talkback.R;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;
import org.luaj.vm2.lib.jse.JsePlatform;

/**
 * Loads and runs plugin Lua files.
 *
 * <p>One Lua state per plugin directory, cached, exactly like Jieshuo: globals "service" and
 * "this" point at the facade, "node" and "cmd" are set before each call and cleared afterwards,
 * and package.path includes the plugin directory so a plugin can require its own files.
 */
public final class PluginRuntime {

  private static final String TAG = "TalkBackPlugins";

  private static final Map<String, Globals> STATES = new HashMap<>();
  private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
  private static final Handler MAIN = new Handler(Looper.getMainLooper());

  private static JieshuoServiceFacade facade;
  private static TalkBackPluginHost host;
  private static Context appContext;

  private PluginRuntime() {}

  /** Must be called before any plugin runs; safe to call repeatedly. */
  public static synchronized void initialize(Context context) {
    if (facade != null) {
      return;
    }
    appContext = context.getApplicationContext();
    host = new TalkBackPluginHost(appContext);
    facade = new JieshuoServiceFacade(host, MAIN, appContext);
  }

  public static synchronized JieshuoServiceFacade facade() {
    return facade;
  }

  public static TalkBackPluginHost host() {
    return host;
  }

  private static long lastHookDispatchAt = 0L;

  /** Fires a plugin's registered hook for one package, throttled so a busy window cannot flood it. */
  public static void dispatchEventHook(String packageName) {
    final JieshuoServiceFacade current = facade;
    if (current == null || packageName == null || !current.hasEventHook(packageName)) {
      return;
    }
    long now = android.os.SystemClock.uptimeMillis();
    if (now - lastHookDispatchAt < 500L) {
      return;
    }
    lastHookDispatchAt = now;
    current.dispatchEventHook(packageName);
  }

  /** Drops the cached Lua state of one plugin, so the next run picks up an edit. */
  public static synchronized void clearState(String pluginName) {
    File dir = new File(new PluginManager(appContext).pluginsDir(), pluginName);
    STATES.remove(dir.getAbsolutePath());
  }

  /** Runs an installed plugin by name on a worker thread. Returns true when the run was issued. */
  public static boolean runPlugin(
      Context context, String name, AccessibilityNodeInfo node, JieshuoServiceFacade serviceFacade) {
    initialize(context);
    final PluginManager manager = new PluginManager(context);
    final PluginInfo info = manager.find(name);
    if (info == null) {
      report(appContext.getString(R.string.plugin_not_found, name));
      return false;
    }
    if (!info.enabled) {
      report(appContext.getString(R.string.plugin_is_disabled, info.name));
      return false;
    }
    final JieshuoServiceFacade facadeToUse = serviceFacade != null ? serviceFacade : facade;
    EXECUTOR.submit(() -> execute(info, info.mainLua, node, null, facadeToUse));
    return true;
  }

  /** Runs a Lua file synchronously on the calling thread. */
  public static Object runFile(
      Context context,
      String path,
      AccessibilityNodeInfo node,
      String cmd,
      JieshuoServiceFacade serviceFacade) {
    initialize(context);
    if (path == null || path.isEmpty()) {
      return null;
    }
    File file = new File(path);
    if (!file.isAbsolute()) {
      file = new File(new PluginManager(context).pluginsDir(), path);
    }
    if (!file.isFile()) {
      report(appContext.getString(R.string.plugin_script_not_found, path));
      return null;
    }
    String pluginName = file.getParentFile() == null ? "" : file.getParentFile().getName();
    PluginInfo info = new PluginInfo(pluginName, true, file);
    final JieshuoServiceFacade facadeToUse = serviceFacade != null ? serviceFacade : facade;
    return execute(info, file, node, cmd, facadeToUse);
  }

  private static Object execute(
      PluginInfo info,
      File file,
      AccessibilityNodeInfo node,
      String cmd,
      JieshuoServiceFacade serviceFacade) {
    Globals globals = globalsFor(info);
    String previousPlugin = serviceFacade.getCurrentPlugin();
    serviceFacade.setCurrentPlugin(info.name);
    try {
      globals.set("node", node == null ? LuaValue.NIL : CoerceJavaToLua.coerce(node));
      globals.set("cmd", cmd == null ? LuaValue.NIL : LuaValue.valueOf(cmd));
      String source = new String(
          java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8);
      LuaValue chunk = globals.load(source, "@" + file.getName());
      LuaValue result = chunk.call();
      return toJava(result);
    } catch (LuaError error) {
      report(appContext.getString(R.string.plugin_error, info.name, String.valueOf(error.getMessage())));
      Log.w(TAG, "plugin error", error);
      return null;
    } catch (IOException error) {
      report(appContext.getString(R.string.plugin_cannot_read, file.getName(), String.valueOf(error.getMessage())));
      return null;
    } finally {
      globals.set("node", LuaValue.NIL);
      globals.set("cmd", LuaValue.NIL);
      serviceFacade.setCurrentPlugin(previousPlugin);
    }
  }

  private static synchronized Globals globalsFor(PluginInfo info) {
    String key = info.mainLua.getParentFile().getAbsolutePath();
    Globals existing = STATES.get(key);
    if (existing != null) {
      return existing;
    }
    Globals globals = JsePlatform.standardGlobals();
    LuaTable serviceTable = PluginLuaApi.build(facade);
    globals.set("service", serviceTable);
    globals.set("this", serviceTable);
    globals.set("print", new OneArgFunction() {
      @Override
      public LuaValue call(LuaValue arg) {
        String text = arg.tojstring();
        Log.i(TAG, text);
        facade.speak(text);
        return LuaValue.NIL;
      }
    });
    LuaValue packageTable = globals.get("package");
    if (!packageTable.isnil()) {
      String dir = info.mainLua.getParentFile().getAbsolutePath();
      String existingPath = packageTable.get("path").optjstring("");
      String newPath =
          dir + "/?.lua;" + dir + "/lua/?.lua;" + dir + "/?/init.lua;" + existingPath;
      packageTable.set("path", LuaValue.valueOf(newPath));
    }
    STATES.put(key, globals);
    return globals;
  }

  private static Object toJava(LuaValue value) {
    if (value == null || value.isnil()) {
      return null;
    }
    if (value.isboolean()) {
      return value.toboolean();
    }
    if (value.isnumber()) {
      return value.todouble();
    }
    if (value.isstring()) {
      return value.tojstring();
    }
    return value;
  }

  private static void report(String message) {
    Log.w(TAG, message);
    final String text = message;
    MAIN.post(() -> {
      if (facade != null) {
        facade.sendMsg(text);
      }
    });
  }
}
