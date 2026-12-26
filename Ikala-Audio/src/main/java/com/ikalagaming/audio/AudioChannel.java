package com.ikalagaming.audio;

import com.ikalagaming.plugins.Plugin;

import lombok.Getter;
import lombok.NonNull;

/**
 * A group of sounds with a volume of its own. The plugin that claims one decides what it is for.
 * Usable from any thread.
 */
public final class AudioChannel implements AutoCloseable {
    /** The mixer it belongs to. */
    private final AudioMixer mixer;

    /**
     * The plugin that claimed it.
     *
     * @return The plugin.
     */
    @Getter private final Plugin owner;

    /**
     * Its volume, where 1 leaves sounds as they are.
     *
     * @return The volume.
     */
    @Getter private volatile float gain = 1;

    /**
     * Whether it was given back, by its owner or because its owner unloaded.
     *
     * @return True once closed.
     */
    @Getter private volatile boolean closed;

    /**
     * Make a channel.
     *
     * @param mixer The mixer it belongs to.
     * @param owner The plugin it is for.
     */
    AudioChannel(@NonNull AudioMixer mixer, @NonNull Plugin owner) {
        this.mixer = mixer;
        this.owner = owner;
    }

    /**
     * Change its volume.
     *
     * @param value The volume, where 1 leaves sounds as they are.
     */
    public void setGain(float value) {
        gain = Math.max(0, value);
    }

    /** Close every stream playing on it and give it back, so it can be claimed again. */
    @Override
    public void close() {
        closed = true;
        mixer.release(this);
    }
}
