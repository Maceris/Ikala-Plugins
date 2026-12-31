package com.ikalagaming.dialog.editor;

import lombok.NonNull;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * A kind of thing that can come of what is said, with fields to fill in.
 *
 * @param label What it is called.
 * @param help What it does.
 * @param fields What has to be said about it.
 * @param write Makes what the file says from the values of the fields, in the same order.
 * @param read Finds the values in what a file says, or null if it isn't this kind, or says more
 *     than there are fields for.
 */
public record EffectKind(
        @NonNull String label,
        @NonNull String help,
        @NonNull List<Part> fields,
        @NonNull Function<List<String>, Map<String, Object>> write,
        @NonNull Function<Map<String, Object>, List<String>> read) {

    /** Makes the list unchangeable. */
    public EffectKind {
        fields = List.copyOf(fields);
    }

    /**
     * A field.
     *
     * @param label What it is called.
     * @param choices What to pick from, as {@link Project#choices} calls it, or null if anything
     *     can be typed.
     * @param usual What it is until somebody changes it. If there are choices and this is empty, it
     *     is the first.
     */
    public record Part(@NonNull String label, String choices, @NonNull String usual) {}
}
