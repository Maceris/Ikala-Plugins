package com.ikalagaming.rpg.state;

import com.ikalagaming.launcher.AppPaths;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The folder with a player's saves. Those they named are in it, and quick saves and those the game
 * makes by itself have folders of their own there. Only the newest of these are kept for each
 * playthrough.
 *
 * @param folder The folder, which there may not be yet.
 */
@Slf4j
public record SaveFolder(@NonNull Path folder) {

    /** The folder in the game's Home. */
    public static final String FOLDER = "saves";

    /** What saves end in. */
    public static final String EXTENSION = ".save";

    /** How many quick saves are kept of a playthrough, and as many of those made by themselves. */
    public static final int KEPT = 10;

    /** The longest name one can give a save. */
    public static final int LONGEST_NAME = 60;

    /** How much of a playthrough's ID is in the names of its saves. */
    private static final int ID_LENGTH = 8;

    /** Names that are a file on every system. */
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N} _'().,!-]*");

    /** What Windows keeps for itself, with any extension. */
    private static final Pattern RESERVED =
            Pattern.compile("(con|prn|aux|nul|com\\d|lpt\\d)(\\..*)?", Pattern.CASE_INSENSITIVE);

    /** When a save was made, for its name. */
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS", Locale.ROOT);

    /** What the names of saves look like that the player didn't pick. */
    private static final Pattern MADE =
            Pattern.compile("\\d{4}-\\d\\d-\\d\\d_\\d\\d-\\d\\d-\\d\\d-\\d{3}_[0-9a-f-]+");

    /** Who made a save. */
    public enum Kind {
        /** The player, who gave it a name. */
        NAMED(""),
        /** The player, with a key. */
        QUICK("quick/"),
        /** The game. */
        AUTO("auto/");

        /** What goes before the names. */
        private final String prefix;

        Kind(@NonNull String prefix) {
            this.prefix = prefix;
        }
    }

    /**
     * A save.
     *
     * @param name What it is called, with the folder it is in if it isn't named by the player.
     * @param kind Who made it.
     * @param file Where it is.
     * @param time When it was made.
     */
    public record Save(
            @NonNull String name, @NonNull Kind kind, @NonNull Path file, @NonNull Instant time) {}

    /**
     * The one in the game's Home.
     *
     * @return The folder.
     */
    public static SaveFolder ofHome() {
        return new SaveFolder(AppPaths.home().resolve(FOLDER));
    }

    /**
     * All saves.
     *
     * @return The saves, the newest first.
     * @throws IOException If the folder can't be read.
     */
    public List<Save> list() throws IOException {
        final List<Save> out = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            out.addAll(list(kind));
        }
        out.sort(Comparator.comparing(Save::time).reversed());
        return out;
    }

    private List<Save> list(@NonNull Kind kind) throws IOException {
        final Path in = folder.resolve(kind.prefix);
        if (!Files.isDirectory(in)) {
            return List.of();
        }
        final List<Save> out = new ArrayList<>();
        try (Stream<Path> files = Files.list(in)) {
            for (Path file : files.toList()) {
                final String name = file.getFileName().toString();
                if (name.endsWith(EXTENSION) && Files.isRegularFile(file)) {
                    out.add(
                            new Save(
                                    kind.prefix
                                            + name.substring(0, name.length() - EXTENSION.length()),
                                    kind,
                                    file,
                                    Files.getLastModifiedTime(file).toInstant()));
                }
            }
        }
        out.sort(Comparator.comparing(Save::time).thenComparing(Save::name).reversed());
        return out;
    }

    /**
     * Find a save.
     *
     * @param name What it is called.
     * @return The save, or empty if there is none, as for anything outside the folder.
     * @throws IOException If the folder can't be read.
     */
    public Optional<Save> find(@NonNull String name) throws IOException {
        return list().stream().filter(save -> save.name().equals(name)).findFirst();
    }

    /**
     * Whether a save can be called that.
     *
     * @param name What the player typed.
     * @return True if so.
     */
    public static boolean isName(@NonNull String name) {
        return name.length() <= LONGEST_NAME
                && NAME.matcher(name).matches()
                && !RESERVED.matcher(name).matches()
                // Windows drops these at the end, so it would be another file
                && !name.endsWith(".")
                && !name.endsWith(" ");
    }

    /**
     * Where a save with a name goes.
     *
     * @param name The name.
     * @return The file, which there may be already.
     */
    public Path file(@NonNull String name) {
        if (!isName(name)) {
            throw new IllegalArgumentException("Nothing can be called " + name);
        }
        return folder.resolve(name + EXTENSION);
    }

    /**
     * A name that isn't taken.
     *
     * @param name What to call it if nothing else is.
     * @return That, or that with a number.
     */
    public String unused(@NonNull String name) {
        String out = name;
        for (int i = 2; Files.exists(file(out)); ++i) {
            out = name + "-" + i;
        }
        return out;
    }

    /**
     * Where the next save goes that the player doesn't name.
     *
     * @param kind Who makes it.
     * @param playthrough The ID of the playthrough.
     * @return The file.
     */
    public Path next(@NonNull Kind kind, @NonNull String playthrough) {
        return folder.resolve(
                kind.prefix + TIME.format(LocalDateTime.now()) + ending(playthrough) + EXTENSION);
    }

    private static String ending(@NonNull String playthrough) {
        return "_" + playthrough.substring(0, Math.min(ID_LENGTH, playthrough.length()));
    }

    /**
     * The newest save of a playthrough that the player didn't name.
     *
     * @param kind Who made it.
     * @param playthrough The ID of the playthrough.
     * @return The save, or empty if there is none.
     * @throws IOException If the folder can't be read.
     */
    public Optional<Save> newest(@NonNull Kind kind, @NonNull String playthrough)
            throws IOException {
        return made(kind, playthrough).stream().findFirst();
    }

    /** Those the player didn't name, the newest first. */
    private List<Save> made(@NonNull Kind kind, @NonNull String playthrough) throws IOException {
        final String ending = ending(playthrough);
        return list(kind).stream()
                .filter(save -> save.name().endsWith(ending))
                .filter(save -> MADE.matcher(save.name().substring(kind.prefix.length())).matches())
                .toList();
    }

    /**
     * Delete the oldest saves of a playthrough that the player didn't name, if there are more than
     * {@link #KEPT}.
     *
     * @param kind Who made them.
     * @param playthrough The ID of the playthrough.
     */
    public void prune(@NonNull Kind kind, @NonNull String playthrough) {
        if (kind == Kind.NAMED) {
            throw new IllegalArgumentException("Only the player deletes those");
        }
        try {
            for (Save save : made(kind, playthrough).stream().skip(KEPT).toList()) {
                Files.deleteIfExists(save.file());
            }
        } catch (IOException e) {
            // There is only one more than there should be
            log.warn("Can't delete old saves in {}", folder, e);
        }
    }
}
