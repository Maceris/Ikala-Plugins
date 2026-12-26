package com.ikalagaming.music.compose;

import com.ikalagaming.music.genre.Family;
import com.ikalagaming.music.genre.Genre;
import com.ikalagaming.music.genre.Role;
import com.ikalagaming.music.theory.Scale;

import java.util.List;
import java.util.Set;

/**
 * A change from one genre to another, spread over phrases.
 *
 * @param from The old genre.
 * @param to The new genre.
 * @param way How to get there.
 * @param steps What changes at each phrase, in order.
 */
record Blend(Genre from, Genre to, Way way, List<Step> steps) {
    /** The lighter drums, which can come in under other music without fighting it. */
    static final Set<Role> TOPS = Set.of(Role.SNARE, Role.HATS, Role.PERC);

    /** What carries the beat. Two of either at once is mud, so these swap in one go. */
    static final Set<Role> LOWS = Set.of(Role.BASS, Role.KICK);

    /** Everything that makes the beat. */
    static final Set<Role> BEAT = Set.of(Role.BASS, Role.KICK, Role.SNARE);

    /** Light drums and a pad. */
    static final Set<Role> GROUND = Set.of(Role.PAD, Role.HATS, Role.PERC);

    /** Chords. */
    static final Set<Role> CHORDS = Set.of(Role.PAD, Role.KEYS, Role.ARP);

    /** Tempo ratios a listener hears as the same beat, likeliest first. */
    private static final double[] RATIOS = {1, 2, 0.5};

    /** How far a tempo can be stretched to fit a genre's range. */
    private static final double STRETCH = 0.06;

    /** One phrase's changes. */
    enum Step {
        /** The new pad and light drums come in underneath while the tempo slides. */
        GROUND("new pad and light drums underneath"),
        /** The new light drums, and the tempo starts to move. */
        TOPS("new light drums"),
        /** The new kick and bass. */
        LOWS("new kick and bass"),
        /** The new chords' sounds and scales. */
        CHORDS("new chord sounds"),
        /** The new tune's sound, which finishes the change. */
        LEAD("new lead"),
        /** Everything at once. */
        ALL("everything");

        /** What people see. */
        final String label;

        Step(String label) {
            this.label = label;
        }
    }

    /**
     * Work out how to change genre.
     *
     * @param from The old genre.
     * @param to The new genre.
     * @param bpm The tempo now.
     * @param asked The way asked for, or automatic.
     * @return The change.
     */
    static Blend plan(Genre from, Genre to, double bpm, Way asked) {
        final Way way = asked == Way.AUTO ? choose(from, to, bpm) : asked;
        final List<Step> steps =
                switch (way) {
                        // Losing the beat last would leave drums over chords that don't want them
                    case AUTO, MORPH ->
                            to.pulse()
                                    ? List.of(Step.TOPS, Step.LOWS, Step.CHORDS, Step.LEAD)
                                    : List.of(Step.CHORDS, Step.LOWS, Step.TOPS, Step.LEAD);
                    case BRIDGE -> List.of(Step.GROUND, Step.LOWS, Step.CHORDS, Step.ALL);
                    case CROSSFADE, SEGUE -> List.of();
                    case CUT -> List.of(Step.ALL);
                };
        return new Blend(from, to, way, steps);
    }

    /** Guesses from the research notes, to be replaced by what turns out to sound right. */
    private static Way choose(Genre from, Genre to, double bpm) {
        final Scale before = from.scales().getFirst();
        final Scale after = to.scales().getFirst();
        // Two drummers who don't line up are only noise
        final Way apart = from.drummed() && to.drummed() ? Way.SEGUE : Way.CROSSFADE;
        if (from.beats() != to.beats() || !before.inTuneWith(after)) {
            return apart;
        }
        if (!from.pulse() || !to.pulse()) {
            return Way.MORPH;
        }
        if (from.stepsPerBeat() != to.stepsPerBeat()) {
            // Beats cut in three trip over beats cut in four
            return apart;
        }
        final boolean theme = (from.family() == Family.THEME) != (to.family() == Family.THEME);
        return theme || ratio(bpm, to) == 0 ? Way.BRIDGE : Way.MORPH;
    }

    /**
     * Find the simple ratio that leaves the least to make up by speeding up or slowing down.
     *
     * @param bpm The tempo now.
     * @param to The genre.
     * @return What to multiply by.
     */
    static double nearestRatio(double bpm, Genre to) {
        double best = 1;
        double bestGap = Double.MAX_VALUE;
        for (double ratio : RATIOS) {
            final double tempo = bpm * ratio;
            final double held = Math.max(to.tempoLow(), Math.min(to.tempoHigh(), tempo));
            final double gap = Math.abs(Math.log(held / tempo));
            if (gap < bestGap) {
                bestGap = gap;
                best = ratio;
            }
        }
        return best;
    }

    /**
     * Find a simple ratio that brings a tempo into a genre's range.
     *
     * @param bpm The tempo now.
     * @param to The genre.
     * @return What to multiply by, or 0 if nothing simple works.
     */
    static double ratio(double bpm, Genre to) {
        for (double ratio : RATIOS) {
            final double tempo = bpm * ratio;
            if (tempo >= to.tempoLow() * (1 - STRETCH) && tempo <= to.tempoHigh() * (1 + STRETCH)) {
                return ratio;
            }
        }
        return 0;
    }
}
