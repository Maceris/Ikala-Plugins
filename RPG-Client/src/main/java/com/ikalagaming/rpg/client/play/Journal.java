package com.ikalagaming.rpg.client.play;

import com.ikalagaming.rpg.client.Floating;
import com.ikalagaming.rpg.client.Line;

import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** What was told and typed so far, and what floats over the map right now. For one thread. */
public final class Journal {

    /** The most lines that are kept. */
    private static final int MOST = 300;

    /** The most typed lines that are kept. */
    private static final int MOST_TYPED = 50;

    /** How long something floats, in seconds. */
    public static final double FLOAT_SECONDS = 1.8;

    /** Something that floats over the map. */
    @Getter
    @RequiredArgsConstructor
    public static final class Drifting {
        private final Floating what;

        /** How many others float over the same thing, which it keeps clear of. */
        private final int above;

        /** For how long it has been there, in seconds. */
        private double age;

        /**
         * How much of its time is over.
         *
         * @return From 0 to 1.
         */
        public double part() {
            return Math.min(1, age / FLOAT_SECONDS);
        }
    }

    private final List<Line> lines = new ArrayList<>();
    private final List<Drifting> drifting = new ArrayList<>();
    private final List<String> typed = new ArrayList<>();

    /** Which typed line is looked at, or how many there are if none is. */
    private int recalled;

    /**
     * Goes up with every line.
     *
     * @return How many there were so far.
     */
    @Getter private int count;

    /**
     * Add a line.
     *
     * @param line The line.
     */
    public void add(@NonNull Line line) {
        lines.add(line);
        ++count;
        if (lines.size() > MOST) {
            lines.removeFirst();
        }
    }

    /**
     * Have something float for a while.
     *
     * @param what What.
     */
    public void show(@NonNull Floating what) {
        final int above =
                (int)
                        drifting.stream()
                                .filter(one -> one.what.thing().equals(what.thing()))
                                .count();
        drifting.add(new Drifting(what, above));
    }

    /**
     * Go on.
     *
     * @param seconds How long it has been.
     */
    public void update(double seconds) {
        if (drifting.isEmpty()) {
            return;
        }
        drifting.forEach(one -> one.age += seconds);
        drifting.removeIf(one -> one.age >= FLOAT_SECONDS);
    }

    /**
     * What was told.
     *
     * @return The lines, the oldest first.
     */
    public List<Line> lines() {
        return Collections.unmodifiableList(lines);
    }

    /**
     * What floats now.
     *
     * @return The words and numbers.
     */
    public List<Drifting> drifting() {
        return Collections.unmodifiableList(drifting);
    }

    /**
     * Remember something typed.
     *
     * @param text What.
     */
    public void typed(@NonNull String text) {
        // The same twice in a row is enough once
        if (typed.isEmpty() || !typed.getLast().equals(text)) {
            typed.add(text);
        }
        if (typed.size() > MOST_TYPED) {
            typed.removeFirst();
        }
        recalled = typed.size();
    }

    /**
     * Look at another typed line.
     *
     * @param steps How many further back, less than 0 for later ones.
     * @return The line, or nothing after the last.
     */
    public String recall(int steps) {
        recalled = Math.clamp(recalled - (long) steps, 0, typed.size());
        return recalled == typed.size() ? "" : typed.get(recalled);
    }
}
