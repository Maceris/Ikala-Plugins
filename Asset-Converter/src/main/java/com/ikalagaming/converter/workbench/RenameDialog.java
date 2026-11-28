package com.ikalagaming.converter.workbench;

import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.graphics.gui.flags.InputTextFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.ui.UiFrame;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.annotation.Nullable;

/**
 * The dialog a rename or move asks in: the file's new path under its root, what will be moved and
 * rewritten, what may break, and why it can't be done if it can't. Renames aren't on the undo
 * stack, so it asks first. Drawn each frame; {@link #start} opens it.
 */
@Slf4j
public final class RenameDialog {
    /** The popup's name. */
    private static final String POPUP = "Rename##asset-rename";

    /** The most rewritten files listed. */
    private static final int MAX_LISTED = 200;

    /** The list's height, in lines. */
    private static final int LIST_LINES = 12;

    /** Errors, when the theme has none. */
    private static final int ERROR_COLOR = Color.rgba(1.0f, 0.35f, 0.35f, 1.0f);

    /** Warnings, when the theme has none. */
    private static final int WARNING_COLOR = Color.rgba(1.0f, 0.85f, 0.3f, 1.0f);

    /** The index. */
    private final Supplier<AssetIndex.Snapshot> index;

    /** Whether a file has edits not saved. */
    private final Predicate<Path> unsaved;

    /** Told of each rename done, after its files are written. */
    private final Consumer<Renames.Plan> renamed;

    /** The file being renamed, or null while closed. */
    @Getter private @Nullable Path file;

    /** Its root's folder. */
    private @Nullable Path root;

    /** The new path, relative to the root, as typed. */
    private final IkString name = new IkString(512);

    /** The path the plan was made for. */
    private @Nullable String planned;

    /** The plan for the typed path. */
    @Getter private @Nullable Renames.Plan plan;

    /** Why applying failed, or null. */
    private @Nullable String error;

    /** Whether the popup is still to be opened. */
    private boolean opening;

    /** Whether the popup was opened and not yet closed. */
    private boolean shown;

    /** Counts names set from outside the text box, which each get a text box of their own. */
    private int generation;

    /** Whether the text box takes the keyboard on the next frame. */
    private boolean focus;

    /**
     * Make the dialog.
     *
     * @param index The index.
     * @param unsaved Whether a file has edits not saved.
     * @param renamed Told of each rename done.
     */
    public RenameDialog(
            @NonNull Supplier<AssetIndex.Snapshot> index,
            @NonNull Predicate<Path> unsaved,
            @NonNull Consumer<Renames.Plan> renamed) {
        this.index = index;
        this.unsaved = unsaved;
        this.renamed = renamed;
    }

    /**
     * Ask to rename a file.
     *
     * @param renaming The file.
     */
    public void start(@NonNull Path renaming) {
        start(renaming, null);
    }

    /**
     * Ask to rename a file, or move it to a folder keeping its name.
     *
     * @param renaming The file.
     * @param folder The folder to move it to, or null to keep its folder.
     */
    public void start(@NonNull Path renaming, @Nullable Path folder) {
        final Path normal = renaming.toAbsolutePath().normalize();
        final AssetIndex.Snapshot snapshot = index.get();
        final AssetIndex.Entry entry = snapshot.entry(normal);
        if (entry == null) {
            log.warn("Can't rename {}, it isn't indexed", normal.getFileName());
            return;
        }
        file = normal;
        root = snapshot.roots().get(entry.root()).folder();
        final Path target =
                folder == null
                        ? normal
                        : folder.toAbsolutePath().normalize().resolve(normal.getFileName());
        setName(root.relativize(target).toString().replace('\\', '/'));
        error = null;
        opening = true;
    }

    /**
     * Type a new path, relative to the file's root.
     *
     * @param text The path.
     */
    public void setName(@NonNull String text) {
        name.set(text, true);
        planned = null;
        // A text box being typed in keeps its own copy, so a new one takes the new text
        ++generation;
        focus = true;
    }

    /** Close without renaming. */
    public void cancel() {
        file = null;
        plan = null;
        planned = null;
        error = null;
    }

    /**
     * Rename as planned, if it can be.
     *
     * @return Whether it was done.
     */
    public boolean confirm() {
        final Renames.Plan done = apply();
        if (done != null) {
            renamed.accept(done);
        }
        return done != null;
    }

    /**
     * Rename as planned, if it can be, and close.
     *
     * @return The plan done, or null if it wasn't.
     */
    private @Nullable Renames.Plan apply() {
        final Renames.Plan now = currentPlan();
        if (now == null || !now.canApply()) {
            return null;
        }
        try {
            Renames.apply(now);
        } catch (IOException | RuntimeException e) {
            error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.warn("Rename failed: {}", error);
            return null;
        }
        log.info(
                "Renamed {} to {}, rewrote {} files, moved {}",
                now.file().getFileName(),
                now.target().getFileName(),
                now.changes().size(),
                now.moves().size());
        cancel();
        return now;
    }

