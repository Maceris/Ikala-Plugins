package com.ikalagaming.audio;

import com.ikalagaming.plugins.Plugin;
import com.ikalagaming.plugins.PluginThreads;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import java.util.stream.Stream;
import javax.sound.sampled.LineUnavailableException;

/** Mixes every open stream through its channel and plays the result, on a thread of its own. */
@Slf4j
public final class AudioMixer implements AutoCloseable {
    /** Frames in a second, for all audio. */
    public static final int SAMPLE_RATE = 48_000;

    /** Samples in a frame: left and right. */
    public static final int FRAME_SAMPLES = 2;

    /** The most channels there are, for all plugins together. */
    public static final int MAX_CHANNELS = 64;

    /** Set to false to play nothing. */
    public static final String ENABLED_PROPERTY = "ikala.audio";

    /** Frames mixed at once. */
    private static final int BLOCK = 512;

    /** Blocks between checks for what unloaded plugins left open, about a second. */
    private static final int ORPHAN_CHECK = SAMPLE_RATE / BLOCK;

    /** Above this, the mix bends toward the limit instead of clipping. */
    private static final float KNEE = 0.8f;

    /** How long closing waits for the thread, in milliseconds. */
    private static final long STOP_WAIT = 2000;

    /** The open streams. */
    private final List<AudioStream> streams = new CopyOnWriteArrayList<>();

    /** Guards claiming and giving back channels. */
    private final ReentrantLock lock = new ReentrantLock();

    /** The claimed channels. */
    private final List<AudioChannel> channels = new CopyOnWriteArrayList<>();

    /** Whether a plugin is still loaded. */
    private final Predicate<Plugin> loaded;

    /** The volume of everything. */
    private volatile float masterGain = 1;

    /** Where the mix goes. */
    private final AudioOutput output;

    /** The mixing thread. */
    private final Thread thread;

    /** Whether to keep mixing. */
    private volatile boolean running = true;

    /**
     * Open the default output, or a silent one if there is none, and start mixing.
     *
     * @param loaded Whether a plugin is still loaded. Asked from any thread, and mustn't wait.
     */
    AudioMixer(@NonNull Predicate<Plugin> loaded) {
        this(openOutput(), loaded);
    }

