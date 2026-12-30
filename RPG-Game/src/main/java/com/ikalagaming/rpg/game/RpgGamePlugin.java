package com.ikalagaming.rpg.game;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.plugins.Plugin;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.view.GameView;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.Problems;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;

import java.nio.file.Path;
import java.util.List;

/**
 * Plays the game in the window, from a start screen. {@code -Drpg.play=<campaign>} starts a new
 * game at once, and {@code -Drpg.menu=false} leaves the window to other plugins. {@code
 * -Drpg.look=<map>} only shows a map, or every map for pictures if it is {@code all}. {@code
 * -Drpg.pictures=<folder>} saves pictures there, then stops. With {@code -Drpg.look.at=<x>,<y>}
 * they are close ones of that place.
 */
@Slf4j
public class RpgGamePlugin extends Plugin {

    /** The plugin's name, which must match plugin.yml. */
    public static final String PLUGIN_NAME = "RPG-Game";

    /** The campaign to play, see the class. */
    private static final String PLAY_PROPERTY = "rpg.play";

    /** Whether there is a start screen, see the class. */
    private static final String MENU_PROPERTY = "rpg.menu";

    /** The map to look at, see the class. */
    private static final String LOOK_PROPERTY = "rpg.look";

    /** Where to save pictures, see the class. */
    private static final String PICTURES_PROPERTY = "rpg.pictures";

    /** The place to look at, see the class. */
    private static final String PLACE_PROPERTY = "rpg.look.at";

    /** Instead of a map, for all of them. */
    private static final String ALL = "all";

    private GraphicsContext graphics;

    /** The packs of the map that is looked at, or null. */
    private LoadedPacks packs;

    /** What shows that map. */
    private GameView view;

    /** Everything that can be played, or null while a map is looked at. */
    private Table table;

    private final Runnable frame = this::frame;

    @Override
    public String getName() {
        return PLUGIN_NAME;
    }

    @Override
    public boolean onEnable() {
        final String look = System.getProperty(LOOK_PROPERTY);
        final boolean isMap = look != null && !ALL.equals(look);
        final String campaign =
                isMap
                        ? look.substring(0, Math.max(0, look.indexOf(':')))
                        : System.getProperty(PLAY_PROPERTY);
        if (look == null) {
            if (campaign != null || !"false".equals(System.getProperty(MENU_PROPERTY))) {
                begin();
            }
            return true;
        }
        if (campaign == null) {
            log.error("Which campaign has all those maps? Say so with -D{}", PLAY_PROPERTY);
            return false;
        }
        try {
            packs =
                    LoadedPacks.load(
                            PackSet.resolve(
                                    PackLibrary.find(List.of(Path.of(PackLibrary.FOLDER))),
                                    List.of(campaign)));
        } catch (PackException e) {
            e.getProblems().forEach(problem -> log.error("{}", problem));
            return false;
        }
        if (isMap && !packs.maps().containsKey(look)) {
            log.error("There is no map {}, only {}", look, packs.maps().keySet());
            return false;
        }
        begin();
        return true;
    }

    private void begin() {
        graphics = GraphicsManager.forPlugin(PLUGIN_NAME);
        graphics.addFrameTask(frame);
    }

    @Override
    public boolean onDisable() {
        if (graphics != null) {
            graphics.removeFrameTask(frame);
            graphics = null;
        }
        if (table != null) {
            table.close();
            table = null;
        }
        view = null;
        return true;
    }

    /** Show whatever there is to show. The first time, there is something to show it with. */
    private void frame() {
        if (table == null && view == null) {
            GameView.prepare(graphics);
            if (packs == null) {
                play();
            } else {
                look();
            }
        }
        if (table != null) {
            table.frame();
        } else {
            view.frame();
        }
    }

    private void look() {
        view =
                new GameView(
                        graphics,
                        packs,
                        PackLanguage.read(packs, PackLanguage.SOURCE, new Problems())
                                .map(List::of)
                                .orElseThrow());
        final String look = System.getProperty(LOOK_PROPERTY);
        final List<String> maps =
                ALL.equals(look) ? List.copyOf(packs.maps().keySet()) : List.of(look);
        WholeMap.tell(packs, maps.getFirst(), view::hear);
        takePictures(maps);
    }

    private void play() {
        table = new Table(graphics);
        final String campaign = System.getProperty(PLAY_PROPERTY);
        if (campaign != null) {
            // Nobody wants to go on with a game that is only for pictures
            table.start(campaign, System.getProperty(PICTURES_PROPERTY) == null);
        }
        takePictures(List.of());
    }

    private void takePictures(@NonNull List<String> maps) {
        final String pictures = System.getProperty(PICTURES_PROPERTY);
        if (pictures != null) {
            new Pictures(graphics, view, packs, Path.of(pictures), place()).take(maps);
        }
    }

    private static Vector3d place() {
        final String place = System.getProperty(PLACE_PROPERTY);
        if (place == null) {
            return null;
        }
        final String[] parts = place.split(",");
        return new Vector3d(Double.parseDouble(parts[0]), 0, Double.parseDouble(parts[1]));
    }
}
