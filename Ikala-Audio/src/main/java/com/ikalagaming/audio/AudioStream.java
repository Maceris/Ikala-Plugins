package com.ikalagaming.audio;

import com.ikalagaming.plugins.Plugin;

import lombok.Getter;
import lombok.NonNull;

import java.util.concurrent.locks.ReentrantLock;

/**
 * Audio a plugin makes as it goes, like generated music or a decoded file. The plugin writes ahead
 * of what is playing, and the mixer plays it. A stream that runs dry plays silence until more is
 * written. Usable from any thread.
 */
public final class AudioStream implements AutoCloseable {
    /**
     * The plugin that opened it.
     *
     * @return The plugin.
     */
    @Getter private final Plugin owner;

    /**
     * The channel it plays on.
     *
     * @return The channel.
     */
    @Getter private final AudioChannel channel;

    /** Guards everything below. */
    private final ReentrantLock lock = new ReentrantLock();

    /** Interleaved stereo waiting to be played, as a ring. */
    private final float[] ring;

    /** The next frame to play, in the ring. */
    private int readFrame;

    /** How many frames are waiting. */
    private int waiting;

    /** How many frames have been handed to the output. */
    private long played;

    /** How many times it ran dry after it started. */
    private int underruns;

    /** Whether it was dry last time, so one gap counts once. */
    private boolean dry = true;

    /** Whether what is waiting is all there is for now, so running dry is no gap. */
    private boolean finished;

    /** Its own volume. */
    private float gain = 1;

    /** Whether it was closed. */
    private volatile boolean closed;

    /**
     * Make a stream.
     *
     * @param owner The plugin it belongs to.
     * @param channel The channel it plays on.
     * @param capacity How many frames it holds.
     */
    AudioStream(@NonNull Plugin owner, @NonNull AudioChannel channel, int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("A stream can't hold " + capacity + " frames");
        }
        this.owner = owner;
        this.channel = channel;
        ring = new float[capacity * AudioMixer.FRAME_SAMPLES];
    }

    /**
     * How many frames fit right now.
     *
     * @return The room, in frames, 0 once closed.
     */
    public int room() {
        lock.lock();
        try {
            return closed ? 0 : ring.length / AudioMixer.FRAME_SAMPLES - waiting;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Add audio to play after what is waiting. Never waits: what doesn't fit isn't taken.
     *
     * @param samples Interleaved stereo, from -1 to 1.
     * @param frames How many frames there are.
     * @return How many frames were taken, 0 once closed.
     */
    public int write(float @NonNull [] samples, int frames) {
        lock.lock();
        try {
            if (closed) {
                return 0;
            }
            final int capacity = ring.length / AudioMixer.FRAME_SAMPLES;
            final int taken = Math.min(frames, capacity - waiting);
            int at = (readFrame + waiting) % capacity;
            for (int i = 0; i < taken; ++i) {
                ring[at * 2] = samples[i * 2];
                ring[at * 2 + 1] = samples[i * 2 + 1];
                at = at + 1 == capacity ? 0 : at + 1;
            }
            waiting += taken;
            finished = false;
            return taken;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Add waiting audio into a mix, for the mixer.
     *
     * @param mix The mix to add to.
     * @param frames How many frames to add.
     * @param channelGain The volume of its channel, and of everything.
     */
    void mixInto(float[] mix, int frames, float channelGain) {
        lock.lock();
        try {
            final int capacity = ring.length / AudioMixer.FRAME_SAMPLES;
            final int ready = Math.min(frames, waiting);
            final float volume = gain * channelGain;
            for (int i = 0; i < ready; ++i) {
                mix[i * 2] += ring[readFrame * 2] * volume;
                mix[i * 2 + 1] += ring[readFrame * 2 + 1] * volume;
                readFrame = readFrame + 1 == capacity ? 0 : readFrame + 1;
            }
            waiting -= ready;
            played += ready;
            if (ready == frames) {
                dry = false;
            } else if (!dry) {
                dry = true;
                if (!finished) {
                    ++underruns;
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Say that nothing more is coming for now, like when pausing, so running dry isn't counted as a
     * gap. What is waiting still plays. Writing more carries on.
     */
    public void finish() {
        lock.lock();
        try {
            finished = true;
        } finally {
            lock.unlock();
        }
    }

    /** Drop everything waiting, so the next audio written plays at once. */
    public void flush() {
        lock.lock();
        try {
            waiting = 0;
            dry = true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Set the stream's own volume, on top of its channel's.
     *
     * @param value The volume, where 1 leaves it as written.
     */
    public void setGain(float value) {
        lock.lock();
        try {
            gain = Math.max(0, value);
        } finally {
            lock.unlock();
        }
    }

    /**
     * How much has been handed to the output.
     *
     * @return The frames played.
     */
    public long getPlayed() {
        lock.lock();
        try {
            return played;
        } finally {
            lock.unlock();
        }
    }

    /**
     * How many times it ran dry while playing, other than after {@link #finish()}.
     *
     * @return The count.
     */
    public int getUnderruns() {
        lock.lock();
        try {
            return underruns;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether it was closed, by its owner or because its owner unloaded.
     *
     * @return True once closed.
     */
    public boolean isClosed() {
        return closed;
    }

    /** Stop playing and drop what is waiting. */
    @Override
    public void close() {
        closed = true;
        flush();
    }
}
