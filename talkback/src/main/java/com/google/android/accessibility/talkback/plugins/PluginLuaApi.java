/*
 * Copyright (C) 2026 The TalkBack fork authors
 * Licensed under the Apache License, Version 2.0.
 */

package com.google.android.accessibility.talkback.plugins;

import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.lib.OneArgFunction;
import org.luaj.vm2.lib.TwoArgFunction;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.ZeroArgFunction;
import org.luaj.vm2.lib.jse.CoerceJavaToLua;

/**
 * The Lua view of the service facade.
 *
 * <p>Jieshuo hands scripts the live Java service object and relies on reflection. LuaJ's overload
 * resolution then has to guess which method a script meant, and a string where a node was expected
 * becomes a hard error. This class keeps the Java object for everything else, but wraps the calls
 * that take a node or an overloaded first argument in explicit Lua functions: a node argument that
 * arrives as a string or nil falls back to the focused node and is logged, and speak() picks the
 * string or the resource-id overload by argument type.
 */
final class PluginLuaApi {

  private static final String TAG = "TalkBackPlugins";

  private PluginLuaApi() {}

  static LuaTable build(final JieshuoServiceFacade facade) {
    final LuaValue javaObject = CoerceJavaToLua.coerce(facade);
    // The calls written here live in impl; api is the table scripts see, and its metatable binds
    // every call to the facade.
    final LuaTable impl = new LuaTable();
    final LuaTable api = new LuaTable();

    // Speech: keep the int overload, never speak a resource id as a number.
    impl.set("speak", new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        LuaValue first = args.arg(1);
        if (first.isnumber()) {
          facade.speak(first.toint());
        } else {
          facade.speak(first.optjstring(""));
        }
        return LuaValue.NIL;
      }
    });

    impl.set("getText", nodeCall(facade, "getText", (f, node) -> f.getText(node)));
    impl.set("getNodeInfoText", nodeCall(facade, "getNodeInfoText", (f, node) -> f.getNodeInfoText(node)));
    impl.set("getRawNodeInfoText",
        nodeCall(facade, "getRawNodeInfoText", (f, node) -> f.getRawNodeInfoText(node)));
    impl.set("getNodeInfoLabel",
        nodeCall(facade, "getNodeInfoLabel", (f, node) -> f.getNodeInfoLabel(node)));
    impl.set("getRootNode", nodeCall(facade, "getRootNode", (f, node) -> f.getRootNode(node)));
    impl.set("getRootInActiveWindow",
        nodeCall(facade, "getRootInActiveWindow", (f, node) -> f.getRootInActiveWindow(node)));
    impl.set("click", nodeCall(facade, "click", (f, node) -> f.click(node)));
    impl.set("toClick", nodeCall(facade, "toClick", (f, node) -> f.toClick(node)));
    impl.set("longClick", nodeCall(facade, "longClick", (f, node) -> f.longClick(node)));
    impl.set("toLongClick", nodeCall(facade, "toLongClick", (f, node) -> f.toLongClick(node)));
    impl.set("accessibilityFocus",
        nodeCall(facade, "accessibilityFocus", (f, node) -> f.accessibilityFocus(node)));
    impl.set("setAccessibilityFocus",
        nodeCall(facade, "setAccessibilityFocus", (f, node) -> f.setAccessibilityFocus(node)));
    impl.set("clearAccessibilityFocus",
        nodeCall(facade, "clearAccessibilityFocus", (f, node) -> f.clearAccessibilityFocus(node)));
    impl.set("scrollForward",
        nodeCall(facade, "scrollForward", (f, node) -> f.scrollForward(node)));
    impl.set("scrollBackward",
        nodeCall(facade, "scrollBackward", (f, node) -> f.scrollBackward(node)));
    impl.set("isAccessibilityFocusable",
        nodeCall(facade, "isAccessibilityFocusable", (f, node) -> f.isAccessibilityFocusable(node)));
    impl.set("isEditable", nodeCall(facade, "isEditable", (f, node) -> f.isEditable(node)));
    impl.set("isEditView", nodeCall(facade, "isEditView", (f, node) -> f.isEditView(node)));
    impl.set("getAppName", nodeCall(facade, "getAppName", (f, node) -> f.getAppName(node)));
    impl.set("getPackageName",
        nodeCall(facade, "getPackageName", (f, node) -> f.getPackageName(node)));
    impl.set("getSelectionText",
        nodeCall(facade, "getSelectionText", (f, node) -> f.getSelectionText()));

    impl.set("setText", new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        AccessibilityNodeInfo node = asNode(args.arg(1), "setText", facade);
        String text;
        if (node != null && !args.arg(2).isnil()) {
          text = args.arg(2).optjstring("");
        } else {
          text = args.arg(1).optjstring("");
          node = facade.getFocusView();
        }
        return LuaValue.valueOf(facade.setText(node, text));
      }
    });

    impl.set("insert", new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        AccessibilityNodeInfo node = asNode(args.arg(1), "insert", facade);
        String text = args.arg(2).isnil() ? args.arg(1).optjstring("") : args.arg(2).optjstring("");
        return LuaValue.valueOf(facade.insert(node, text));
      }
    });

    impl.set("paste", new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        LuaValue first = args.arg(1);
        if (first.isnil()) {
          return LuaValue.valueOf(facade.paste());
        }
        AccessibilityNodeInfo node = asNode(first, "paste", facade);
        if (node != null) {
          return LuaValue.valueOf(facade.paste(node));
        }
        return LuaValue.valueOf(facade.paste(first.tojstring()));
      }
    });

    impl.set("clear", new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        AccessibilityNodeInfo node = asNode(args.arg(1), "clear", facade);
        return LuaValue.valueOf(facade.clear(node));
      }
    });

    impl.set("press", new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        AccessibilityNodeInfo node = asNode(args.arg(1), "press", facade);
        if (node != null) {
          return LuaValue.valueOf(facade.press(node, args.arg(2).optint(600)));
        }
        return LuaValue.valueOf(
            facade.press(args.arg(1).optint(0), args.arg(2).optint(0), args.arg(3).optint(600)));
      }
    });

    impl.set("plugin", new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        String name = args.arg(1).optjstring("");
        AccessibilityNodeInfo node = asNode(args.arg(2), "plugin", facade);
        Object result = facade.plugin(name, node);
        return result == null ? LuaValue.NIL : CoerceJavaToLua.coerce(result);
      }
    });

    impl.set("doFile", new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        String path = args.arg(1).optjstring("");
        AccessibilityNodeInfo node = asNode(args.arg(2), "doFile", facade);
        Object result = facade.doFile(path, node);
        return result == null ? LuaValue.NIL : CoerceJavaToLua.coerce(result);
      }
    });

    impl.set("findFocusView", new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        AccessibilityNodeInfo node = facade.findFocusView();
        if (node == null) {
          node = asNode(args.arg(1), "findFocusView", facade);
        }
        return node == null ? LuaValue.NIL : CoerceJavaToLua.coerce(node);
      }
    });

    impl.set("postExecute", new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        long delay = (long) args.arg(1).optdouble(0);
        String action = args.arg(2).optjstring("");
        AccessibilityNodeInfo node = asNode(args.arg(3), "postExecute", facade);
        facade.postExecute(delay, action, node);
        return LuaValue.NIL;
      }
    });

    impl.set("execute", new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        String action = args.arg(1).optjstring("");
        AccessibilityNodeInfo node = asNode(args.arg(2), "execute", facade);
        return LuaValue.valueOf(facade.execute(action, node));
      }
    });

    impl.set("getFocusView", new ZeroArgFunction() {
      @Override
      public LuaValue call() {
        AccessibilityNodeInfo node = facade.getFocusView();
        return node == null ? LuaValue.NIL : CoerceJavaToLua.coerce(node);
      }
    });

    impl.set("getAllTextList", new ZeroArgFunction() {
      @Override
      public LuaValue call() {
        LuaTable list = new LuaTable();
        int index = 1;
        for (Object item : facade.getAllTextList()) {
          list.set(index++, CoerceJavaToLua.coerce(item));
        }
        return list;
      }
    });

    impl.set("findAccessibilityNodeInfoByText", new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        String text = args.arg(1).optjstring("");
        if (args.narg() >= 2 && args.arg(2).isnumber()) {
          AccessibilityNodeInfo node = facade.findAccessibilityNodeInfoByText(text, args.arg(2).toint());
          return node == null ? LuaValue.NIL : CoerceJavaToLua.coerce(node);
        }
        LuaTable list = new LuaTable();
        int index = 1;
        for (Object item : facade.findAccessibilityNodeInfoByText(text)) {
          list.set(index++, CoerceJavaToLua.coerce(item));
        }
        return list;
      }
    });

    // The table handed to scripts carries no keys of its own: every lookup returns a function
    // bound to the facade. That is what makes both call styles work, service.method(...) and
    // service:method(...), for the wrapped calls above and for every remaining facade method.
    LuaTable metatable = new LuaTable();
    metatable.set("__index", new TwoArgFunction() {
      @Override
      public LuaValue call(LuaValue table, LuaValue key) {
        LuaValue wrapped = impl.get(key);
        if (!wrapped.isnil()) {
          return bindWrapped(wrapped, api, javaObject);
        }
        LuaValue raw = javaObject.get(key);
        if (raw.isfunction()) {
          return bindJava(raw, api, javaObject);
        }
        return raw;
      }
    });
    api.setmetatable(metatable);
    return api;
  }

  /** Wraps a call written here so that an optional leading self argument is dropped. */
  private static LuaValue bindWrapped(
      final LuaValue function, final LuaValue api, final LuaValue javaObject) {
    return new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        return function.invoke(dropSelf(args, api, javaObject));
      }
    };
  }

  /** Wraps a facade method so that the facade is always the instance it is called on. */
  private static LuaValue bindJava(
      final LuaValue method, final LuaValue api, final LuaValue javaObject) {
    return new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        Varargs trimmed = dropSelf(args, api, javaObject);
        LuaValue[] all = new LuaValue[trimmed.narg() + 1];
        all[0] = javaObject;
        for (int i = 0; i < trimmed.narg(); i++) {
          all[i + 1] = trimmed.arg(i + 1);
        }
        return method.invoke(LuaValue.varargsOf(all));
      }
    };
  }

  /** Drops a leading self argument, which is the service table or the facade itself. */
  private static Varargs dropSelf(Varargs args, LuaValue api, LuaValue javaObject) {
    LuaValue first = args.arg(1);
    if (first == api) {
      return args.subargs(2);
    }
    if (first.isuserdata() && first.touserdata() instanceof JieshuoServiceFacade) {
      return args.subargs(2);
    }
    return args;
  }

  private interface NodeCall {
    Object apply(JieshuoServiceFacade facade, AccessibilityNodeInfo node);
  }

  private static VarArgFunction nodeCall(
      final JieshuoServiceFacade facade, final String name, final NodeCall call) {
    return new VarArgFunction() {
      @Override
      public Varargs invoke(Varargs args) {
        AccessibilityNodeInfo node = asNode(args.arg(1), name, facade);
        Object result = call.apply(facade, node);
        if (result == null) {
          return LuaValue.NIL;
        }
        return CoerceJavaToLua.coerce(result);
      }
    };
  }

  /**
   * Accepts a real node, and quietly corrects a string, number or nil to the focused node, which
   * is what scripts written for Jieshuo expect when they pass nothing.
   */
  private static AccessibilityNodeInfo asNode(
      LuaValue value, String callName, JieshuoServiceFacade facade) {
    if (value != null && !value.isnil()) {
      Object raw = value.touserdata();
      if (raw instanceof AccessibilityNodeInfo) {
        return (AccessibilityNodeInfo) raw;
      }
      Log.w(
          TAG,
          "plugin called "
              + callName
              + " with a "
              + value.typename()
              + " where a node was expected; using the focused node");
    }
    return facade.getFocusView();
  }
}
