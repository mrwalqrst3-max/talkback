/*
 * Copyright (C) 2026 The TalkBack fork authors
 * Licensed under the Apache License, Version 2.0.
 */

package com.google.android.accessibility.talkback.plugins;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.accessibility.talkback.R;
import java.io.IOException;

/** Plain text editor for a plugin's main.lua. Saving drops the cached Lua state. */
public class PluginEditorActivity extends Activity {

  public static final String EXTRA_PLUGIN = "plugin";

  private String pluginName;
  private EditText editor;
  private PluginManager manager;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    pluginName = getIntent().getStringExtra(EXTRA_PLUGIN);
    manager = new PluginManager(this);
    PluginRuntime.initialize(this);

    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    int pad = (int) (12 * getResources().getDisplayMetrics().density);
    root.setPadding(pad, pad, pad, pad);

    TextView title = new TextView(this);
    title.setText(getString(R.string.plugin_editor_title, pluginName));
    title.setTextSize(18);
    root.addView(title);

    editor = new EditText(this);
    editor.setTypeface(Typeface.MONOSPACE);
    editor.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
    editor.setHorizontallyScrolling(false);
    editor.setContentDescription(getString(R.string.plugin_editor_source_desc));
    root.addView(editor, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

    Button save = new Button(this);
    save.setText(R.string.plugin_save);
    save.setContentDescription(getString(R.string.plugin_save_desc));
    save.setOnClickListener(v -> save());
    root.addView(save);

    Button run = new Button(this);
    run.setText(R.string.plugin_save_and_run);
    run.setContentDescription(getString(R.string.plugin_save_and_run_desc));
    run.setOnClickListener(v -> {
      if (save()) {
        PluginRuntime.runPlugin(this, pluginName, PluginRuntime.host().currentFocusNode(),
            PluginRuntime.facade());
      }
    });
    root.addView(run);

    setContentView(root);
    loadSource();
  }

  private void loadSource() {
    try {
      editor.setText(manager.readSource(pluginName));
    } catch (IOException e) {
      editor.setText("-- could not read main.lua: " + e.getMessage() + "\n");
    }
  }

  private boolean save() {
    try {
      manager.writeSource(pluginName, editor.getText().toString());
      PluginRuntime.clearState(pluginName);
      Toast.makeText(this, getString(R.string.plugin_saved_toast, pluginName), Toast.LENGTH_SHORT).show();
      return true;
    } catch (IOException e) {
      Toast.makeText(this, getString(R.string.plugin_save_failed, String.valueOf(e.getMessage())), Toast.LENGTH_LONG).show();
      return false;
    }
  }
}
