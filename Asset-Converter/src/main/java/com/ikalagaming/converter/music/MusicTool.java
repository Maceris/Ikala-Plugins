package com.ikalagaming.converter.music;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.gui.WindowManager;
import com.ikalagaming.plugins.PluginManager;

import lombok.NonNull;

/**
 * Offers the music window when Ikala-Music is there. It is a soft dependency, so nothing that names
 * its classes is touched unless it is running.
 */
public final class MusicTool {
    /** The tool's ID, for scripts and menus. */
    public static final String TOOL_ID = "music";

    /** What people see it called. */
    public static final String LABEL = "Music";

    /** The plugin that makes music. */
    private static final String MUSIC_PLUGIN = "Ikala-Music";

    private MusicTool() {}

    /**
     * Whether music can be made.
     *
     * @return True if Ikala-Music is loaded and running.
     */
    public static boolean available() {
        return PluginManager.getExistingInstance()
                .map(manager -> manager.isEnabled(MUSIC_PLUGIN))
                .orElse(false);
    }

    /**
     * Show the window. Only call this when music is {@link #available()}.
     *
     * @param windows Where it is shown.
     */
    public static void open(@NonNull WindowManager windows) {
        windows.setVisible(MusicWindow.WINDOW_NAME, true);
    }

    /**
     * Add the window, hidden, and list it with the other tools.
     *
     * @param graphics What it belongs to.
     * @param windows Where it is shown.
     */
    public static void install(@NonNull GraphicsContext graphics, @NonNull WindowManager windows) {
        if (!available()) {
            return;
        }
        windows.addWindow(
                graphics,
                MusicWindow.WINDOW_NAME,
                new MusicWindow(() -> windows.setVisible(MusicWindow.WINDOW_NAME, false)));
        graphics.ui().registerTool(TOOL_ID, LABEL, () -> open(windows));
    }
}
