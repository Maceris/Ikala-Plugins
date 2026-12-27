package com.ikalagaming.content;

import com.ikalagaming.plugins.Plugin;

/**
 * Reads games' content: folders of definitions, tags, materials, registries and key value trees. It
 * has nothing to start or stop, and knows no game's own kinds of content.
 */
public class ContentPlugin extends Plugin {
    /** The plugin's name, which must match plugin.yml. */
    public static final String PLUGIN_NAME = "Ikala-Content";

    @Override
    public String getName() {
        return PLUGIN_NAME;
    }
}
