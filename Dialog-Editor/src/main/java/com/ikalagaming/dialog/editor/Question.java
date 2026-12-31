package com.ikalagaming.dialog.editor;

import lombok.NonNull;

/**
 * Something that conditions can ask.
 *
 * @param text How it is written.
 * @param help What it asks.
 */
public record Question(@NonNull String text, @NonNull String help) {}
