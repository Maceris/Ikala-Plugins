package com.ikalagaming.rpg.rules;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.SequencedMap;
import java.util.function.ObjLongConsumer;

/** Works out how likely each way is that a check can go, by going through all rolls there are. */
public final class Odds {

    /** The most rolls to go through. */
    private static final int MOST = 50_000;

    /** Hides the constructor. */
    private Odds() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /** Dice that show what they are told to, and note when they are asked for more. */
    private static final class Scripted implements Dice {
        /** What each die shows, from 1. */
        private final List<Integer> shown = new ArrayList<>();

        /** How many sides each has. */
        private final List<Integer> sides = new ArrayList<>();

        /** How many were rolled this time. */
        private int next;

        @Override
        public int roll(int count) {
            if (next == shown.size()) {
                shown.add(1);
                sides.add(count);
            }
            return shown.get(next++);
        }

        private double chance() {
            double out = 1;
            for (int count : sides) {
                out /= count;
            }
            return out;
        }

        /**
         * Go on to the next rolls that weren't tried.
         *
         * @return False if there are none left.
         */
        private boolean advance() {
            next = 0;
            while (!shown.isEmpty()) {
                final int last = shown.getLast();
                if (last < sides.getLast()) {
                    shown.set(shown.size() - 1, last + 1);
                    return true;
                }
                shown.removeLast();
                sides.removeLast();
            }
            return false;
        }
    }

    /**
     * Go through every roll of a formula.
     *
     * @param formula The formula.
     * @param scope What its names stand for.
     * @param out Told each number that can come up, with how likely that one roll is.
     * @return False if there are too many rolls.
     */
    private static boolean each(
            @NonNull Formula formula, @NonNull Scope scope, @NonNull ObjLongConsumer<Double> out) {
        final Scripted dice = new Scripted();
        int count = 0;
        do {
            final long value = formula.value(scope, dice);
            out.accept(dice.chance(), value);
            if (++count > MOST) {
                return false;
            }
        } while (dice.advance());
        return true;
    }

    /**
     * How likely each way is that a check can go.
     *
     * @param check The check.
     * @param scope What the names in it stand for, except for {@link Check#TOTAL} and {@link
     *     Check#AGAINST}.
     * @return A number from 0 to 1 for each of its degrees, in their order, or an empty map if
     *     there are too many rolls to go through.
     */
    public static SequencedMap<String, Double> of(@NonNull Check check, @NonNull Scope scope) {
        final long against = against(check, scope);
        final SequencedMap<String, Double> out = new LinkedHashMap<>();
        check.degrees().forEach(degree -> out.put(degree.name(), 0.0));
        final boolean isWhole =
                each(
                        check.total(),
                        scope,
                        (chance, total) -> {
                            final String degree = degree(check, scope, total, against);
                            out.merge(degree, chance, Double::sum);
                        });
        return isWhole ? out : new LinkedHashMap<>();
    }

    /**
     * How a check goes.
     *
     * @param check The check.
     * @param scope What the names in it stand for.
     * @param total What it came to, in thousandths.
     * @param against What that is compared with, in thousandths.
     * @return The name of the first degree that fits.
     */
    public static String degree(
            @NonNull Check check, @NonNull Scope scope, long total, long against) {
        final Scope with = new Compared(scope, total, against);
        return check.degrees().stream()
                .filter(one -> one.when() == null || one.when().isTrue(with))
                .findFirst()
                .orElseThrow()
                .name();
    }

    /**
     * What the total of a check is compared with.
     *
     * @param check The check.
     * @param scope What the names in it stand for.
     * @return The number, in thousandths.
     */
    public static long against(@NonNull Check check, @NonNull Scope scope) {
        return check.against().value(scope, Dice.MOST);
    }

    /**
     * A scope with what a check came to.
     *
     * @param scope What the other names stand for.
     * @param total The total.
     * @param against What it is compared with.
     */
    private record Compared(@NonNull Scope scope, long total, long against) implements Scope {
        @Override
        public long number(@NonNull Formula.Name name, @NonNull Dice dice) {
            if (name.role() == null && Check.TOTAL.equals(name.name())) {
                return total;
            }
            if (name.role() == null && Check.AGAINST.equals(name.name())) {
                return against;
            }
            return scope.number(name, dice);
        }

        @Override
        public boolean has(@NonNull String role, @NonNull String tag) {
            return scope.has(role, tag);
        }

        @Override
        public boolean is(@NonNull String role, @NonNull String state) {
            return scope.is(role, state);
        }

        @Override
        public boolean carries(@NonNull String holder, @NonNull String role) {
            return scope.carries(holder, role);
        }

        @Override
        public boolean holds(@NonNull String holder, @NonNull String role) {
            return scope.holds(holder, role);
        }
    }
}
