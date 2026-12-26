package com.ikalagaming.music.compose;

import com.ikalagaming.music.genre.Genre;
import com.ikalagaming.music.genre.Part;
import com.ikalagaming.music.genre.Role;
import com.ikalagaming.music.theory.Chord;
import com.ikalagaming.music.theory.Scale;

import lombok.Builder;

import java.util.List;
import java.util.Map;

/**
 * Everything needed to write a phrase's notes. Notes are written a bar at a time from this, so the
 * bars not yet played are only a draft and can be thrown away.
 */
@Builder(toBuilder = true)
record Phrase(
        long seed,
        long number,
        long firstBar,
        int bars,
        int planned,
        int beats,
        double bpm,
        double bpmGoal,
        double home,
        Scale scale,
        Theme theme,
        Treatment treatment,
        List<Chord> chords,
        int leadSpan,
        double energyFrom,
        double energyTo,
        double tension,
        boolean silent,
        boolean ending,
        boolean lift,
        boolean building,
        boolean orchestral,
        Section section,
        boolean changing,
        int formBar,
        int formBars,
        double expression,
        List<Layer> layers,
        Map<Role, Genre> sources) {
    /** The most a tempo drifts in a bar. */
    private static final double DRIFT = 0.05;

    /** How long layers' filters take to close and open again, in bars. They overlap differently. */
    private static final int[] TIDES = {32, 24, 40, 16, 48, 20, 28, 36, 32, 16};

    /**
     * The chord under a bar.
     *
     * @param bar The bar's place in the phrase.
     * @return The chord.
     */
    Chord chord(int bar) {
        return chords.get(Math.min(bar, chords.size() - 1));
    }

    /**
     * The notes in use in a bar, with any its chord borrows.
     *
     * @param bar The bar's place in the phrase.
     * @return The scale.
     */
    Scale scale(int bar) {
        return chord(bar).over(scale);
    }

    /**
     * A bar's place in the form, like the twelve bars of a blues.
     *
     * @param bar The bar's place in the phrase.
     * @return Bars since the form last started, or 0 if there is no form.
     */
    int inForm(int bar) {
        return formBars == 0 ? 0 : (formBar + bar) % formBars;
    }

    /**
     * How players push and pull the tempo: a little ahead in the middle of a phrase, and slower
     * into its end.
     *
     * @param bar The bar's place in the phrase.
     * @return What to multiply the tempo by.
     */
    double push(int bar) {
        if (expression == 0 || changing) {
            return 1;
        }
        if (bar == bars - 1) {
            return 1 - expression * (ending ? 0.35 : 0.14);
        }
        return 1 + expression * 0.06 * Math.sin(Math.PI * bar / Math.max(1, bars - 1));
    }

    /**
     * Whether a bar starts a chord.
     *
     * @param bar The bar's place in the phrase.
     * @return True on the phrase's first bar and wherever the chord changes.
     */
    boolean changes(int bar) {
        return bar == 0 || !chord(bar).equals(chord(bar - 1));
    }

    /**
     * How many bars a chord goes on for from a bar.
     *
     * @param bar The bar's place in the phrase.
     * @return The bars until it changes or the phrase ends.
     */
    int holds(int bar) {
        int next = bar + 1;
        while (next < bars && !changes(next)) {
            ++next;
        }
        return next - bar;
    }

    /**
     * A bar's energy, which slides across the phrase.
     *
     * @param bar The bar's place in the phrase.
     * @return The energy.
     */
    double energy(int bar) {
        return energyFrom + (energyTo - energyFrom) * (bar + 1) / bars;
    }

    /**
     * A bar's tempo, which drifts toward its goal.
     *
     * @param bar The bar's place in the phrase.
     * @return Beats per minute.
     */
    double tempo(int bar) {
        final double most = Math.pow(1 + DRIFT, bar + 1.0);
        return Math.max(bpm / most, Math.min(bpm * most, bpmGoal));
    }

    /**
     * How open a layer's filter is, which moves slowly all the time so a loop never sits still.
     *
     * @param layer The layer.
     * @param at Bars since the phrase started.
     * @return From 0 to 1.
     */
    double tone(Layer layer, double at) {
        final int which = layer.role().ordinal();
        final double turn = (firstBar + at) / TIDES[which] + which * 0.37;
        final double closed = 0.5 - 0.5 * Math.cos(2 * Math.PI * turn);
        double tone = layer.open(at) * (1 - depth(layer) * closed);
        if (section == Section.BREAK && !layer.role().isDrum()) {
            tone *= 0.6 + 0.4 * Math.min(1, at / bars);
        }
        return Math.max(0, Math.min(1, tone));
    }

    private static double depth(Layer layer) {
        final double most =
                switch (layer.role()) {
                    case ARP -> 0.45;
                    case KEYS -> 0.35;
                    case PAD -> 0.3;
                    case BASS, HATS -> 0.15;
                    case LEAD -> 0.12;
                    default -> 0;
                };
        return switch (layer.genre().family()) {
            case LOOP -> most;
            case PROCESS -> most * 0.7;
            default -> most * 0.25;
        };
    }

    /**
     * How a role is played.
     *
     * @param role The role, which must be playing.
     * @return Its part.
     */
    Part part(Role role) {
        return sources.get(role).parts().get(role);
    }
}
