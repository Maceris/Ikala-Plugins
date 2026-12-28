package com.ikalagaming.rpg.console;

import com.ikalagaming.plugins.Plugin;

/**
 * Playing in a console. It is started by itself, see {@link Play}, so there is nothing to do here.
 */
public class RpgConsolePlugin extends Plugin {
    /** The plugin's name, which must match plugin.yml. */
    public static final String PLUGIN_NAME = "RPG-Console";

    @Override
    public String getName() {
        return PLUGIN_NAME;
    }
}
