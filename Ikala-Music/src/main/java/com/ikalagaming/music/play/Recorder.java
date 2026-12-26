package com.ikalagaming.music.play;

import com.ikalagaming.music.compose.Target;
import com.ikalagaming.music.synth.Synth;

import lombok.NonNull;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;

/** Plays an engine into memory or a file, faster than real time. */
public final class Recorder {
    /** Bits in a recorded sample. */
    private static final int BITS = 16;

    /** Channels recorded. */
    private static final int CHANNELS = 2;

    /** Frames made between looking for changes. */
    private static final int BLOCK = 960;

    private Recorder() {}

    /**
     * A change to make while recording.
     *
     * @param seconds When to make it.
     * @param target What the music should become.
     */
    public record Change(double seconds, @NonNull Target target) {}

    /**
     * Record some music.
     *
     * @param engine What to record, from where it is now.
     * @param changes Changes to make on the way, in order.
     * @param seconds How long to record.
     * @return Interleaved stereo.
     */
    public static float[] record(
            @NonNull MusicEngine engine, @NonNull List<Change> changes, double seconds) {
        final int frames = (int) (seconds * Synth.SAMPLE_RATE);
        final float[] all = new float[frames * CHANNELS];
        final float[] block = new float[BLOCK * CHANNELS];
        int next = 0;
        for (int done = 0; done < frames; done += BLOCK) {
            while (next < changes.size()
                    && changes.get(next).seconds() * Synth.SAMPLE_RATE <= done) {
                engine.setTarget(changes.get(next).target());
                ++next;
            }
            final int count = Math.min(BLOCK, frames - done);
            engine.render(block, count);
            System.arraycopy(block, 0, all, done * CHANNELS, count * CHANNELS);
        }
        return all;
    }

    /**
     * Write audio to a WAV file.
     *
     * @param samples Interleaved stereo.
     * @param file The file, replaced if there.
     * @throws IOException If it can't be written.
     */
    public static void save(float @NonNull [] samples, @NonNull Path file) throws IOException {
        final byte[] bytes = new byte[samples.length * 2];
        for (int i = 0; i < samples.length; ++i) {
            final float held = Math.max(-1, Math.min(1, samples[i]));
            final int value = Math.round(held * Short.MAX_VALUE);
            bytes[i * 2] = (byte) value;
            bytes[i * 2 + 1] = (byte) (value >> Byte.SIZE);
        }
        final Path folder = file.toAbsolutePath().getParent();
        Files.createDirectories(folder);
        final AudioFormat format = new AudioFormat(Synth.SAMPLE_RATE, BITS, CHANNELS, true, false);
        try (AudioInputStream stream =
                new AudioInputStream(
                        new ByteArrayInputStream(bytes), format, samples.length / CHANNELS)) {
            AudioSystem.write(stream, AudioFileFormat.Type.WAVE, file.toFile());
        }
    }
}
