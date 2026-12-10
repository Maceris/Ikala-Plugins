package com.ikalagaming.graphics.options;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.GraphicsPlugin;
import com.ikalagaming.graphics.ui.spec.ObservableList;
import com.ikalagaming.graphics.ui.spec.SpecBindings;
import com.ikalagaming.graphics.ui.spec.SpecEvent;
import com.ikalagaming.graphics.ui.spec.SpecInstance;
import com.ikalagaming.graphics.ui.spec.SpecLoader;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.ResourceBundle;

/**
 * The Graphics screen, where players choose the {@link GraphicsOptions}: each option with a list of
 * its choices. A choice takes effect at once and is saved. Any plugin's menu can open it; it is
 * owned by that plugin's graphics. Main thread only.
 */
public final class GraphicsOptionsScreen {

    /** The screen's surface. */
    public static final String SURFACE_ID = "graphics/options";

    /** The spec, in the Graphics plugin's resources. */
    private static final String SPEC = "/ui/graphics_options.yml";

    /**
     * A line in the list: an option.
     *
     * @param id The option's ID.
     * @param label The option's name.
     * @param choices Its choices' names.
     * @param selected The index of the choice in use, or -1 for none of them.
     */
    public record Row(
            @NonNull String id,
            @NonNull String label,
            @NonNull List<String> choices,
            int selected) {}

    /** The graphics that own the surface. */
    private final GraphicsContext graphics;

    /** The options shown. */
    private final GraphicsOptions options;

    /** Run when the player presses Done. */
    private final Runnable onDone;

    /** The rows shown. */
    private final ObservableList<Row> rows = new ObservableList<>();

    /** What {@link #rows} holds. */
    private List<Row> current = List.of();

    /** The open screen, or null. */
    private SpecInstance instance;

    /**
     * A Graphics screen for the running graphics' options.
     *
     * @param graphics The graphics of the plugin opening it.
     * @param onDone Run after the player presses Done and the screen closes, to show the menu they
     *     came from.
     */
    public GraphicsOptionsScreen(@NonNull GraphicsContext graphics, @NonNull Runnable onDone) {
        this(graphics, GraphicsManager.getOptions(), onDone);
    }

    /**
     * A Graphics screen.
     *
     * @param graphics The graphics of the plugin opening it.
     * @param options The options to show.
     * @param onDone Run after the player presses Done and the screen closes.
     */
    GraphicsOptionsScreen(
            @NonNull GraphicsContext graphics,
            @NonNull GraphicsOptions options,
            @NonNull Runnable onDone) {
        this.graphics = graphics;
        this.options = options;
        this.onDone = onDone;
    }

    /** Show the screen. */
    public void open() {
        if (isOpen()) {
            return;
        }
        refresh();
        final ResourceBundle bundle = GraphicsPlugin.getResourceBundle();
        final SpecBindings bindings =
                new SpecBindings()
                        .list("rows", rows)
                        .handler("choose", this::choose)
                        .handler("reset-all", this::resetAll)
                        .handler("done", this::done);
        if (bundle != null) {
            bindings.bundle(bundle);
        }
        instance =
                graphics.ui()
                        .open(SpecLoader.loadResource(GraphicsOptionsScreen.class, SPEC), bindings);
    }

    /**
     * Whether the screen is showing.
     *
     * @return True if open.
     */
    public boolean isOpen() {
        return instance != null && !instance.isClosed();
    }

    /** Close the screen without running the Done callback. */
    public void close() {
        if (instance != null) {
            instance.close();
            instance = null;
        }
    }

    /**
     * The rows shown, for tests.
     *
     * @return The rows.
     */
    List<Row> rows() {
        return current;
    }

    /** Rebuild the rows from the options. */
    void refresh() {
        final List<Row> list = new ArrayList<>();
        for (GraphicsOptions.Option option : GraphicsOptions.OPTIONS) {
            final List<String> choices = new ArrayList<>();
            for (GraphicsOptions.Choice choice : option.choices()) {
                choices.add(text(choice.label()));
            }
            list.add(
                    new Row(
                            option.id(),
                            text(option.label()),
                            List.copyOf(choices),
                            option.selected(options.settings())));
        }
        current = List.copyOf(list);
        rows.set(list);
    }

    /**
     * Use the choice picked in a row's list.
     *
     * @param event The change, its value the choice's index.
     */
    void choose(@NonNull SpecEvent event) {
        if (!(event.item() instanceof Row row) || event.value() == null) {
            return;
        }
        try {
            options.choose(row.id(), Integer.parseInt(event.value().strip()));
        } catch (NumberFormatException e) {
            return;
        }
        refresh();
    }

    /** Put every option back on its default. */
    private void resetAll() {
        options.resetAll();
        refresh();
    }

    /** Close and go back. */
    private void done() {
        close();
        onDone.run();
    }

    /**
     * A string from the Graphics plugin's bundle.
     *
     * @param key The key.
     * @return The string.
     */
    private static String text(@NonNull String key) {
        return SafeResourceLoader.getString(key, GraphicsPlugin.getResourceBundle());
    }
}
