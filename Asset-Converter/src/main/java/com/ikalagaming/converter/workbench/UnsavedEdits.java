package com.ikalagaming.converter.workbench;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.flags.HoveredFlags;
import com.ikalagaming.graphics.ui.UiFrame;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;
import javax.annotation.Nullable;

/**
 * The edits not saved in the workbench's editors: which files have them, saving, dropping and
 * undoing them, and asking what to do with them before going back or opening something that would
 * replace them.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class UnsavedEdits {
    /** The workbench. */
    private final Workbench workbench;

    /** Whether Back was pressed with files unsaved, so the toolbar asks what to do with them. */
    @Getter private boolean leaving;

    /**
     * An open that would drop an editor's edits, waiting while the toolbar asks whether to save
     * them first.
     *
     * @param name What has the edits, for the question.
     * @param save Saves them, and says whether it could.
     * @param discard Drops edits kept apart from what the open replaces, like shared values. Only
     *     this editor's own, since the question names no others.
     * @param go The open.
     */
    private record Replacing(String name, BooleanSupplier save, Runnable discard, Runnable go) {}

    /** The open waiting on what to do with the edits it would drop, or null. */
    private @Nullable Replacing replacing;

    /** The files not saved, as the toolbar last found them. */
    @Getter private java.util.Set<Path> unsavedShown = java.util.Set.of();

    /**
     * Run an open that replaces the model graph, first asking what to do with its edits.
     *
     * @param go The open.
     */
    void replacingModelGraph(@NonNull Runnable go) {
        if (!workbench.getModelGraphTool().getHistory().isDirty()) {
            go.run();
            return;
        }
        final Path edited = workbench.getModelGraphTool().getFile();
        replacing =
                new Replacing(
                        edited == null ? "The new model graph" : edited.getFileName().toString(),
                        workbench.getModelGraphTool()::saveInPlace,
                        () -> {},
                        go);
    }

    /**
     * Run an open that replaces the graph editor's graph or instance, first asking what to do with
     * its edits and its shared files' unsaved values, if it has any.
     *
     * @param go The open.
     */
    void replacingGraph(@NonNull Runnable go) {
        final boolean graphDirty = workbench.getGraphTool().getHistory().isDirty();
        final boolean sharedDirty =
                !workbench.getGraphTool().getParameterPanel().unsavedSharedFiles().isEmpty();
        if (!graphDirty && !sharedDirty) {
            go.run();
            return;
        }
        final Path edited = workbench.getGraphTool().editedFile();
        replacing =
                new Replacing(
                        !graphDirty
                                ? "Its shared files"
                                : edited == null
                                        ? "The new graph"
                                        : edited.getFileName().toString(),
                        () -> {
                            if (graphDirty && !workbench.getGraphTool().saveInPlace()) {
                                return false;
                            }
                            return workbench.getGraphTool().getParameterPanel().saveShared();
                        },
                        workbench.getGraphTool().getParameterPanel()::forgetShared,
                        go);
    }

    /**
     * Run an open that replaces the look being edited, first asking what to do with its edits and
     * its render material's, if it has any.
     *
     * @param go The open.
     */
    void replacingLook(@NonNull Runnable go) {
        final Path edited = workbench.getLookEditor().getFile();
        if (!workbench.getLookEditor().isDirty() || edited == null) {
            go.run();
            return;
        }
        replacing =
                new Replacing(
                        edited.getFileName().toString(),
                        workbench.getLookEditor()::save,
                        () -> {},
                        go);
    }

    /**
     * What the toolbar is asking about before an open, if anything.
     *
     * @return What has edits the open would drop, or null.
     */
    public @Nullable String getReplacing() {
        final Replacing waiting = replacing;
        return waiting == null ? null : waiting.name();
    }

    /**
     * Answer the toolbar's question before an open: save the edits and open, drop them and open, or
     * don't open.
     *
     * @param save True to save first, false to drop them, null to stay as it is.
     */
    public void answerReplacing(@Nullable Boolean save) {
        final Replacing waiting = replacing;
        if (waiting == null) {
            return;
        }
        if (save == null) {
            replacing = null;
            workbench.showStatus("Kept " + waiting.name() + " open");
            return;
        }
        if (save && !waiting.save().getAsBoolean()) {
            // The editor said why; the question stays
            return;
        }
        replacing = null;
        if (!save) {
            waiting.discard().run();
        }
        waiting.go().run();
    }

    /** Stop asking what to do with unsaved files, and stay in the workbench. */
    public void stay() {
        leaving = false;
    }

    /** Go back to the menu, or first ask what to do with files not saved. */
    public void goBack() {
        if (unsaved().isEmpty() && !newGraphUnsaved()) {
            leave();
        } else {
            leaving = true;
        }
    }

    /** Hide the workbench and go back to the menu. */
    private void leave() {
        leaving = false;
        workbench.leave();
    }

    /**
     * The files with edits not saved, in any editor: the Details panel's, the look's and its render
     * material's, and the graph's or instance's.
     *
     * @return The files.
     */
    public List<Path> unsaved() {
        final List<Path> details = workbench.getDetailsPanel().unsaved();
        final Path graph = workbench.getGraphTool().editedFile();
        final List<Path> shared = workbench.getGraphTool().getParameterPanel().unsavedSharedFiles();
        // Asked every frame, and mostly nothing is unsaved
        final Path modelGraph = workbench.getModelGraphTool().getFile();
        final boolean modelGraphDirty =
                modelGraph != null && workbench.getModelGraphTool().getHistory().isDirty();
        if (details.isEmpty()
                && shared.isEmpty()
                && !(workbench.getLookEditor().isDirty()
                        && workbench.getLookEditor().getFile() != null)
                && !(graph != null && workbench.getGraphTool().getHistory().isDirty())
                && !modelGraphDirty) {
            return List.of();
        }
        final java.util.Set<Path> files = new java.util.LinkedHashSet<>(details);
        if (workbench.getLookEditor().isDirty() && workbench.getLookEditor().getFile() != null) {
            files.add(workbench.getLookEditor().getFile());
        }
        if (graph != null && workbench.getGraphTool().getHistory().isDirty()) {
            files.add(graph.toAbsolutePath().normalize());
        }
        if (modelGraphDirty) {
            files.add(modelGraph);
        }
        files.addAll(shared);
        return List.copyOf(files);
    }

    /**
     * Whether a new graph, which has no file yet, has edits.
     *
     * @return True if so.
     */
    private boolean newGraphUnsaved() {
        return workbench.getGraphTool().editedFile() == null
                        && workbench.getGraphTool().getHistory().isDirty()
                || workbench.getModelGraphTool().getFile() == null
                        && workbench.getModelGraphTool().getHistory().isDirty();
    }

    /**
     * Save every file with edits, in every editor.
     *
     * @return Whether all of them were written; a new graph needs a file chosen first.
     */
    public boolean saveAll() {
        // Each writes the whole material, so one would undo the other's edits
        final java.util.Set<Path> both =
                new java.util.LinkedHashSet<>(workbench.getDetailsPanel().unsaved());
        both.retainAll(workbench.getLookEditor().unsavedMaterials());
        if (!both.isEmpty()) {
            workbench.showStatus(
                    both.iterator().next().getFileName()
                            + " is edited both in Details and in the look; save or revert one of"
                            + " them first");
            return false;
        }
        final int count = unsaved().size();
        boolean ok = workbench.getDetailsPanel().saveAll();
        if (workbench.getLookEditor().isDirty()) {
            ok &= workbench.getLookEditor().save();
        }
        if (workbench.getGraphTool().editedFile() != null
                && workbench.getGraphTool().getHistory().isDirty()) {
            ok &= workbench.getGraphTool().saveInPlace();
        }
        ok &= workbench.getGraphTool().getParameterPanel().saveShared();
        if (workbench.getModelGraphTool().getFile() != null
                && workbench.getModelGraphTool().getHistory().isDirty()) {
            ok &= workbench.getModelGraphTool().saveInPlace();
        }
        if (ok) {
            workbench.showStatus(
                    newGraphUnsaved()
                            ? "Saved " + count + " files; the new graph needs a file to save to"
                            : "Saved " + count + (count == 1 ? " file" : " files"));
        }
        return ok && !newGraphUnsaved();
    }

    /** Drop every editor's edits not saved: the files are as saved again. */
    public void discardAll() {
        workbench.getDetailsPanel().revertAll();
        if (workbench.getLookEditor().isDirty()) {
            workbench.getLookEditor().revert();
        }
        if (workbench.getGraphTool().getHistory().isDirty()) {
            workbench.getGraphTool().discard();
        }
        workbench.getGraphTool().getParameterPanel().forgetShared();
        if (workbench.getModelGraphTool().getHistory().isDirty()) {
            workbench.getModelGraphTool().discard();
        }
        workbench.showStatus("Dropped the edits not saved");
    }

    /**
     * Undo the last edit, in whichever editor it was made.
     *
     * @return Its name, or null if there was none.
     */
    public @Nullable String undo() {
        final String name = workbench.getEditHistory().undo();
        workbench.showStatus(name == null ? "Nothing to undo" : "Undid " + name);
        return name;
    }

    /**
     * Redo the last edit undone.
     *
     * @return Its name, or null if there was none.
     */
    public @Nullable String redo() {
        final String name = workbench.getEditHistory().redo();
        workbench.showStatus(name == null ? "Nothing to redo" : "Redid " + name);
        return name;
    }

    /**
     * Draw undo, redo and Save All in the toolbar, or the question Back asks, and take the
     * shortcuts every editor shares: Ctrl+Z, Ctrl+Y (or Ctrl+Shift+Z) and Ctrl+Shift+S. Each frame.
     *
     * @param frame The current frame.
     */
    void draw(@NonNull UiFrame frame) {
        final com.ikalagaming.graphics.gui.data.IkIO io = IkGui.getIO();
        if (io.keyCtrl && !io.wantTextInput) {
            if (IkGui.isKeyPressed(com.ikalagaming.graphics.gui.enums.Key.Z, false)) {
                frame.fire(io.keyShift ? this::redo : this::undo);
            } else if (IkGui.isKeyPressed(com.ikalagaming.graphics.gui.enums.Key.Y, false)) {
                frame.fire(this::redo);
            } else if (io.keyShift
                    && IkGui.isKeyPressed(com.ikalagaming.graphics.gui.enums.Key.S, false)) {
                frame.fire(this::saveAll);
            }
        }
        final List<Path> unsaved = unsaved();
        // Nothing to compare while nothing is unsaved, the usual case, so no iterator is made
        if (unsavedShown.size() != unsaved.size()
                || (!unsaved.isEmpty() && !unsavedShown.containsAll(unsaved))) {
            unsavedShown = java.util.Set.copyOf(unsaved);
        }
        final int count = unsaved.size() + (newGraphUnsaved() ? 1 : 0);
        if (leaving) {
            if (count == 0) {
                frame.fire(this::leave);
                return;
            }
            IkGui.alignTextToFramePadding();
            IkGui.textUnformatted(count + (count == 1 ? " file is" : " files are") + " not saved");
            drawUnsavedTooltip(unsaved);
            IkGui.sameLine();
            if (IkGui.button("Save all and go back")) {
                frame.fire(
                        () -> {
                            if (saveAll()) {
                                leave();
                            }
                        });
            }
            IkGui.sameLine();
            if (IkGui.button("Discard")) {
                frame.fire(
                        () -> {
                            discardAll();
                            leave();
                        });
            }
            IkGui.sameLine();
            if (IkGui.button("Stay")) {
                stay();
            }
            return;
        }
        final Replacing waiting = replacing;
        if (waiting != null) {
            IkGui.alignTextToFramePadding();
            IkGui.textUnformatted(waiting.name() + " has edits not saved");
            IkGui.sameLine();
            if (IkGui.button("Save and open")) {
                frame.fire(() -> answerReplacing(true));
            }
            IkGui.sameLine();
            if (IkGui.button("Discard and open")) {
                frame.fire(() -> answerReplacing(false));
            }
            IkGui.sameLine();
            if (IkGui.button("Cancel##replacing")) {
                frame.fire(() -> answerReplacing(null));
            }
            return;
        }
        final String undo = workbench.getEditHistory().nextUndo();
        IkGui.beginDisabled(undo == null);
        if (IkGui.button("Undo##edits")) {
            frame.fire(this::undo);
        }
        IkGui.endDisabled();
        if (IkGui.isItemHovered(HoveredFlags.ALLOW_WHEN_DISABLED)) {
            IkGui.setTooltip(undo == null ? "Nothing to undo" : "Undo " + undo + " (Ctrl+Z)");
        }
        IkGui.sameLine();
        final String redo = workbench.getEditHistory().nextRedo();
        IkGui.beginDisabled(redo == null);
        if (IkGui.button("Redo##edits")) {
            frame.fire(this::redo);
        }
        IkGui.endDisabled();
        if (IkGui.isItemHovered(HoveredFlags.ALLOW_WHEN_DISABLED)) {
            IkGui.setTooltip(redo == null ? "Nothing to redo" : "Redo " + redo + " (Ctrl+Y)");
        }
        IkGui.sameLine();
        IkGui.beginDisabled(count == 0);
        if (IkGui.button(
                count == 0 ? "Save all###saveAll" : "Save all (" + count + ")###saveAll")) {
            frame.fire(this::saveAll);
        }
        IkGui.endDisabled();
        drawUnsavedTooltip(unsaved);
    }

    /**
     * List the files not saved in a tooltip, when the last item is hovered.
     *
     * @param unsaved The files.
     */
    private void drawUnsavedTooltip(List<Path> unsaved) {
        if (!IkGui.isItemHovered(HoveredFlags.ALLOW_WHEN_DISABLED)) {
            return;
        }
        if (unsaved.isEmpty() && !newGraphUnsaved()) {
            IkGui.setTooltip("Every file is saved (Ctrl+Shift+S saves all)");
            return;
        }
        final StringBuilder text = new StringBuilder("Not saved (Ctrl+Shift+S saves all):");
        for (Path file : unsaved) {
            text.append('\n').append(file.getFileName());
        }
        if (newGraphUnsaved()) {
            text.append("\nthe new texture graph, which needs a file");
        }
        IkGui.setTooltip(text.toString());
    }
}
