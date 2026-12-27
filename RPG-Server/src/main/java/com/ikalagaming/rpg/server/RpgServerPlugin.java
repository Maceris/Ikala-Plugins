package com.ikalagaming.rpg.server;

import com.ikalagaming.plugins.Plugin;

/** Runs the RPG. It has nothing to start or stop until someone starts a {@link Game}. */
public class RpgServerPlugin extends Plugin {
    /** The plugin's name, which must match plugin.yml. */
    public static final String PLUGIN_NAME = "RPG-Server";

    @Override
    public String getName() {
        return PLUGIN_NAME;
    }
}