    /**
     * The plan for the typed path, made again when the path changes.
     *
     * @return The plan, or null while closed.
     */
    public @Nullable Renames.Plan currentPlan() {
        final Path renaming = file;
        final Path folder = root;
        if (renaming == null || folder == null) {
            return null;
        }
        final String text = name.get().trim();
        if (!text.equals(planned)) {
            planned = text;
            Path target;
            try {
                target = folder.resolve(text).toAbsolutePath().normalize();
            } catch (InvalidPathException e) {
                target = renaming;
            }
            plan = Renames.plan(index.get(), renaming, target, unsaved);
        }
        return plan;
    }

    /**
     * Draw the dialog while it is open. Each frame.
     *
     * @param frame The current frame.
     */
    public void draw(@NonNull UiFrame frame) {
        if (file == null) {
            // Confirmed or cancelled outside the dialog, as a script does: close it too
            if (shown && IkGui.beginPopupModal(POPUP, WindowFlags.ALWAYS_AUTO_RESIZE)) {
                IkGui.closeCurrentPopup();
                IkGui.endPopup();
            }
            shown = false;
            return;
        }
        if (opening) {
            IkGui.openPopup(POPUP);
            opening = false;
            shown = true;
        }
        if (!IkGui.beginPopupModal(POPUP, WindowFlags.ALWAYS_AUTO_RESIZE)) {
            // Closed some other way
            cancel();
            return;
        }
        final int errorColor = frame.theme().color("converter.error", ERROR_COLOR);
        final int warningColor = frame.theme().color("converter.warning", WARNING_COLOR);
        final Path folder = root;
        IkGui.textUnformatted(
                "New path under "
                        + (folder == null
                                ? "?"
                                : folder.getParent() == null
                                        ? folder.toString()
                                        : folder.getParent().getFileName()
                                                + "/"
                                                + folder.getFileName()));
        if (focus || IkGui.isWindowAppearing()) {
            IkGui.setKeyboardFocusHere();
            focus = false;
        }
        IkGui.setNextItemWidth(IkGui.getFontSize() * 30);
        final boolean entered =
                IkGui.inputText(
                        "##rename-path" + generation,
                        name,
                        InputTextFlags.ENTER_RETURNS_TRUE | InputTextFlags.AUTO_SELECT_ALL);
        final Renames.Plan now = currentPlan();
        if (now != null) {
            drawPlan(now, errorColor, warningColor);
        }
        if (error != null) {
            IkGui.textColored(errorColor, error);
        }
        final boolean can = now != null && now.canApply();
        IkGui.beginDisabled(!can);
        final boolean clicked = IkGui.button("Rename");
        IkGui.endDisabled();
        IkGui.sameLine();
        final boolean cancelled = IkGui.button("Cancel") || IkGui.isKeyPressed(Key.ESCAPE, false);
        if ((clicked || entered && can) && !cancelled) {
            final Renames.Plan done = apply();
            if (done != null) {
                IkGui.closeCurrentPopup();
                frame.fire(() -> renamed.accept(done));
            }
        } else if (cancelled) {
            cancel();
            IkGui.closeCurrentPopup();
        }
        IkGui.endPopup();
    }

    /**
     * Draw what a plan does.
     *
     * @param now The plan.
     * @param errorColor Refusals' color.
     * @param warningColor Warnings' color.
     */
    private void drawPlan(Renames.Plan now, int errorColor, int warningColor) {
        for (String refusal : now.refusals()) {
            IkGui.textColored(errorColor, refusal);
        }
        if (!now.canApply()) {
            return;
        }
        for (String warning : now.warnings()) {
            IkGui.textColored(warningColor, warning);
        }
        final int listed = now.moves().size() + now.changes().size();
        IkGui.textUnformatted(
                "Moves "
                        + now.moves().size()
                        + (now.moves().size() == 1 ? " file" : " files")
                        + " and rewrites "
                        + now.changes().size()
                        + (now.changes().size() == 1 ? " file" : " files")
                        + ". It can't be undone, and clears the undo history.");
        final float height =
                Math.min(listed + 1, LIST_LINES) * IkGui.getTextLineHeightWithSpacing();
        if (IkGui.beginChild("rename-list", IkGui.getFontSize() * 40, height, ChildFlags.BORDERS)) {
            int shown = 0;
            for (Renames.Move move : now.moves()) {
                IkGui.textUnformatted(
                        "Move " + relative(move.from()) + " to " + relative(move.to()));
                ++shown;
            }
            for (Renames.Change change : now.changes()) {
                if (shown++ >= MAX_LISTED) {
                    IkGui.textDisabled("...");
                    break;
                }
                IkGui.textUnformatted("Rewrite " + relative(change.file()));
                if (IkGui.isItemHovered()) {
                    IkGui.setTooltip(String.join("\n", change.what()));
                }
            }
        }
        IkGui.endChild();
    }

    /**
     * A path under the root, for the list.
     *
     * @param path The path.
     * @return It relative to the root, or its name if it is elsewhere.
     */
    private String relative(Path path) {
        final Path folder = root;
        return folder != null && path.startsWith(folder)
                ? folder.relativize(path).toString().replace('\\', '/')
                : path.getFileName().toString();
    }
}
