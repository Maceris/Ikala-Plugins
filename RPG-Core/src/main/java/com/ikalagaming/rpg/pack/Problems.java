package com.ikalagaming.rpg.pack;

import lombok.NonNull;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** The problems found while reading or checking packs, each once, in the order they were found. */
public final class Problems {

    /** What was found. */
    private final Set<Problem> found = new LinkedHashSet<>();

    /**
     * Note a problem.
     *
     * @param file The file it is in.
     * @param field The field, or empty if it is about the whole file.
     * @param kind What is wrong.
     * @param args The values for the kind's message.
     */
    public void add(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull ProblemKind kind,
            Object... args) {
        add(file.name(), field, kind, args);
    }

    /**
     * Note a problem.
     *
     * @param file What to call the file it is in.
     * @param field The field, or empty if it is about the whole file.
     * @param kind What is wrong.
     * @param args The values for the kind's message.
     */
    public void add(
            @NonNull String file,
            @NonNull String field,
            @NonNull ProblemKind kind,
            Object... args) {
        found.add(
                new Problem(file, field, kind, Arrays.stream(args).map(String::valueOf).toList()));
    }

    /**
     * Take over another list's problems.
     *
     * @param other The other list.
     */
    public void addAll(@NonNull Problems other) {
        found.addAll(other.found);
    }

    /**
     * Everything found.
     *
     * @return The problems.
     */
    public List<Problem> all() {
        return List.copyOf(found);
    }

    /**
     * The problems that keep a pack from being used.
     *
     * @return The errors.
     */
    public List<Problem> errors() {
        return found.stream().filter(Problem::isError).toList();
    }
}
