package com.ikalagaming.rpg.debug;

import com.ikalagaming.dialog.editor.window.DialogWindow;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.plugins.Plugin;
import com.ikalagaming.rpg.debug.dialogs.DialogPictures;
import com.ikalagaming.rpg.debug.dialogs.PackDialogs;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackLibrary;

import java.nio.file.Path;
import java.util.List;

/**
 * Windows for looking into how the game works. {@code -Drpg.debug.sentences=<map>} starts the game
 * with the one for sentences, over a plain drawing of that map. {@code -Drpg.debug.text=<text>} is
 * what it starts with, {@code -Drpg.debug.thing=<name>} shows what there is to tell about a thing
 * on the map, next to a kind of thing if there is a {@code -Drpg.debug.compare=<blueprint>}, and
 * {@code -Drpg.debug.pictures=<folder>} saves a few pictures there, then stops.
 *
 * <p>{@code -Drpg.debug.dialogs=<conversation or pack>} opens the window for writing conversations
 * instead. With a folder for pictures, it writes into a copy of the packs that is in there.
 */
public class RpgDebugPlugin extends Plugin {

    /** The plugin's name, which must match plugin.yml. */
    public static final String PLUGIN_NAME = "RPG-Debug";

    /** The map to start with, see the class. Nothing happens without it. */
    public static final String SENTENCES_PROPERTY = "rpg.debug.sentences";

    /** The conversation to write, see the class. */
    public static final String DIALOGS_PROPERTY = "rpg.debug.dialogs";

    /** What to start with, see the class. */
    private static final String TEXT_PROPERTY = "rpg.debug.text";

    /** The thing to show, see the class. */
    private static final String THING_PROPERTY = "rpg.debug.thing";

    /** What to compare it with, see the class. */
    private static final String COMPARE_PROPERTY = "rpg.debug.compare";

    /** Where to save pictures, see the class. */
    private static final String PICTURES_PROPERTY = "rpg.debug.pictures";

    /** The longest a frame counts for, in seconds, so that a stall doesn't jump. */
    private static final float LONGEST_FRAME = 0.1f;

    private GraphicsContext graphics;
    private Sentences sentences;
    private SentenceWindow window;
    private MapScene scene;
    private OrbitCamera camera;
    private long last;
    private final Runnable frame = this::frame;
    private final Runnable first = this::openDialogs;

    @Override
    public String getName() {
        return PLUGIN_NAME;
    }

    @Override
    public boolean onEnable() {
        final String dialog = System.getProperty(DIALOGS_PROPERTY);
        if (dialog != null) {
            graphics = GraphicsManager.forPlugin(PLUGIN_NAME);
            graphics.addFrameTask(first);
            return true;
        }
        final String map = System.getProperty(SENTENCES_PROPERTY);
        if (map == null) {
            return true;
        }
        graphics = GraphicsManager.forPlugin(PLUGIN_NAME);
        sentences = new Sentences(List.of(Path.of(PackLibrary.FOLDER)));
        sentences.open(map);
        sentences.type(System.getProperty(TEXT_PROPERTY, ""));
        graphics.addFrameTask(frame);
        return true;
    }

    @Override
    public boolean onDisable() {
        if (graphics != null) {
            graphics.removeFrameTask(frame);
            graphics.removeFrameTask(first);
            graphics = null;
        }
        return true;
    }

    /** Open the window for conversations, which needs nothing else afterwards. */
    private void openDialogs() {
        graphics.removeFrameTask(first);
        final String wanted = System.getProperty(DIALOGS_PROPERTY);
        final String pictures = System.getProperty(PICTURES_PROPERTY);
        Path packs = Path.of(PackLibrary.FOLDER);
        if (pictures != null) {
            packs = DialogPictures.copy(packs, Path.of(pictures));
        }
        final boolean isPack = !PackIds.hasPack(wanted);
        GraphicsManager.getWindowManager()
                .addWindow(
                        graphics,
                        DialogWindow.WINDOW_NAME,
                        new DialogWindow<>(
                                new PackDialogs(
                                        List.of(packs), isPack ? wanted : PackIds.packOf(wanted)),
                                isPack ? null : wanted));
        GraphicsManager.getWindowManager().show(DialogWindow.WINDOW_NAME);
        if (pictures != null) {
            DialogPictures.take(graphics, Path.of(pictures));
        }
    }

    /** Show everything. The first time, there is something to show it with. */
    private void frame() {
        final long now = System.nanoTime();
        if (scene == null) {
            scene = new MapScene(graphics, GraphicsManager.getScene());
            camera = new OrbitCamera();
            final String thing = System.getProperty(THING_PROPERTY);
            GraphicsManager.getWindowManager()
                    .addWindow(
                            graphics,
                            ThingWindow.WINDOW_NAME,
                            new ThingWindow(
                                    sentences, thing, System.getProperty(COMPARE_PROPERTY)));
            window =
                    new SentenceWindow(
                            sentences,
                            () -> GraphicsManager.getWindowManager().show(ThingWindow.WINDOW_NAME));
            GraphicsManager.getWindowManager()
                    .addWindow(graphics, SentenceWindow.WINDOW_NAME, window);
            GraphicsManager.getWindowManager().show(SentenceWindow.WINDOW_NAME);
            if (thing != null) {
                GraphicsManager.getWindowManager().show(ThingWindow.WINDOW_NAME);
            }
            GraphicsManager.swapPipeline(RenderConfig.WORLD.withDebug(true));
            final String folder = System.getProperty(PICTURES_PROPERTY);
            if (folder != null) {
                Pictures.take(graphics, Path.of(folder), sentences.getText());
            }
            last = now;
        }
        final float seconds = Math.min((now - last) / 1e9f, LONGEST_FRAME);
        last = now;
        if (scene.show(sentences)) {
            camera.lookAt(scene.middle(), scene.across());
        }
        scene.mark(window.highlights());
        camera.update(GraphicsManager.getScene(), seconds);
    }
}
