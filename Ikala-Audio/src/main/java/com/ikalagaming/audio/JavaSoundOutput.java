package com.ikalagaming.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

/** Plays through the system's default output, with the sound support that comes with Java. */
final class JavaSoundOutput implements AudioOutput {
    /** Bits in a sample. */
    private static final int BITS = 16;

    /** Bytes in a stereo frame. */
    private static final int FRAME_BYTES = 4;

    /** Bits in a byte. */
    private static final int BYTE_BITS = 8;

    /** How much audio the device holds, in frames. Less answers sooner, more survives stalls. */
    private static final int BUFFER_FRAMES = AudioMixer.SAMPLE_RATE / 10;

    /** The device. */
    private final SourceDataLine line;

    /** Samples as bytes, reused. */
    private byte[] bytes = new byte[0];

    /**
     * Open the default output.
     *
     * @throws LineUnavailableException If it is in use or missing.
     */
    JavaSoundOutput() throws LineUnavailableException {
        final AudioFormat format =
                new AudioFormat(
                        AudioMixer.SAMPLE_RATE, BITS, AudioMixer.FRAME_SAMPLES, true, false);
        line = AudioSystem.getSourceDataLine(format);
        line.open(format, BUFFER_FRAMES * FRAME_BYTES);
        line.start();
    }

    @Override
    public void write(float[] samples, int frames) {
        final int length = frames * FRAME_BYTES;
        if (bytes.length < length) {
            bytes = new byte[length];
        }
        for (int i = 0; i < frames * AudioMixer.FRAME_SAMPLES; ++i) {
            final int value = Math.round(samples[i] * Short.MAX_VALUE);
            bytes[i * 2] = (byte) value;
            bytes[i * 2 + 1] = (byte) (value >> BYTE_BITS);
        }
        line.write(bytes, 0, length);
    }

    @Override
    public String describe() {
        return "Default output";
    }

    @Override
    public void close() {
        // Drops what is left instead of waiting for it to play
        line.stop();
        line.flush();
        line.close();
    }
}
