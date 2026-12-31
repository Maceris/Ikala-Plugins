package com.ikalagaming.dialog.editor;

import com.ikalagaming.dialog.editor.edit.Draft;

import lombok.NonNull;

import java.util.List;

/**
 * Makes something new that conversations can name, and that is in a file of its own, such as a
 * quest.
 *
 * @param label What to call that, such as "New quest".
 * @param fields What has to be said about it.
 * @param how Writes it.
 */
public record Maker(
        @NonNull String label, @NonNull List<EffectKind.Part> fields, @NonNull How how) {

    /** Makes the list unchangeable. */
    public Maker {
        fields = List.copyOf(fields);
    }

    /** Writes something new into files. */
    @FunctionalInterface
    public interface How {
        /**
         * Write it.
         *
         * @param draft The files.
         * @param dialog The conversation it is for.
         * @param language The language of its texts.
         * @param values The values of the fields, in order.
         * @return What the file of the conversation has to say for it.
         * @throws IllegalArgumentException If it can't be made like that.
         */
        String make(
                @NonNull Draft draft,
                @NonNull String dialog,
                @NonNull String language,
                @NonNull List<String> values);
    }
}
