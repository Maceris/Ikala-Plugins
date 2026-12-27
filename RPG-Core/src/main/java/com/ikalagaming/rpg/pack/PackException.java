package com.ikalagaming.rpg.pack;

import lombok.Getter;
import lombok.NonNull;

import java.util.List;
import java.util.stream.Collectors;

/** Packs that can't be used, and why. */
@Getter
public class PackException extends Exception {
    private static final long serialVersionUID = 1L;

    /**
     * What is wrong.
     *
     * @return The problems, all of them errors.
     */
    private final transient List<Problem> problems;

    /**
     * Packs that can't be used.
     *
     * @param problems What is wrong.
     */
    public PackException(@NonNull List<Problem> problems) {
        super(problems.stream().map(Problem::toString).collect(Collectors.joining("\n")));
        this.problems = List.copyOf(problems);
    }
}
