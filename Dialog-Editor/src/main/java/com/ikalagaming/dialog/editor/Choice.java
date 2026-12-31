package com.ikalagaming.dialog.editor;

import lombok.NonNull;

/**
 * Something to pick from a list.
 *
 * @param value What files say for it.
 * @param label What it is called.
 */
public record Choice(@NonNull String value, @NonNull String label) {
    /**
     * Something that is called what files say.
     *
     * @param value What files say.
     * @return The choice.
     */
    public static Choice of(@NonNull String value) {
        return new Choice(value, value);
    }
}