    /**
     * Start mixing to an output.
     *
     * @param output The output.
     * @param loaded Whether a plugin is still loaded. Asked from any thread, and mustn't wait.
     */
    AudioMixer(@NonNull AudioOutput output, @NonNull Predicate<Plugin> loaded) {
        this.output = output;
        this.loaded = loaded;
        thread = PluginThreads.thread(AudioPlugin.PLUGIN_NAME, "mixer", this::run);
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    /**
     * Open the default output.
     *
     * @return The output, silent if sound is off or can't be opened.
     */
    private static AudioOutput openOutput() {
        if (!Boolean.parseBoolean(System.getProperty(ENABLED_PROPERTY, "true"))) {
            return new NullOutput();
        }
        try {
            return new JavaSoundOutput();
        } catch (LineUnavailableException | RuntimeException e) {
            log.warn("No sound output, playing silently: {}", e.toString());
            return new NullOutput();
        }
    }

    /**
     * Claim channels, each with a volume of its own. The plugin remembers which is for what, for
     * example by keeping them in the order of an enum. They are given back when the plugin closes
     * them or unloads.
     *
     * @param owner The plugin they are for.
     * @param count How many.
     * @return The channels, as many as asked for.
     * @throws IllegalStateException If fewer than that are free.
     */
    public List<AudioChannel> claimChannels(@NonNull Plugin owner, int count) {
        if (count < 1) {
            throw new IllegalArgumentException("Can't claim " + count + " channels");
        }
        requireName(owner);
        closeOrphans();
        lock.lock();
        try {
            if (count > MAX_CHANNELS - channels.size()) {
                throw new IllegalStateException(
                        "%s wants %d audio channels, but only %d of %d are free"
                                .formatted(
                                        owner.getName(),
                                        count,
                                        MAX_CHANNELS - channels.size(),
                                        MAX_CHANNELS));
            }
            final List<AudioChannel> claimed =
                    Stream.generate(() -> new AudioChannel(this, owner)).limit(count).toList();
            channels.addAll(claimed);
            return claimed;
        } finally {
            lock.unlock();
        }
    }

    /** Plugins have no name until they are loaded, and can't be looked up without one. */
    private static void requireName(Plugin owner) {
        if (owner.getName() == null) {
            throw new IllegalArgumentException("The plugin isn't loaded yet: " + owner);
        }
    }

    /**
     * Give a channel back, closing what plays on it.
     *
     * @param channel The channel, already marked closed.
     */
    void release(AudioChannel channel) {
        lock.lock();
        try {
            channels.remove(channel);
        } finally {
            lock.unlock();
        }
        streams.stream()
                .filter(stream -> stream.getChannel() == channel)
                .forEach(AudioStream::close);
    }

    /**
     * Open a stream for a plugin. It closes with its channel, or when the plugin unloads.
     *
     * @param owner The plugin that writes to it, which may not be the one that claimed the channel.
     * @param channel The channel to play on.
     * @param capacity How many frames it holds, which is how far ahead it can be written.
     * @return The stream, already closed if the channel is.
     */
    public AudioStream open(@NonNull Plugin owner, @NonNull AudioChannel channel, int capacity) {
        requireName(owner);
        final AudioStream stream = new AudioStream(owner, channel, capacity);
        streams.add(stream);
        // Checked after adding, so a channel closing meanwhile can't miss it
        if (channel.isClosed() || !running) {
            stream.close();
        }
        return stream;
    }

    /**
     * Close what plugins left open when they unloaded. Owners are compared by instance, since a
     * reloaded plugin has the same name as the one it replaced.
     */
    void closeOrphans() {
        for (AudioStream stream : streams) {
            if (!loaded.test(stream.getOwner())) {
                stream.close();
            }
        }
        for (AudioChannel channel : channels) {
            if (!loaded.test(channel.getOwner())) {
                channel.close();
            }
        }
    }

    /**
     * Set the volume of everything.
     *
     * @param gain The volume, where 1 leaves it as it is.
     */
    public void setMasterGain(float gain) {
        masterGain = Math.max(0, gain);
    }

    /**
     * Get the volume of everything.
     *
     * @return The volume, where 1 leaves it as it is.
     */
    public float getMasterGain() {
        return masterGain;
    }

    /**
     * What the mix plays through.
     *
     * @return The output's name.
     */
    public String describeOutput() {
        return output.describe();
    }

    /** Mix until closed. */
    private void run() {
        final float[] mix = new float[BLOCK * FRAME_SAMPLES];
        int blocks = 0;
        while (running && !Thread.currentThread().isInterrupted()) {
            if (++blocks == ORPHAN_CHECK) {
                blocks = 0;
                closeOrphans();
            }
            mix(mix, BLOCK);
            output.write(mix, BLOCK);
        }
        output.close();
    }

    /**
     * Mix the streams' next audio.
     *
     * @param mix Filled with the mix.
     * @param frames How many frames to mix.
     */
    void mix(float[] mix, int frames) {
        Arrays.fill(mix, 0, frames * FRAME_SAMPLES, 0);
        for (AudioStream stream : streams) {
            if (stream.isClosed()) {
                streams.remove(stream);
                continue;
            }
            stream.mixInto(mix, frames, stream.getChannel().getGain() * masterGain);
        }
        for (int i = 0; i < frames * FRAME_SAMPLES; ++i) {
            mix[i] = limit(mix[i]);
        }
    }

    /**
     * Keep a sample inside -1 to 1, bending it smoothly near the edge.
     *
     * @param sample The sample.
     * @return The limited sample.
     */
    static float limit(float sample) {
        final float size = Math.abs(sample);
        if (size <= KNEE) {
            return sample;
        }
        final float room = 1 - KNEE;
        final float bent = KNEE + room * (float) Math.tanh((size - KNEE) / room);
        return Math.copySign(bent, sample);
    }

    /** Stop mixing and release the output. */
    @Override
    public void close() {
        running = false;
        streams.forEach(AudioStream::close);
        try {
            thread.join(STOP_WAIT);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
