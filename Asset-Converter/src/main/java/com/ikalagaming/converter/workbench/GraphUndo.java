package com.ikalagaming.converter.workbench;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.ui.UiFrame;
import com.ikalagaming.graphics.ui.graph.GraphEditor;
import com.ikalagaming.graphics.ui.graph.model.GraphHistory;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import javax.annotation.Nullable;

/**
 * Undo and redo for a node graph's edits: on their own, or on the workbench's undo stack among
 * other editors' edits.
 */
@RequiredArgsConstructor
final class GraphUndo {
    /** The graph's own history, which keeps the graphs. */
    private final @NonNull GraphHistory history;

    /** The graph's editor. */
    private final @NonNull GraphEditor editor;

    /** The workbench's undo stack, if the graph's edits go on it, else null. */
    private @Nullable EditHistory shared;

    /**
     * An edit of a graph, undone through its own history.
     *
     * @param name What it is called.
     * @param editor The graph's editor.
     */
    private record Step(String name, GraphEditor editor) implements EditHistory.Step {
        @Override
        public void undo() {
            editor.undo();
        }

        @Override
        public void redo() {
            editor.redo();
        }
    }

    /**
     * Put the graph's edits on the workbench's undo stack, which handles Ctrl+Z and Ctrl+Y.
     *
     * @param stack The workbench's undo stack.
     */
    void share(@NonNull EditHistory stack) {
        shared = stack;
        history.setOnRecord(name -> stack.push(new Step(name, editor), null, false));
        editor.setUndoKeys(false);
    }

    /** Forget the graph's edits, as when another graph is opened. */
    void clear() {
        history.clear();
        if (shared != null) {
            shared.forget(step -> step instanceof Step(var name, var of) && of == editor);
        }
    }

    /**
     * Draw the undo and redo buttons, which name the last edit in any editor on a shared stack.
     *
     * @param frame The current frame.
     */
    void drawButtons(@NonNull UiFrame frame) {
        final String undo = shared != null ? shared.nextUndo() : history.nextUndo();
        if (IkGui.button(undo == null ? "Undo" : "Undo " + undo + "###undo")) {
            frame.fire(shared != null ? shared::undo : editor::undo);
        }
        IkGui.sameLine();
        final String redo = shared != null ? shared.nextRedo() : history.nextRedo();
        if (IkGui.button(redo == null ? "Redo" : "Redo " + redo + "###redo")) {
            frame.fire(shared != null ? shared::redo : editor::redo);
        }
    }
}
