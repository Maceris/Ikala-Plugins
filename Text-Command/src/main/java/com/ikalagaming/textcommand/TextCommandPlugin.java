package com.ikalagaming.textcommand;

import com.ikalagaming.plugins.Plugin;

/** Turns what someone types into what a game can do. It has nothing to start or stop. */
public class TextCommandPlugin extends Plugin {
    /** The plugin's name, which must match plugin.yml. */
    public static final String PLUGIN_NAME = "Text-Command";

    @Override
    public String getName() {
        return PLUGIN_NAME;
    }
}
