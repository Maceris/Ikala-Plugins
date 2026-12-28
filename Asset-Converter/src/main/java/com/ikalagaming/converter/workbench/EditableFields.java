package com.ikalagaming.converter.workbench;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.flags.InputTextFlags;
import com.ikalagaming.graphics.ui.graph.GraphEditor;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * Text fields that keep what is typed in them until they are left or Enter is pressed, and show
 * their value, however it changed, the rest of the time.
 */
@RequiredArgsConstructor
final class EditableFields {
    /** How tall a field of several lines is. */
    private static final float MULTILINE_HEIGHT = 80;

    /** How much text a field starts with room for. */
    private final int capacity;

    /** Each field's text, by key. */
    private final Map<String, IkString> texts = new HashMap<>();

    /** The field being typed in, or null. */
    private @Nullable String active;

    /** Forget every field's text, as when another file is opened. */
    void clear() {
        texts.clear();
    }

    /**
     * Start a row of a two-column table with a label, ready for its field.
     *
     * @param label The label.
     * @param help What it is for, shown as a tooltip, or null for none.
     */
    static void row(@NonNull String label, @Nullable String help) {
        IkGui.tableNextRow();
        IkGui.tableNextColumn();
        IkGui.textUnformatted(label);
        GraphEditor.itemTooltip(help);
        IkGui.tableNextColumn();
    }

    /**
     * Draw a field.
     *
     * @param key Which field it is.
     * @param label A label to draw after it, or empty.
     * @param width Its width, or -1 to fill the space.
     * @param value The value it shows.
     * @param multiline Whether it is a box of several lines.
     * @param edited Gets the new text once an edit is finished.
     */
    void draw(
            @NonNull String key,
            @NonNull String label,
            float width,
            String value,
            boolean multiline,
            @NonNull Consumer<String> edited) {
        final IkString text = texts.computeIfAbsent(key, k -> new IkString(capacity));
        if (!key.equals(active) && !text.get().equals(value)) {
            // Undo, or another edit, changed it while it wasn't being typed in
            text.set(value, true);
        }
        IkGui.setNextItemWidth(width);
        final String id = label + "##" + key;
        final boolean entered =
                multiline
                        ? IkGui.inputTextMultiline(id, text, -1, MULTILINE_HEIGHT)
                        : IkGui.inputText(id, text, InputTextFlags.ENTER_RETURNS_TRUE);
        if (IkGui.isItemActive()) {
            active = key;
        } else if (key.equals(active)) {
            active = null;
        }
        if (((entered && !multiline) || IkGui.isItemDeactivatedAfterEdit())
                && !text.get().equals(value)) {
            edited.accept(text.get());
        }
    }
}
