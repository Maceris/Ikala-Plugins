package com.ikalagaming.audio;

/** Where mixed audio goes. Used only from the mixer's thread. */
interface AudioOutput extends AutoCloseable {
    /**
     * Play some audio, waiting until there is room for it, so the output's clock sets the mixer's
     * pace.
     *
     * @param samples Interleaved stereo, from -1 to 1.
     * @param frames How many frames to play.
     */
    void write(float[] samples, int frames);

    /**
     * What this plays through, for showing to people.
     *
     * @return The name.
     */
    String describe();

    @Override
    void close();
}
