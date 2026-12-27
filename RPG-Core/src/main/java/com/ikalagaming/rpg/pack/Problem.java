package com.ikalagaming.rpg.pack;

import com.ikalagaming.rpg.RpgStrings;

import lombok.NonNull;

import java.util.List;

/**
 * Something wrong in a pack.
 *
 * @param file The file it is in, like {@code tavern/maps/taproom.yml}.
 * @param field The field, like {@code things.mug_1.on}, or empty if it is about the whole file.
 * @param kind What is wrong.
 * @param args The values for the kind's message.
 */
public record Problem(
        @NonNull String file,
        @NonNull String field,
        @NonNull ProblemKind kind,
        @NonNull List<String> args) {

    /** Makes the arguments unchangeable. */
    public Problem {
        args = List.copyOf(args);
    }

    /**
     * Whether the pack can't be used until it is fixed.
     *
     * @return True for an error, false for a warning.
     */
    public boolean isError() {
        return kind.isError();
    }

    /**
     * What is wrong and how to fix it, without where it is.
     *
     * @return The message.
     */
    public String message() {
        return RpgStrings.format(kind.name(), args.toArray());
    }

    @Override
    public String toString() {
        return RpgStrings.format(
                isError() ? "PROBLEM_ERROR" : "PROBLEM_WARNING",
                field.isEmpty() ? file : RpgStrings.format("PROBLEM_FIELD", file, field),
                message());
    }
}
