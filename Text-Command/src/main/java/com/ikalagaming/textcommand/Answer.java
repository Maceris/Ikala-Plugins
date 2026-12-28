package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.List;

/**
 * What came of understanding something.
 *
 * @param <T> What the game calls things.
 */
public sealed interface Answer<T> {

    /**
     * It is clear what to do.
     *
     * @param who Who is to do it, or null for nobody in particular.
     * @param orders What, one after the other.
     * @param mentioned What "it" could mean next, the most likely first.
     */
    record Understood<T>(T who, @NonNull List<Order<T>> orders, @NonNull List<List<T>> mentioned)
            implements Answer<T> {
        /** Makes the lists unchangeable. */
        public Understood {
            orders = List.copyOf(orders);
            mentioned = mentioned.stream().map(List::copyOf).toList();
        }
    }

    /** Why something isn't clear. */
    enum Reason {
        /** Something that has to be said wasn't, or there is nothing that would do. */
        MISSING,
        /** It could be one of several, and it matters which. */
        WHICH,
        /** They know of nothing by that name. */
        NOTHING_CALLED,
        /** "It" can't mean anything, since nothing was mentioned. */
        NOTHING_MENTIONED,
        /** Someone was told to do something who doesn't take orders. */
        NOT_THEIRS
    }

    /**
     * All of the words are clear, but not what they mean here.
     *
     * @param reason Why not.
     * @param action The ID of the action, or null if it is about whom to tell.
     * @param role The action's role that isn't clear, or null.
     * @param words How it was typed, or empty if it wasn't.
     * @param options What it could be.
     */
    record Unclear<T>(
            @NonNull Reason reason,
            String action,
            String role,
            @NonNull String words,
            @NonNull List<T> options)
            implements Answer<T> {
        /** Makes the list unchangeable. */
        public Unclear {
            options = List.copyOf(options);
        }
    }

    /**
     * There is something in it that isn't a word anyone taught the language.
     *
     * @param words How it was typed.
     */
    record Unknown<T>(@NonNull String words) implements Answer<T> {}

    /** All of its words are known, but they make no sentence. */
    record Senseless<T>() implements Answer<T> {}
}
