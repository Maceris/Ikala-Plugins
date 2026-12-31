package com.ikalagaming.dialog.editor.edit;

import lombok.NonNull;

/**
 * Something in a conversation that leads somewhere.
 *
 * @param from The line or reply, or null for where the conversation starts.
 * @param result If it is a reply where something is tried, the way that went. Otherwise null.
 */
public record Source(Entry from, String result) {
    /** Where a conversation starts. */
    public static final Source START = new Source(null, null);

    /**
     * A line or a reply that leads somewhere.
     *
     * @param from It.
     * @return The source.
     */
    public static Source of(@NonNull Entry from) {
        return new Source(from, null);
    }
}
