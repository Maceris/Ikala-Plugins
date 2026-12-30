package com.ikalagaming.dialog;

import lombok.NonNull;

/** Hears what is wrong with dialogs. */
@FunctionalInterface
public interface Told {

    /**
     * Note a problem.
     *
     * @param dialog The ID of the dialog.
     * @param field The field, or empty if it is about the whole dialog.
     * @param isError Whether the dialog can't be used until it is fixed.
     * @param message What is wrong and how to fix it.
     */
    void tell(
            @NonNull String dialog,
            @NonNull String field,
            boolean isError,
            @NonNull String message);

    /**
     * Note something that keeps the dialog from being used.
     *
     * @param dialog The ID of the dialog.
     * @param field The field, or empty.
     * @param key The key of the message.
     * @param args The values for the message.
     */
    default void error(
            @NonNull String dialog, @NonNull String field, @NonNull String key, Object... args) {
        tell(dialog, field, true, DialogStrings.format(key, args));
    }

    /**
     * Note something that is probably a mistake.
     *
     * @param dialog The ID of the dialog.
     * @param field The field, or empty.
     * @param key The key of the message.
     * @param args The values for the message.
     */
    default void warn(
            @NonNull String dialog, @NonNull String field, @NonNull String key, Object... args) {
        tell(dialog, field, false, DialogStrings.format(key, args));
    }
}
