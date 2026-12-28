package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * One form a word has, written like {@code m.acc}. What the features in it mean is up to the
 * language. All that is known here is that the words of a name have to share a form.
 *
 * @param features What is true of it, such as {@code m} and {@code acc}.
 */
record Form(@NonNull Set<String> features) {

    /** What is between features. */
    private static final Pattern SEPARATOR = Pattern.compile("\\.");

    /** Makes the set unchangeable. */
    Form {
        features = Set.copyOf(features);
    }

    /**
     * Read a form.
     *
     * @param text The features with dots between them.
     * @return The form.
     */
    static Form of(@NonNull String text) {
        return new Form(Set.copyOf(new HashSet<>(List.of(SEPARATOR.split(text)))));
    }

    /**
     * Read forms.
     *
     * @param texts The forms.
     * @return The forms, or null if there are none, which means that the word goes with any.
     */
    static Set<Form> of(@NonNull Collection<String> texts) {
        final Set<Form> out = new HashSet<>();
        texts.forEach(text -> out.add(of(text)));
        return out.isEmpty() ? null : Set.copyOf(out);
    }

    /**
     * Whether everything asked for is true of it.
     *
     * @param wanted The features.
     * @return True if it is.
     */
    boolean has(@NonNull Form wanted) {
        return features.containsAll(wanted.features);
    }

    /**
     * The forms two words share.
     *
     * @param one The forms of one, or null for any.
     * @param other The forms of the other, or null for any.
     * @return The forms, empty if there are none, or null for any.
     */
    static Set<Form> shared(Set<Form> one, Set<Form> other) {
        if (one == null || other == null) {
            return one == null ? other : one;
        }
        final Set<Form> out = new HashSet<>(one);
        out.retainAll(other);
        return out;
    }

    /**
     * The forms that something is true of.
     *
     * @param forms The forms, or null for any.
     * @param wanted The features, or null if it doesn't matter.
     * @return The forms, empty if there are none, or null for any.
     */
    static Set<Form> only(Set<Form> forms, Form wanted) {
        if (forms == null || wanted == null) {
            return forms;
        }
        final Set<Form> out = new HashSet<>(forms);
        out.removeIf(form -> !form.has(wanted));
        return out;
    }
}
