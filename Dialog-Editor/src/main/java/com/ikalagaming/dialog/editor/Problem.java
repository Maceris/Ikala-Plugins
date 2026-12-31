package com.ikalagaming.dialog.editor;

import lombok.NonNull;

/**
 * Something wrong with the files of a game.
 *
 * @param dialog The ID of the conversation it is about, or null if it is about something else.
 * @param file What to call the file.
 * @param field Where in the file it is, or empty.
 * @param isError Whether the game can't be played until it is fixed.
 * @param message What is wrong.
 */
public record Problem(
        String dialog,
        @NonNull String file,
        @NonNull String field,
        boolean isError,
        @NonNull String message) {}
