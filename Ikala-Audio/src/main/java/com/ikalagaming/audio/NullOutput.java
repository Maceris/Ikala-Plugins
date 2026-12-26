package com.ikalagaming.audio;

import java.util.concurrent.locks.LockSupport;

/** Plays nothing, in real time, for when there is no output device or sound is turned off. */
final class NullOutput implements AudioOutput {
    /** Nanoseconds in a second. */
    private static final long NANOS = 1_000_000_000L;

    /** How far ahead of real time it runs, like a device's buffer, in nanoseconds. */
    private static final long AHEAD = NANOS / 10;

    /** When the audio written so far ends. */
    private long end = System.nanoTime();

    @Override
    public void write(float[] samples, int frames) {
        final long now = System.nanoTime();
        end = Math.max(end, now) + frames * NANOS / AudioMixer.SAMPLE_RATE;
        final long wait = end - now - AHEAD;
        if (wait > 0) {
            LockSupport.parkNanos(wait);
        }
    }

    @Override
    public String describe() {
        return "No sound";
    }

    @Override
    public void close() {
        // Nothing to release
    }
}
