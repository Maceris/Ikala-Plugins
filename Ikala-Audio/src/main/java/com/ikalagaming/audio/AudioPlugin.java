package com.ikalagaming.audio;

import com.ikalagaming.plugins.Plugin;
import com.ikalagaming.plugins.PluginManager;

import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

/** Plays and mixes audio for other plugins. */
@Slf4j
public class AudioPlugin extends Plugin {
    /** The plugin's name, which must match plugin.yml. */
    public static final String PLUGIN_NAME = "Ikala-Audio";

    /** The mixer, while enabled. */
    private static volatile AudioMixer mixer;

    /**
     * The mixer, to claim channels and open streams on.
     *
     * @return The mixer, or empty while the plugin is disabled.
     */
    public static Optional<AudioMixer> getMixer() {
        return Optional.ofNullable(mixer);
    }

    @Override
    public boolean onEnable() {
        // Found once here, so that the mixer's thread never waits for the plugin manager
        final Optional<PluginManager> manager = PluginManager.getExistingInstance();
        mixer =
                new AudioMixer(
                        owner ->
                                manager.isEmpty()
                                        || manager.get().getPlugin(owner.getName()).orElse(null)
                                                == owner);
        log.info("Audio plays through: {}", mixer.describeOutput());
        return true;
    }

    @Override
    public boolean onDisable() {
        final AudioMixer closing = mixer;
        mixer = null;
        if (closing != null) {
            closing.close();
        }
        return true;
    }
}
