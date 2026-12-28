package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.List;
import java.util.Set;

/**
 * A name in a sentence, before anyone looked what it could be.
 *
 * @param kind What it is.
 * @param nouns The nouns it could be, any of which will do.
 * @param adjectives What else has to be true of it. Of each set, one of them.
 * @param count How many there are to be, {@link #ALL}, or 0 if it doesn't say.
 * @param canCount Whether its form can say that it is several. It can't for scissors.
 * @param forms The forms it could have, or null for any.
 * @param relation How it is at a place, or null.
 * @param place The place, or null for whoever acts.
 * @param words How it was typed.
 * @param at Where it was typed.
 */
record Phrase(
        @NonNull Kind kind,
        @NonNull Set<String> nouns,
        @NonNull List<Set<String>> adjectives,
        int count,
        boolean canCount,
        Set<Form> forms,
        String relation,
        Phrase place,
        @NonNull String words,
        @NonNull Explanation.Span at) {

    /** Every one there is. */
    static final int ALL = Integer.MAX_VALUE;

    /** What a name can be. */
    enum Kind {
        /** A noun. */
        NAMED,
        /** Any thing. */
        ANY,
        /** What was mentioned last. */
        LAST,
        /** Whoever acts. */
        SELF
    }

    /**
     * This, with fewer forms.
     *
     * @param now The forms.
     * @return The changed name.
     */
    Phrase withForms(Set<Form> now) {
        return new Phrase(
                kind, nouns, adjectives, count, canCount, now, relation, place, words, at);
    }

    /**
     * This, at a place.
     *
     * @param how How it is there.
     * @param where The place, or null for whoever acts.
     * @param number How many there are to be, or 0 for as many as it says already.
     * @param typed How all of it was typed.
     * @param span Where that is.
     * @return The changed name.
     */
    Phrase at(
            @NonNull String how,
            Phrase where,
            int number,
            @NonNull String typed,
            @NonNull Explanation.Span span) {
        final int now = number == 0 ? count : number;
        return new Phrase(kind, nouns, adjectives, now, canCount, forms, how, where, typed, span);
    }
}
