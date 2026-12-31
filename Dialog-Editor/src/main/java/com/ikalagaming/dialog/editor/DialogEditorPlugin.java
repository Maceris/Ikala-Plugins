package com.ikalagaming.dialog.editor;

import com.ikalagaming.plugins.Plugin;

/** A window for writing conversations. A game shows it, since only that knows what it has. */
public class DialogEditorPlugin extends Plugin {
    /** The plugin's name, which must match plugin.yml. */
    public static final String PLUGIN_NAME = "Dialog-Editor";

    @Override
    public String getName() {
        return PLUGIN_NAME;
    }
}
