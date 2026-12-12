/*
 * Copyright (C) 2026 The TalkBack fork authors
 * Licensed under the Apache License, Version 2.0.
 */

package com.google.android.accessibility.talkback.plugins;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import com.google.android.accessibility.talkback.R;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * Plugin manager: import a .ppk, list installed plugins, run, edit, enable or disable, export and
 * delete. Every control is a real button with a spoken label so TalkBack can drive it.
 */
public class PluginManagerActivity extends Activity {

  private static final int REQUEST_IMPORT = 41;
  private static final String OBSIDIAN_VANGUARD_URL =
      "https://obsidian-vanguard-legal.thoracic-watch.workers.dev/?lang=ar";

  private PluginManager manager;
  private LinearLayout listContainer;
  private TextView status;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    manager = new PluginManager(this);
    // TalkBack OV: the screen must open even if the plugin host cannot start on this device.
    try {
      PluginRuntime.initialize(this);
    } catch (RuntimeException | LinkageError e) {
      android.util.Log.w("PluginManagerActivity", "Plugin runtime did not start: " + e);
    }

    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    int pad = (int) (16 * getResources().getDisplayMetrics().density);
    root.setPadding(pad, pad, pad, pad);

    TextView title = new TextView(this);
    title.setText(R.string.plugin_manager_title);
    title.setTextSize(22);
    root.addView(title);

    status = new TextView(this);
    status.setText(R.string.plugin_manager_none);
    root.addView(status);

    Button importButton = new Button(this);
    importButton.setText(R.string.plugin_import);
    importButton.setContentDescription(getString(R.string.plugin_import_desc));
    importButton.setOnClickListener(v -> pickPackage());
    root.addView(importButton);

    Button sampleButton = new Button(this);
    sampleButton.setText(R.string.plugin_install_sample);
    sampleButton.setContentDescription(getString(R.string.plugin_install_sample_desc));
    sampleButton.setOnClickListener(v -> installSample());
    root.addView(sampleButton);

    listContainer = new LinearLayout(this);
    listContainer.setOrientation(LinearLayout.VERTICAL);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(listContainer);
    root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

    TextView about = new TextView(this);
    about.setText(R.string.plugin_about);
    about.setContentDescription(getString(R.string.plugin_about_desc, getString(R.string.plugin_about)));
    root.addView(about);

