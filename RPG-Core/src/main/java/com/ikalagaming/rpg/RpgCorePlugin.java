package com.ikalagaming.rpg;

import com.ikalagaming.plugins.Plugin;

/**
 * What both ends of the RPG share: its packs, maps, the state of a playthrough, and saves. It has
 * nothing to start or stop.
 */
public class RpgCorePlugin extends Plugin {
    /** The plugin's name, which must match plugin.yml. */
    public static final String PLUGIN_NAME = "RPG-Core";

    @Override
    public String getName() {
        return PLUGIN_NAME;
    }
}
