package com.ikalagaming.rpg.game;

import com.ikalagaming.launcher.AppPaths;
import com.ikalagaming.rpg.client.view.Reading;
import com.ikalagaming.rpg.network.RpgNetwork;
import com.ikalagaming.util.SafeFiles;

import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.representer.Representer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the player picked that isn't part of a game, and what they typed last to play with others. A
 * password isn't kept.
 */
@Slf4j
@Getter
@Setter
final class GameOptions {

    /** The file in the player's settings. */
    static final String FILE = "rpg.yml";

    /** How big letters can be, compared to the usual size. */
    static final List<Integer> SIZES = List.of(100, 125, 150);

    private static final String KEY_SIZE = "text_size";
    private static final String KEY_DARK = "dark_behind_text";
    private static final String KEY_ROLL = "roll_by_itself";
    private static final String KEY_NAME = "name";
    private static final String KEY_ADDRESS = "address";
    private static final String KEY_PORT = "port";

    /** Where they are kept. */
    private final Path file;

    /** How easy to read everything is. */
    @NonNull private Reading reading = Reading.USUAL;

    /** Whether dice don't wait to be clicked. */
    private boolean isRollingByItself;

    /** What others call the player. */
    @NonNull private String name = "";

    /** The computer whose game they joined last. */
    @NonNull private String address = "";

    /** The port they host on. */
    private int port = RpgNetwork.DEFAULT_PORT;

    /**
     * Read them. Whatever can't be read is as usual.
     *
     * @param file Where they are, which there may not be yet.
     */
    GameOptions(@NonNull Path file) {
        this.file = file;
        final Map<?, ?> all = readMap(file);
        if (all.get(KEY_SIZE) instanceof Integer size && SIZES.contains(size)) {
            reading = new Reading(size, false);
        }
        reading = new Reading(reading.percent(), Boolean.TRUE.equals(all.get(KEY_DARK)));
        isRollingByItself = Boolean.TRUE.equals(all.get(KEY_ROLL));
        if (all.get(KEY_NAME) instanceof String text) {
            name = text;
        }
        if (all.get(KEY_ADDRESS) instanceof String text) {
            address = text;
        }
        if (all.get(KEY_PORT) instanceof Integer number
                && number > 0
                && number <= RpgNetwork.LAST_PORT) {
            port = number;
        }
    }

    /**
     * The player's own.
     *
     * @return The options.
     */
    static GameOptions ofHome() {
        return new GameOptions(AppPaths.settings().resolve(FILE));
    }

    /** Keep them for the next time. */
    void save() {
        final Map<String, Object> all = new LinkedHashMap<>();
        all.put(KEY_SIZE, reading.percent());
        all.put(KEY_DARK, reading.isDark());
        all.put(KEY_ROLL, isRollingByItself);
        all.put(KEY_NAME, name);
        all.put(KEY_ADDRESS, address);
        all.put(KEY_PORT, port);
        writeMap(file, all);
    }

    /**
     * Read a file of settings.
     *
     * @param file The file.
     * @return What is in it, or nothing if there is no such file or it can't be read.
     */
    static Map<?, ?> readMap(@NonNull Path file) {
        if (!Files.exists(file)) {
            return Map.of();
        }
        try {
            final Object all =
                    new Yaml(new SafeConstructor(new LoaderOptions()))
                            .load(Files.readString(file, StandardCharsets.UTF_8));
            return all instanceof Map<?, ?> map ? map : Map.of();
        } catch (IOException | RuntimeException e) {
            log.warn("Can't read {}", file, e);
            return Map.of();
        }
    }

    /**
     * Write a file of settings.
     *
     * @param file The file.
     * @param all What goes in it.
     */
    static void writeMap(@NonNull Path file, @NonNull Map<?, ?> all) {
        final DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        try {
            SafeFiles.write(file, new Yaml(new Representer(options), options).dump(all));
        } catch (IOException e) {
            log.warn("Can't write {}", file, e);
        }
    }
}
