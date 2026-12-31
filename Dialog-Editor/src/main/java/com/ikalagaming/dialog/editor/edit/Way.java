package com.ikalagaming.dialog.editor.edit;

import lombok.NonNull;

/**
 * Where something leads.
 *
 * @param test What has to be true for it, as the file says it, or null if nothing.
 * @param go The line, as the file says it.
 */
public record Way(String test, @NonNull String go) {}
