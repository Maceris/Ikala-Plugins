package com.ikalagaming.converter.workbench;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.flags.InputTextFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.ui.UiFrame;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * The dialog the Files panel asks a new file's or folder's name in. Drawn each frame; {@link
 * #start} opens it.
 */
@Slf4j
public final class NewFileDialog {
    /** The popup's name. */
    private static final String POPUP = "New##files-new";

    /** Errors, when the theme has none. */
    private static final int ERROR_COLOR = Color.rgba(1.0f, 0.35f, 0.35f, 1.0f);

    /** The name box's width, in lines. */
    private static final int WIDTH_LINES = 24;

    /** Told of each file or folder made. */
    private final Consumer<Path> made;

    /** The folder to make it in, or null while closed. */
    private @Nullable Path folder;

    /** What to make. */
    private NewFiles.Kind kind = NewFiles.FOLDER;

    /** The name, as typed. */
    private final IkString name = new IkString(256);

    /** Why making it failed, or null. */
    private @Nullable String error;

    /** Whether the popup is still to be opened. */
    private boolean opening;

    /**
     * Make the dialog.
     *
     * @param made Told of each file or folder made.
     */
    public NewFileDialog(@NonNull Consumer<Path> made) {
        this.made = made;
    }

    /**
     * Ask for the name of something to make.
     *
     * @param in The folder to make it in.
     * @param what What to make.
     */
    public void start(@NonNull Path in, @NonNull NewFiles.Kind what) {
        folder = in.toAbsolutePath().normalize();
        kind = what;
        name.set("", true);
        error = null;
        opening = true;
    }

    /**
     * Draw the dialog while it is open.
     *
     * @param frame The current frame.
     */
    public void draw(@NonNull UiFrame frame) {
        final Path in = folder;
        if (in == null) {
            return;
        }
        if (opening) {
            IkGui.openPopup(POPUP);
            opening = false;
        }
        if (!IkGui.beginPopupModal(POPUP, WindowFlags.ALWAYS_AUTO_RESIZE)) {
            folder = null;
            return;
        }
        IkGui.textUnformatted(
                "New " + kind.title().toLowerCase(Locale.ROOT) + " in " + in.getFileName());
        if (IkGui.isWindowAppearing()) {
            IkGui.setKeyboardFocusHere();
        }
        IkGui.setNextItemWidth(IkGui.getFontSize() * WIDTH_LINES);
        final boolean entered =
                IkGui.inputText("##new-name", name, InputTextFlags.ENTER_RETURNS_TRUE);
        final String typed = name.get();
        final String problem = NewFiles.problem(in, kind, typed);
        if (!kind.suffix().isEmpty() && problem == null) {
            IkGui.textDisabled(kind.fileName(typed));
        }
        final String shown = error != null ? error : typed.isBlank() ? null : problem;
        if (shown != null) {
            IkGui.textColored(frame.theme().color("converter.error", ERROR_COLOR), shown);
        }
        IkGui.beginDisabled(problem != null);
        final boolean clicked = IkGui.button("Make");
        IkGui.endDisabled();
        IkGui.sameLine();
        final boolean cancelled = IkGui.button("Cancel") || IkGui.isKeyPressed(Key.ESCAPE, false);
        if (cancelled) {
            folder = null;
            IkGui.closeCurrentPopup();
        } else if (clicked || entered && problem == null) {
            try {
                final Path path = NewFiles.make(in, kind, typed);
                log.info("Made {}", path);
                folder = null;
                IkGui.closeCurrentPopup();
                frame.fire(() -> made.accept(path));
            } catch (IOException e) {
                error = "Can't make it: " + e.getMessage();
            }
        }
        IkGui.endPopup();
    }
}
