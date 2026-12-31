package com.ikalagaming.dialog.editor.edit;

import lombok.NonNull;

/**
 * A row of a conversation that is written down as a script.
 *
 * @param kind What it is.
 * @param entry The line or the reply. For a way on, that is what leads there.
 * @param under The line or menu that has the reply, or null for anything else.
 * @param result For a way on after something was tried, how it went, or null.
 * @param test What has to be true for a way on, or null if nothing.
 * @param go The line that a reply or a way on leads to, if that isn't written below it, or null.
 * @param depth How far in it is.
 */
public record Row(
        @NonNull Kind kind,
        @NonNull Entry entry,
        Entry under,
        String result,
        String test,
        String go,
        int depth) {
    /** What a row can be. */
    public enum Kind {
        /** A line, with what is said. */
        LINE,
        /** Something that can be answered. */
        REPLY,
        /** One of several ways on. */
        WAY
    }
}
