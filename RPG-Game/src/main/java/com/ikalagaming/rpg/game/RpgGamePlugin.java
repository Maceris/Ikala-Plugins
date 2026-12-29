package com.ikalagaming.rpg.game;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.launcher.AppPaths;
import com.ikalagaming.launcher.events.Shutdown;
import com.ikalagaming.plugins.Plugin;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.client.view.GameView;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.Problems;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Plays the game in the window: {@code -Drpg.play=<campaign>} starts one, and {@code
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

    /** The map to look at, see the class. */
    private static final String LOOK_PROPERTY = "rpg.look";

    /** Where to save pictures, see the class. */
    private static final String PICTURES_PROPERTY = "rpg.pictures";

    /** The place to look at, see the class. */
    private static final String PLACE_PROPERTY = "rpg.look.at";

    /** Instead of a map, for all of them. */
    private static final String ALL = "all";

    /** The folder with saves, in the game's Home. */
    private static final String SAVES_FOLDER = "saves";

    /** What saves end in. */
    private static final String SAVE = ".save";

    private GraphicsContext graphics;
    private LoadedPacks packs;
    private GameView view;
    private LocalGame game;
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
        if (campaign == null) {
            return true;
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
        graphics = GraphicsManager.forPlugin(PLUGIN_NAME);
        graphics.addFrameTask(frame);
        return true;
    }

    @Override
    public boolean onDisable() {
        if (graphics != null) {
            graphics.removeFrameTask(frame);
            graphics = null;
        }
        if (game != null) {
            game.close();
            game = null;
        }
        view = null;
        return true;
    }

    /** Show the game. The first time, there is something to show it with. */
    private void frame() {
        if (view == null) {
            start();
        }
        view.frame();
    }

    private void start() {
        view =
                new GameView(
                        graphics,
                        packs,
                        PackLanguage.read(packs, PackLanguage.SOURCE, new Problems())
                                .map(List::of)
                                .orElseThrow());
        final String look = System.getProperty(LOOK_PROPERTY);
        final String pictures = System.getProperty(PICTURES_PROPERTY);
        final List<String> maps =
                look == null
                        ? List.of()
                        : ALL.equals(look) ? List.copyOf(packs.maps().keySet()) : List.of(look);
        if (maps.isEmpty()) {
            play();
        } else {
            WholeMap.tell(packs, maps.getFirst(), view::hear);
        }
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

    /** Where a new game can be saved without replacing another. */
    private static Path file(@NonNull String campaign) {
        final Path saves = AppPaths.home().resolve(SAVES_FOLDER);
        Path out = saves.resolve(campaign + SAVE);
        for (int i = 2; Files.exists(out); ++i) {
            out = saves.resolve(campaign + "-" + i + SAVE);
        }
        return out;
    }

    private void play() {
        try {
            final Path file = file(System.getProperty(PLAY_PROPERTY));
            final AtomicReference<TextPlayer> player = new AtomicReference<>();
            player.set(
                    view.play(
                            message -> game.send(message),
                            () -> game.save(file, isSaved -> player.get().saved(isSaved)),
                            () -> new Shutdown().fire()));
            game = new LocalGame(packs, view::hear);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
