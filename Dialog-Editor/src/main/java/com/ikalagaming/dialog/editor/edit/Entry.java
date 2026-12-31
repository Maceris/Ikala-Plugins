package com.ikalagaming.dialog.editor.edit;

import com.ikalagaming.dialog.DialogReader;

import lombok.NonNull;

/**
 * A line or a reply of a conversation.
 *
 * @param isLine Whether it is a line, which others say, rather than a reply.
 * @param name What it is called in the files.
 */
public record Entry(boolean isLine, @NonNull String name) {
    /**
     * A line.
     *
     * @param name What it is called.
     * @return It.
     */
    public static Entry line(@NonNull String name) {
        return new Entry(true, name);
    }

    /**
     * A reply.
     *
     * @param name What it is called.
     * @return It.
     */
    public static Entry reply(@NonNull String name) {
        return new Entry(false, name);
    }

    /**
     * What its file has it under.
     *
     * @return The key.
     */
    public String section() {
        return isLine ? DialogReader.KEY_LINES : DialogReader.KEY_REPLIES;
    }
}
