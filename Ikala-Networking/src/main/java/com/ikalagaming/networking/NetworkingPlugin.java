package com.ikalagaming.networking;

import com.ikalagaming.plugins.Plugin;

/**
 * Carries a game's messages between players and servers, and proves who each one is. It has nothing
 * to start or stop, and knows no game's messages.
 */
public class NetworkingPlugin extends Plugin {
    /** The plugin's name, which must match plugin.yml. */
    public static final String PLUGIN_NAME = "Ikala-Networking";

    @Override
    public String getName() {
        return PLUGIN_NAME;
    }
}