    Button site = new Button(this);
    site.setText(R.string.plugin_site);
    site.setContentDescription(getString(R.string.plugin_site_desc));
    site.setOnClickListener(v -> {
      Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(OBSIDIAN_VANGUARD_URL));
      browser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      startActivity(browser);
    });
    root.addView(site);

    setContentView(root);
    refresh();
  }

  @Override
  protected void onResume() {
    super.onResume();
    refresh();
  }

  private void refresh() {
    listContainer.removeAllViews();
    List<PluginInfo> plugins = manager.list();
    if (plugins.isEmpty()) {
      status.setText(R.string.plugin_manager_none);
      return;
    }
    status.setText(getString(R.string.plugin_manager_count, plugins.size()));
    for (PluginInfo plugin : plugins) {
      LinearLayout row = new LinearLayout(this);
      row.setOrientation(LinearLayout.HORIZONTAL);

      Button run = new Button(this);
      run.setText(plugin.displayLabel(this));
      run.setContentDescription(getString(R.string.plugin_run, plugin.displayLabel(this)));
      run.setOnClickListener(v -> runPlugin(plugin));
      row.addView(run, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

      Button options = new Button(this);
      options.setText(R.string.plugin_options);
      options.setContentDescription(getString(R.string.plugin_options_desc, plugin.name));
      options.setOnClickListener(v -> showOptions(plugin));
      row.addView(options);

      listContainer.addView(row);
    }
  }

  private void runPlugin(PluginInfo plugin) {
    if (!plugin.enabled) {
      toast(getString(R.string.plugin_disabled_toast, plugin.name));
      return;
    }
    boolean started =
        PluginRuntime.runPlugin(
            this, plugin.name, PluginRuntime.host().currentFocusNode(), PluginRuntime.facade());
    toast(
        started
            ? getString(R.string.plugin_running_toast, plugin.name)
            : getString(R.string.plugin_run_failed_toast, plugin.name));
  }

  private void showOptions(PluginInfo plugin) {
    boolean isAssigned = plugin.name.equals(PluginGestures.assigned(this));
    String[] items =
        new String[] {
          getString(plugin.enabled ? R.string.plugin_disable : R.string.plugin_enable),
          getString(R.string.plugin_edit),
          getString(
              isAssigned
                  ? R.string.plugin_use_for_gesture_current
                  : R.string.plugin_use_for_gesture),
          getString(R.string.plugin_export),
          getString(R.string.plugin_delete)
        };
    new AlertDialog.Builder(this)
        .setTitle(plugin.name)
        .setItems(items, (dialog, which) -> {
          switch (which) {
            case 0:
              manager.setEnabled(plugin.name, !plugin.enabled);
              PluginRuntime.clearState(plugin.name);
              refresh();
              break;
            case 1:
              Intent edit = new Intent(this, PluginEditorActivity.class);
              edit.putExtra(PluginEditorActivity.EXTRA_PLUGIN, plugin.name);
              startActivity(edit);
              break;
            case 2:
              PluginGestures.assign(this, plugin.name);
              toast(getString(R.string.plugin_gesture_assigned, plugin.name));
              refresh();
              break;
            case 3:
              exportPlugin(plugin);
              break;
            default:
              confirmDelete(plugin);
              break;
          }
        })
        .show();
  }

  private void confirmDelete(PluginInfo plugin) {
    new AlertDialog.Builder(this)
        .setTitle(getString(R.string.plugin_delete_title, plugin.name))
        .setMessage(R.string.plugin_delete_message)
        .setPositiveButton(R.string.plugin_delete, (dialog, which) -> {
          manager.delete(plugin.name);
          PluginRuntime.clearState(plugin.name);
          refresh();
          toast(getString(R.string.plugin_deleted_toast, plugin.name));
        })
        .setNegativeButton(R.string.plugin_cancel, null)
        .show();
  }

  private void exportPlugin(PluginInfo plugin) {
    try {
      File exported = manager.export(plugin.name);
      Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".plugins", exported);
      Intent share = new Intent(Intent.ACTION_SEND);
      share.setType("application/octet-stream");
      share.putExtra(Intent.EXTRA_STREAM, uri);
      share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      startActivity(Intent.createChooser(share, getString(R.string.plugin_export_chooser, plugin.name)));
    } catch (IOException | IllegalArgumentException e) {
      toast(getString(R.string.plugin_export_failed, String.valueOf(e.getMessage())));
    }
  }

  private void pickPackage() {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.setType("*/*");
    startActivityForResult(intent, REQUEST_IMPORT);
  }

  private void installSample() {
    try {
      PluginInfo info = manager.installBundledSample();
      PluginRuntime.clearState(info.name);
      refresh();
      toast(getString(R.string.plugin_installed_toast, info.name));
    } catch (IOException e) {
      toast(getString(R.string.plugin_sample_failed, String.valueOf(e.getMessage())));
    }
  }

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (requestCode != REQUEST_IMPORT || resultCode != RESULT_OK || data == null) {
      return;
    }
    Uri uri = data.getData();
    if (uri == null) {
      return;
    }
    String name = displayName(uri);
    if (name.toLowerCase().endsWith(".ppk")) {
      name = name.substring(0, name.length() - 4);
    }
    try (InputStream in = getContentResolver().openInputStream(uri)) {
      if (in == null) {
        toast(getString(R.string.plugin_cannot_open_file));
        return;
      }
      PluginInfo info = manager.install(name, in);
      PluginRuntime.clearState(info.name);
      refresh();
      toast(getString(R.string.plugin_imported_toast, info.name));
    } catch (IOException e) {
      toast(getString(R.string.plugin_import_failed, String.valueOf(e.getMessage())));
    }
  }

  private String displayName(Uri uri) {
    String name = null;
    try (android.database.Cursor cursor =
        getContentResolver().query(uri, null, null, null, null)) {
      if (cursor != null && cursor.moveToFirst()) {
        int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
        if (index >= 0) {
          name = cursor.getString(index);
        }
      }
    } catch (RuntimeException e) {
      // Fall through to the path-based name.
    }
    if (name == null || name.isEmpty()) {
      String path = uri.getLastPathSegment();
      name = path == null ? "plugin" : path;
    }
    return name;
  }

  private void toast(String text) {
    Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
  }
}
