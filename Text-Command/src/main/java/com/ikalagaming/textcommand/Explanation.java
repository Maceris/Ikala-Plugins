package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.List;

/**
 * How something was understood, for whoever teaches a language its words.
 *
 * @param text What was typed, evened out.
 * @param words Every word in it.
 * @param readings Every way to understand it, the best first.
 * @param readTo How far any sentence could be read, for finding out what is wrong if there is none.
 * @param answer What came of it.
 * @param <T> What the game calls things.
 */
public record Explanation<T>(
        @NonNull String text,
        @NonNull List<Word> words,
        @NonNull List<Reading<T>> readings,
        int readTo,
        @NonNull Answer<T> answer) {

    /**
     * A part of what was typed.
     *
     * @param at Where it starts.
     * @param end Where it ends.
     */
    public record Span(int at, int end) {}

    /**
     * A word that was found, whether or not it was used.
     *
     * @param at Where it starts in what was typed.
     * @param word How it was typed.
     * @param use What it is for.
     */
    public record Word(int at, @NonNull String word, @NonNull String use) {}

    /**
     * One way to understand it.
     *
     * @param answer What it would mean.
     * @param cost How unlikely that is. The least wins.
     * @param steps How each thing to do was understood.
     */
    public record Reading<T>(@NonNull Answer<T> answer, int cost, @NonNull List<Step<T>> steps) {
        /** Makes the list unchangeable. */
        public Reading {
            steps = List.copyOf(steps);
        }
    }

    /**
     * How one thing to do was understood.
     *
     * @param action The ID of the action.
     * @param said Where the verb was typed, in as many pieces as it has.
     * @param words What its words cost: one for each, and more for an unusual sentence.
     * @param choices What its names mean, in the order they were worked out.
     * @param against What it costs that something speaks against all of it together.
     * @param objections What does, if the game tells.
     */
    public record Step<T>(
            @NonNull String action,
            @NonNull List<Span> said,
            int words,
            @NonNull List<Choice<T>> choices,
            int against,
            @NonNull List<String> objections) {
        /** Makes the lists unchangeable. */
        public Step {
            said = List.copyOf(said);
            choices = List.copyOf(choices);
            objections = List.copyOf(objections);
        }

        /**
         * What all of it costs.
         *
         * @return The sum of its parts.
         */
        public int cost() {
            return words + against + choices.stream().mapToInt(Choice::cost).sum();
        }
    }

    /**
     * How it was worked out what a name means, or something nobody mentioned.
     *
     * @param role The role in the action, or {@link Language#FROM} for where the object is taken
     *     from, which only helps to tell what is meant.
     * @param at Where the name was typed, or null if it wasn't.
     * @param why What decided.
     * @param cost How unlikely that made it.
     * @param options Everything it could have been, the best first.
     */
    public record Choice<T>(
            @NonNull String role,
            Span at,
            @NonNull Why why,
            int cost,
            @NonNull List<Option<T>> options) {
        /** Makes the list unchangeable. */
        public Choice {
            options = List.copyOf(options);
        }
    }

    /**
     * Something a name could have meant.
     *
     * @param thing The thing.
     * @param isChosen Whether it does.
     * @param miss What rules it out, or null if nothing does.
     * @param against How much speaks against it.
     * @param objections What does, if the game tells.
     */
    public record Option<T>(
            @NonNull T thing,
            boolean isChosen,
            Miss miss,
            int against,
            @NonNull List<String> objections) {
        /** Makes the list unchangeable. */
        public Option {
            objections = List.copyOf(objections);
        }
    }

    /** What decided between options. */
    public enum Why {
        /** There is only one. */
        ONLY,
        /** Less speaks against it than against the others. */
        SENSIBLE,
        /** It was mentioned before. */
        MENTIONED,
        /** Whoever acts has it on them. */
        IN_HAND,
        /** The options are as good as each other, so it is the closest. */
        CLOSEST,
        /** That many were asked for. */
        COUNTED,
        /** All that make sense were asked for. */
        ALL,
        /** It is a word for what was mentioned last. */
        LAST,
        /** It is a word for whoever acts. */
        SELF,
        /** Nothing did, so it is asked. */
        ASKED,
        /** There is nothing to choose from. */
        NOTHING
    }

    /** What rules something out that is called the right name, or could have been filled in. */
    public enum Miss {
        /** An adjective isn't true of it. */
        ADJECTIVE,
        /** It isn't at the place that was said. */
        PLACE,
        /** It isn't where it would be taken from. */
        FROM,
        /** More speaks against it than if nothing was filled in at all. */
        UNFIT
    }

    /** Makes the lists unchangeable. */
    public Explanation {
        words = List.copyOf(words);
        readings = List.copyOf(readings);
    }

    /**
     * Whether the best way to understand it is no better than another, so that only the order of
     * files decides.
     *
     * @return True if so, which more or other words should change.
     */
    public boolean isTied() {
        return readings.size() > 1 && readings.getFirst().cost() == readings.get(1).cost();
    }
}
