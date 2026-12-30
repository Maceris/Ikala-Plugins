package com.ikalagaming.rpg.game;

import com.ikalagaming.launcher.AppPaths;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** How the player arranged the hotbars of the games they played last, in a file. */
@RequiredArgsConstructor
final class Arrangements {

    /** The file, among what the game remembers by itself. */
    static final String FILE = "hotbars.yml";

    /** How many games are remembered. */
    static final int KEPT = 20;

    private final Path file;

    /**
     * The player's own.
     *
     * @return The arrangements.
     */
    static Arrangements ofHome() {
        return new Arrangements(AppPaths.state().resolve(FILE));
    }

    /**
     * How the bars of a game were the last time.
     *
     * @param game The ID of the game.
     * @return For each character, what is in its bar and what was taken out. Nothing if the game
     *     isn't remembered.
     */
    Map<String, List<List<String>>> of(@NonNull String game) {
        final Map<String, List<List<String>>> out = new LinkedHashMap<>();
        if (GameOptions.readMap(file).get(game) instanceof Map<?, ?> bars) {
            bars.forEach(
                    (who, both) -> {
                        if (both instanceof List<?> lists) {
                            out.put(String.valueOf(who), lists.stream().map(this::texts).toList());
                        }
                    });
        }
        return out;
    }

    private List<String> texts(Object list) {
        return list instanceof List<?> all ? all.stream().map(String::valueOf).toList() : List.of();
    }

    /**
     * Remember those of a game, and forget the game that wasn't played for longest.
     *
     * @param game The ID of the game.
     * @param bars What {@link #of} gives the next time.
     */
    void keep(@NonNull String game, @NonNull Map<String, List<List<String>>> bars) {
        final Map<Object, Object> all = new LinkedHashMap<>(GameOptions.readMap(file));
        all.remove(game);
        all.put(game, bars);
        final List<Object> names = new ArrayList<>(all.keySet());
        names.subList(0, Math.max(0, names.size() - KEPT)).forEach(all::remove);
        GameOptions.writeMap(file, all);
    }
}
