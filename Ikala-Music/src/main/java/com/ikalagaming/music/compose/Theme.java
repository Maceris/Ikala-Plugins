package com.ikalagaming.music.compose;

import java.util.List;

/**
 * A tune with its chords, kept by name so that it can come back, and how well the listener knows
 * it.
 */
final class Theme {
    /** How much of the way to fully known four bars of hearing it goes. */
    private static final double LEARN = 0.3;

    /** Bars that count as one hearing. */
    private static final double HEARING = 4;

    /** Bars away after which it is half forgotten. */
    private static final double FORGET = 32;

    /** How much hearing the chords without the tune counts. */
    private static final double WITHOUT_TUNE = 0.4;

    /** What people see it called. */
    final String name;

    /** Where it came from, for people. */
    final String origin;

    /** The tune. */
    final Motif motif;

    /** The tune's answer. */
    final Motif reply;

    /** The chords' roots, as degrees. */
    final List<Integer> chords;

    /** Phrases it has played in. */
    int plays;

    /** How well it was known when it last played. */
    private double known;

    /** The bar it last played until. */
    private long until;

    /** The best it has been known. */
    private double peak;

    /**
     * Make a theme.
     *
     * @param name Its name.
     * @param origin Where it came from.
     * @param motif Its tune.
     * @param reply Its answer.
     * @param chords Its chords.
     */
    Theme(String name, String origin, Motif motif, Motif reply, List<Integer> chords) {
        this.name = name;
        this.origin = origin;
        this.motif = motif;
        this.reply = reply;
        this.chords = chords;
    }

    /**
     * How well the listener knows it.
     *
     * @param bar The bar now.
     * @return From 0, never heard or forgotten, to 1.
     */
    double familiarity(long bar) {
        return known * Math.pow(0.5, Math.max(0, bar - until) / FORGET);
    }

    /**
     * The best it has been known.
     *
     * @return From 0 to 1.
     */
    double peak() {
        return peak;
    }

    /**
     * Count some bars of hearing it.
     *
     * @param bar The first bar.
     * @param bars How many bars.
     * @param tune Whether the tune was playing, not just the chords.
     */
    void heard(long bar, int bars, boolean tune) {
        final double learned = 1 - Math.pow(1 - LEARN * (tune ? 1 : WITHOUT_TUNE), bars / HEARING);
        final double before = familiarity(bar);
        known = before + (1 - before) * learned;
        peak = Math.max(peak, known);
        until = bar + bars;
    }

    /** The same theme for another bar length, with its history. */
    Theme within(int slots, List<Integer> newChords) {
        final Theme copy =
                new Theme(name, origin, motif.within(slots), reply.within(slots), newChords);
        copy.plays = plays;
        copy.known = known;
        copy.until = until;
        copy.peak = peak;
        return copy;
    }
}
