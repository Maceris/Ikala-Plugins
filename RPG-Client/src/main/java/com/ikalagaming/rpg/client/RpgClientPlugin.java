package com.ikalagaming.rpg.client;

import com.ikalagaming.plugins.Plugin;

/** A player's side of the RPG. It has nothing to start or stop until someone plays. */
public class RpgClientPlugin extends Plugin {
    /** The plugin's name, which must match plugin.yml. */
    public static final String PLUGIN_NAME = "RPG-Client";

    @Override
    public String getName() {
        return PLUGIN_NAME;
    }
}
