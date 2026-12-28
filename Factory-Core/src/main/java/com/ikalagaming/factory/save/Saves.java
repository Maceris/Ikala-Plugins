package com.ikalagaming.factory.save;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.NodeType;
import com.ikalagaming.content.kvt.TreeBinarySerialization;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Weather;
import com.ikalagaming.factory.world.WorldTime;
import com.ikalagaming.factory.world.gen.Settlements;
import com.ikalagaming.factory.world.gen.SpawnFinder;
import com.ikalagaming.factory.world.gen.WorldgenHash;
import com.ikalagaming.util.SafeFiles;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.stream.Stream;

/**
 * Creates, lists and updates save folders. A save folder holds {@value #SAVE_FILE}, which names the
 * save and lists its worlds, and a folder per world under {@value #WORLDS_FOLDER}, each with its
 * {@value #WORLD_FILE}. Both are binary KVT. See the Save File Format design doc.
 */
@Slf4j
public final class Saves {

    /** The file in a save folder that describes the save. */
    public static final String SAVE_FILE = "save.kvt";

    /** The folder in a save folder that holds its worlds. */
    public static final String WORLDS_FOLDER = "worlds";

    /** The file in a world's folder that describes the world. */
    public static final String WORLD_FILE = "world.kvt";

    /** The file in a save folder with its hosting settings. */
    public static final String SERVER_FILE = "server.kvt";

    /** The {@value #SERVER_FILE} key for who can connect: off, lan or public. */
    static final String LISTEN_KEY = "listen";

    /** The {@value #SERVER_FILE} key for the address to listen on. */
    static final String BIND_KEY = "bind";

    /** The {@value #SERVER_FILE} key for the port to listen on. */
    static final String PORT_KEY = "port";

    /** The key in {@value #SERVER_FILE} for who can make an account. */
    static final String REGISTRATION_KEY = "registration";

    /** The version of the save and world files this writes. */
    public static final int FORMAT_VERSION = 1;

    /** The longest folder name made from a save's name. */
    static final int MAX_FOLDER_LENGTH = 64;

    /** The folder name used when nothing usable is left of a save's name. */
    static final String FALLBACK_FOLDER = "World";

    /** Keys in {@value #SAVE_FILE} and {@value #WORLD_FILE}. */
    static final String KEY_VERSION = "version";

    static final String KEY_NAME = "name";
    static final String KEY_CREATED = "created";
    static final String KEY_LAST_PLAYED = "lastPlayed";
    static final String KEY_GAME_VERSION = "gameVersion";
    static final String KEY_DEV_BUILD = "devBuild";
    static final String KEY_WORLDS = "worlds";
    static final String KEY_WORLD_TYPE = "worldType";
    static final String KEY_SEED = "seed";

    /** The world file's key for how settled it is; missing in worlds from before it was asked. */
    static final String KEY_SETTLEMENTS = "settlements";

    static final String KEY_SPAWN = "spawn";
    static final String KEY_TIME = "time";
    static final String KEY_SPAWN_PLATFORM = "spawnPlatform";

    /**
     * Chunks saved with changes before their roads were laid, which get them when next loaded: x, y
     * and z of each, one after another.
     */
    public static final String KEY_ROADS_PENDING = "roadsPending";

    /**
     * The world file's key for its weather: {@code {}} unless a command forced weather, then {@code
     * {forced:{storminess, from, until}}}.
     */
    public static final String KEY_WEATHER = "weather";

    /** The weather's key for forced weather. */
    public static final String KEY_FORCED = "forced";

    /** Forced weather's key for its storminess. */
    public static final String KEY_STORMINESS = "storminess";

    /** Forced weather's key for when it starts, in ticks. */
    public static final String KEY_FROM = "from";

    /** Forced weather's key for when it ends, in ticks. */
    public static final String KEY_UNTIL = "until";

    /** How many numbers a chunk position takes in {@link #KEY_ROADS_PENDING}. */
    private static final int CHUNK_NUMBERS = 3;

    /**
     * What a world's {@value #WORLD_FILE} says about it.
     *
     * @param folder The world's folder name.
     * @param worldType Its world type, or blank if it can't be read.
     * @param seed Its seed.
     * @param settlements How settled it is.
     * @param spawn Where new players start, or null if it hasn't been found yet.
     * @param time The world's clock, in ticks (see {@link WorldTime}).
     */
    public record WorldInfo(
            @NonNull String folder,
            @NonNull String worldType,
            long seed,
            @NonNull Settlements settlements,
            SpawnFinder.Spawn spawn,
            long time) {}

    /** Folder names Windows reserves, which can't be used whatever the extension. */
    private static final Set<String> RESERVED_NAMES =
            Set.of(
                    "CON", "PRN", "AUX", "NUL", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6",
                    "COM7", "COM8", "COM9", "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7",
                    "LPT8", "LPT9");

    /**
     * Create a save for a new game: its folder, {@value #SAVE_FILE}, and one world.
     *
     * @param savesFolder The folder holding all saves, made if needed.
     * @param game The player's choices. The name must not be blank.
     * @param gameVersion The version of the game creating it.
     * @param random Picks the seed when none was typed.
     * @param clock Gives the creation time.
     * @return The new save.
     * @throws IOException If the save can't be written.
     * @throws IllegalArgumentException If the name is blank.
     */
    public static SaveSummary create(
            @NonNull Path savesFolder,
            @NonNull NewGame game,
            @NonNull String gameVersion,
            @NonNull RandomGenerator random,
            @NonNull Clock clock)
            throws IOException {
        final String name = game.name().strip();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("A save needs a name");
        }
        Files.createDirectories(savesFolder);
        final String folder = Saves.folderNameFor(savesFolder, name);
        final Path saveFolder = savesFolder.resolve(folder);
        final String world = Saves.worldFolderFor(game.worldType());
        final long seed = Saves.parseSeed(game.seedText(), random);
        final long now = clock.millis();
        final boolean devBuild = Saves.isDevBuild(gameVersion);

        Files.createDirectories(saveFolder.resolve(WORLDS_FOLDER).resolve(world));
        Node worldNode = new Node();
        worldNode.add(KEY_VERSION, FORMAT_VERSION);
        worldNode.add(KEY_WORLD_TYPE, game.worldType());
        worldNode.add(KEY_SEED, seed);
        worldNode.add(KEY_SETTLEMENTS, game.settlements().getId());
        worldNode.add(KEY_TIME, WorldTime.START_TICKS);
        Saves.write(
                worldNode, saveFolder.resolve(WORLDS_FOLDER).resolve(world).resolve(WORLD_FILE));

        Node save = new Node();
        save.add(KEY_VERSION, FORMAT_VERSION);
        save.add(KEY_NAME, name);
        save.add(KEY_CREATED, now);
        save.add(KEY_LAST_PLAYED, now);
        save.add(KEY_GAME_VERSION, gameVersion);
        save.add(KEY_DEV_BUILD, devBuild);
        save.add(KEY_WORLDS, NodeType.STRING_ARRAY, List.of(world));
        // Written last, so a folder without it is a save that never finished being made
        Saves.write(save, saveFolder.resolve(SAVE_FILE));

        return new SaveSummary(
                folder,
                name,
                now,
                now,
                gameVersion,
                devBuild,
                List.of(world),
                game.worldType(),
                seed);
    }

    /**
     * A folder name for a save that is free in the saves folder. Characters that aren't safe in
     * folder names on every system become underscores, and a number is added if the name is taken,
     * so two saves can share a name.
     *
     * @param savesFolder The folder holding all saves.
     * @param name The save's name.
     * @return A folder name that doesn't exist yet.
     */
    public static String folderNameFor(@NonNull Path savesFolder, @NonNull String name) {
        final String base = Saves.safeFolderName(name);
        String candidate = base;
        for (int number = 2; Files.exists(savesFolder.resolve(candidate)); ++number) {
            candidate = base + " " + number;
        }
        return candidate;
    }

    /**
     * Whether a game version is a development build, which pre-release versions are.
     *
     * @param gameVersion The version.
     * @return True for a version with a pre-release part, like {@code 0.0.1-alpha}.
     */
    public static boolean isDevBuild(@NonNull String gameVersion) {
        final int build = gameVersion.indexOf('+');
        final String version = build < 0 ? gameVersion : gameVersion.substring(0, build);
        return version.contains("-");
    }

    /**
     * Read every save in a folder, most recently played first. Folders without a readable {@value
     * #SAVE_FILE} are skipped.
     *
     * @param savesFolder The folder holding all saves.
     * @return The saves, empty if the folder doesn't exist.
     */
    public static List<SaveSummary> list(@NonNull Path savesFolder) {
        if (!Files.isDirectory(savesFolder)) {
            return List.of();
        }
        final List<SaveSummary> saves = new ArrayList<>();
        try (Stream<Path> folders = Files.list(savesFolder)) {
            folders.filter(Files::isDirectory)
                    .forEach(folder -> Saves.read(folder).ifPresent(saves::add));
        } catch (IOException e) {
            log.warn("Could not list the saves in {}", savesFolder, e);
        }
        saves.sort(
                Comparator.comparingLong(SaveSummary::lastPlayed)
                        .reversed()
                        .thenComparing(SaveSummary::name, String.CASE_INSENSITIVE_ORDER));
        return saves;
    }

    /**
     * Record that a save was just opened.
     *
     * @param saveFolder The save's folder.
     * @param clock Gives the time.
     * @return Whether it was recorded.
     */
    public static boolean markPlayed(@NonNull Path saveFolder, @NonNull Clock clock) {
        final Path file = saveFolder.resolve(SAVE_FILE);
        final Optional<Node> save = Saves.readNode(file);
        if (save.isEmpty()) {
            return false;
        }
        save.get().add(KEY_LAST_PLAYED, clock.millis());
        try {
            Saves.write(save.get(), file);
            return true;
        } catch (IOException e) {
            log.warn("Could not record when {} was played", saveFolder, e);
            return false;
        }
    }

    /**
     * Turn the seed a player typed into a world seed.
     *
     * @param text The text: blank for a random seed, a whole number to use as is, or any other
     *     text, which is hashed, so the same text always gives the same world.
     * @param random Picks the seed when the text is blank.
     * @return The seed.
     */
    public static long parseSeed(@NonNull String text, @NonNull RandomGenerator random) {
        final String trimmed = text.strip();
        if (trimmed.isEmpty()) {
            return random.nextLong();
        }
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException e) {
            return WorldgenHash.fnv1a64(trimmed);
        }
    }

    /**
     * Read one save's summary.
     *
     * @param saveFolder The save's folder.
     * @return The summary, or empty if {@value #SAVE_FILE} is missing or can't be read.
     */
    public static Optional<SaveSummary> read(@NonNull Path saveFolder) {
        final Optional<Node> maybeSave = Saves.readNode(saveFolder.resolve(SAVE_FILE));
        if (maybeSave.isEmpty()) {
            return Optional.empty();
        }
        final Node save = maybeSave.get();
        final String folder = saveFolder.getFileName().toString();
        final List<String> worlds = Saves.stringList(save, KEY_WORLDS);
        String worldType = "";
        long seed = 0;
        if (!worlds.isEmpty()) {
            final Optional<Node> world =
                    Saves.readNode(
                            saveFolder
                                    .resolve(WORLDS_FOLDER)
                                    .resolve(worlds.getFirst())
                                    .resolve(WORLD_FILE));
            if (world.isPresent()) {
                worldType = Saves.string(world.get(), KEY_WORLD_TYPE, "");
                seed = Saves.number(world.get(), KEY_SEED, 0L);
            }
        }
        return Optional.of(
                new SaveSummary(
                        folder,
                        Saves.string(save, KEY_NAME, folder),
                        Saves.number(save, KEY_CREATED, 0L),
                        Saves.number(save, KEY_LAST_PLAYED, 0L),
                        Saves.string(save, KEY_GAME_VERSION, ""),
                        Boolean.TRUE.equals(Saves.value(save, KEY_DEV_BUILD)),
                        worlds,
                        worldType,
                        seed));
    }

    /**
     * A name made safe for a folder on every system.
     *
     * @param name The name.
     * @return The folder name, which might already be taken.
     */
    static String safeFolderName(@NonNull String name) {
        StringBuilder safe = new StringBuilder();
        name.strip()
                .codePoints()
                .forEach(
                        c -> {
                            boolean allowed =
                                    (c >= '0' && c <= '9')
                                            || (c >= 'a' && c <= 'z')
                                            || (c >= 'A' && c <= 'Z')
                                            || c == '-'
                                            || c == '_'
                                            || c == '.'
                                            || c == ' ';
                            safe.append(allowed ? (char) c : '_');
                        });
        String result = safe.toString();
        if (result.length() > MAX_FOLDER_LENGTH) {
            result = result.substring(0, MAX_FOLDER_LENGTH);
        }
        // Windows drops trailing dots and spaces, and a leading dot hides the folder elsewhere
        result = result.replaceAll("[. ]+$", "").replaceAll("^[. ]+", "");
        if (result.isEmpty() || result.chars().allMatch(c -> c == '_')) {
            return FALLBACK_FOLDER;
        }
        final int dot = result.indexOf('.');
        final String stem = dot < 0 ? result : result.substring(0, dot);
        if (RESERVED_NAMES.contains(stem.strip().toUpperCase(Locale.ROOT))) {
            result = "_" + result;
        }
        return result;
    }

    /**
     * The folder name for a save's first world, from its world type's path.
     *
     * @param worldType The world type, such as {@code lotomation:overworld}.
     * @return The folder name, such as {@code overworld}.
     */
    static String worldFolderFor(@NonNull String worldType) {
        final int colon = worldType.indexOf(':');
        final String path = colon < 0 ? worldType : worldType.substring(colon + 1);
        return Saves.safeFolderName(path.replace('/', '_'));
    }

    /**
     * Read a binary KVT file, telling a missing file from a broken one. For files that are written
     * back later: one that is broken still holds something to rescue, so it mustn't pass for one
     * that was never made.
     *
     * @param file The file.
     * @return The tree, or empty if there is no such file.
     * @throws IOException If the file is there but can't be read or is broken.
     */
    public static Optional<Node> readExisting(@NonNull Path file) throws IOException {
        if (!Files.exists(file)) {
            return Optional.empty();
        }
        try (InputStream stream = new BufferedInputStream(Files.newInputStream(file))) {
            final Optional<Node> node = TreeBinarySerialization.read(stream);
            if (node.isEmpty()) {
                throw new IOException(file + " is damaged");
            }
            return node;
        } catch (RuntimeException e) {
            throw new IOException(file + " is damaged", e);
        }
    }

    /**
     * Read a binary KVT file.
     *
     * @param file The file.
     * @return The tree, or empty if the file is missing or broken.
     */
    public static Optional<Node> readNode(@NonNull Path file) {
        try {
            return Saves.readExisting(file);
        } catch (IOException e) {
            log.warn("Could not read {}", file, e);
            return Optional.empty();
        }
    }

    /**
     * Write a binary KVT file whole: to a temporary file first, which is forced to disk and then
     * moved into place, so a crash or a power cut never leaves half of one.
     *
     * @param node The tree.
     * @param file The file.
     * @throws IOException If it can't be written.
     */
    public static void write(@NonNull Node node, @NonNull Path file) throws IOException {
        SafeFiles.write(
                file,
                stream -> {
                    if (!TreeBinarySerialization.write(node, stream)) {
                        throw new IOException("Could not encode " + file);
                    }
                });
    }

    /**
     * A value in a tree, if it is there.
     *
     * @param node The tree.
     * @param key The key.
     * @return The value, or null.
     */
    private static Object value(@NonNull Node node, @NonNull String key) {
        return node.hasChild(key) ? node.get(key) : null;
    }

    /**
     * A text value in a tree.
     *
     * @param node The tree.
     * @param key The key.
     * @param fallback The value if it is missing or not text.
     * @return The text.
     */
    private static String string(@NonNull Node node, @NonNull String key, String fallback) {
        return Saves.value(node, key) instanceof String text ? text : fallback;
    }

    /**
     * A whole number in a tree.
     *
     * @param node The tree.
     * @param key The key.
     * @param fallback The value if it is missing or not a number.
     * @return The number.
     */
    private static long number(@NonNull Node node, @NonNull String key, long fallback) {
        return Saves.value(node, key) instanceof Number number ? number.longValue() : fallback;
    }

    /**
     * A list of text in a tree.
     *
     * @param node The tree.
     * @param key The key.
     * @return The list, empty if it is missing or not a list.
     */
    private static List<String> stringList(@NonNull Node node, @NonNull String key) {
        if (Saves.value(node, key) instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        return List.of();
    }

    /**
     * Read a save's hosting settings from its {@value #SERVER_FILE}. A save without one, or with
     * settings missing, is single player on the default port.
     *
     * @param saveFolder The save's folder.
     * @return The settings.
     */
    public static Hosting readHosting(@NonNull Path saveFolder) {
        final Optional<Node> node = Saves.readNode(saveFolder.resolve(SERVER_FILE));
        if (node.isEmpty()) {
            return Hosting.SINGLE_PLAYER;
        }
        final long port = Saves.number(node.get(), PORT_KEY, Hosting.DEFAULT_PORT);
        try {
            return new Hosting(
                    Hosting.Listen.named(
                            Saves.string(node.get(), LISTEN_KEY, null), Hosting.Listen.OFF),
                    Saves.string(node.get(), BIND_KEY, ""),
                    (int) port);
        } catch (IllegalArgumentException e) {
            log.warn("{} in {} has a bad port: {}", SERVER_FILE, saveFolder, port);
            return Hosting.SINGLE_PLAYER;
        }
    }

    /**
     * Read who can make an account on a save's server, from its {@value #SERVER_FILE}.
     *
     * @param saveFolder The save's folder.
     * @param dedicated Whether it runs as a dedicated server, which changes the default.
     * @return The policy.
     */
    public static Registration readRegistration(@NonNull Path saveFolder, boolean dedicated) {
        final Registration fallback = Registration.defaultFor(dedicated);
        return Saves.readNode(saveFolder.resolve(SERVER_FILE))
                .map(
                        node ->
                                Registration.named(
                                        Saves.string(node, REGISTRATION_KEY, null), fallback))
                .orElse(fallback);
    }

    /**
     * Read what a world's {@value #WORLD_FILE} says about it.
     *
     * @param saveFolder The save's folder.
     * @param world The world's folder name, from {@link SaveSummary#worlds()}.
     * @return The world, or empty if its file is missing or can't be read.
     */
    public static Optional<WorldInfo> readWorld(@NonNull Path saveFolder, @NonNull String world) {
        final Optional<Node> node =
                Saves.readNode(
                        saveFolder.resolve(WORLDS_FOLDER).resolve(world).resolve(WORLD_FILE));
        if (node.isEmpty()) {
            return Optional.empty();
        }
        SpawnFinder.Spawn spawn = null;
        if (Saves.value(node.get(), KEY_SPAWN) instanceof List<?> list && list.size() == 3) {
            spawn =
                    new SpawnFinder.Spawn(
                            ((Number) list.get(0)).intValue(),
                            ((Number) list.get(1)).intValue(),
                            ((Number) list.get(2)).intValue(),
                            Boolean.TRUE.equals(Saves.value(node.get(), KEY_SPAWN_PLATFORM)));
        }
        return Optional.of(
                new WorldInfo(
                        world,
                        Saves.string(node.get(), KEY_WORLD_TYPE, ""),
                        Saves.number(node.get(), KEY_SEED, 0L),
                        Settlements.named(
                                Saves.string(node.get(), KEY_SETTLEMENTS, null),
                                Settlements.NORMAL),
                        spawn,
                        Saves.number(node.get(), KEY_TIME, WorldTime.START_TICKS)));
    }

    /**
     * Record where new players start in a world.
     *
     * @param saveFolder The save's folder.
     * @param world The world's folder name.
     * @param spawn The spawn.
     * @throws IOException If the world's file is missing or can't be written.
     */
    public static void writeSpawn(
            @NonNull Path saveFolder, @NonNull String world, @NonNull SpawnFinder.Spawn spawn)
            throws IOException {
        final Path file = saveFolder.resolve(WORLDS_FOLDER).resolve(world).resolve(WORLD_FILE);
        final Node node =
                Saves.readNode(file).orElseThrow(() -> new IOException("Can't read " + file));
        node.add(KEY_SPAWN, NodeType.INTEGER_ARRAY, List.of(spawn.x(), spawn.y(), spawn.z()));
        node.add(KEY_SPAWN_PLATFORM, spawn.platform());
        Saves.write(node, file);
    }

    /**
     * Record a world's clock.
     *
     * @param saveFolder The save's folder.
     * @param world The world's folder name.
     * @param ticks The time, in ticks.
     * @throws IOException If the world's file is missing or can't be written.
     */
    public static void writeTime(@NonNull Path saveFolder, @NonNull String world, long ticks)
            throws IOException {
        final Path file = saveFolder.resolve(WORLDS_FOLDER).resolve(world).resolve(WORLD_FILE);
        final Node node =
                Saves.readNode(file).orElseThrow(() -> new IOException("Can't read " + file));
        node.add(KEY_TIME, ticks);
        Saves.write(node, file);
    }

    /**
     * Record a world's forced weather.
     *
     * @param saveFolder The save's folder.
     * @param world The world's folder name.
     * @param forced The forced weather, or null for none.
     * @throws IOException If the world's file is missing or can't be written.
     */
    public static void writeWeather(
            @NonNull Path saveFolder, @NonNull String world, Weather.Forced forced)
            throws IOException {
        final Path file = saveFolder.resolve(WORLDS_FOLDER).resolve(world).resolve(WORLD_FILE);
        final Node node =
                Saves.readNode(file).orElseThrow(() -> new IOException("Can't read " + file));
        final Node weather = new Node();
        if (forced != null) {
            final Node held = new Node();
            held.add(KEY_STORMINESS, forced.storminess());
            held.add(KEY_FROM, forced.from());
            held.add(KEY_UNTIL, forced.until());
            weather.add(KEY_FORCED, NodeType.NODE, held);
        }
        node.add(KEY_WEATHER, NodeType.NODE, weather);
        Saves.write(node, file);
    }

    /**
     * A world's forced weather.
     *
     * @param saveFolder The save's folder.
     * @param world The world's folder name.
     * @return The forced weather; empty if there is none, or the world's file can't be read.
     */
    public static Optional<Weather.Forced> readWeather(
            @NonNull Path saveFolder, @NonNull String world) {
        final Optional<Node> node =
                Saves.readNode(
                        saveFolder.resolve(WORLDS_FOLDER).resolve(world).resolve(WORLD_FILE));
        if (node.isEmpty()
                || !(Saves.value(node.get(), KEY_WEATHER) instanceof Node weather)
                || !(Saves.value(weather, KEY_FORCED) instanceof Node held)
                || !(Saves.value(held, KEY_STORMINESS) instanceof Number storminess)
                || !(Saves.value(held, KEY_FROM) instanceof Number from)
                || !(Saves.value(held, KEY_UNTIL) instanceof Number until)) {
            return Optional.empty();
        }
        try {
            return Optional.of(
                    new Weather.Forced(
                            storminess.doubleValue(), from.longValue(), until.longValue()));
        } catch (IllegalArgumentException e) {
            log.warn("The world {}'s forced weather can't be read", world, e);
            return Optional.empty();
        }
    }

    /**
     * The chunks of a world saved with changes before their roads were laid.
     *
     * @param saveFolder The save's folder.
     * @param world The world's folder name.
     * @return The chunks; empty if there are none, or the world's file can't be read.
     */
    public static Set<ChunkPos> readRoadsPending(@NonNull Path saveFolder, @NonNull String world) {
        final Optional<Node> node =
                Saves.readNode(
                        saveFolder.resolve(WORLDS_FOLDER).resolve(world).resolve(WORLD_FILE));
        final Set<ChunkPos> out = new HashSet<>();
        if (node.isPresent()
                && Saves.value(node.get(), KEY_ROADS_PENDING) instanceof List<?> list) {
            for (int i = 0; i + CHUNK_NUMBERS - 1 < list.size(); i += CHUNK_NUMBERS) {
                out.add(
                        new ChunkPos(
                                ((Number) list.get(i)).intValue(),
                                ((Number) list.get(i + 1)).intValue(),
                                ((Number) list.get(i + 2)).intValue()));
            }
        }
        return out;
    }

    /**
     * Record the chunks of a world saved with changes before their roads were laid.
     *
     * @param saveFolder The save's folder.
     * @param world The world's folder name.
     * @param chunks The chunks; empty for none.
     * @throws IOException If the world's file is missing or can't be written.
     */
    public static void writeRoadsPending(
            @NonNull Path saveFolder, @NonNull String world, @NonNull Collection<ChunkPos> chunks)
            throws IOException {
        final Path file = saveFolder.resolve(WORLDS_FOLDER).resolve(world).resolve(WORLD_FILE);
        final Node node =
                Saves.readNode(file).orElseThrow(() -> new IOException("Can't read " + file));
        final List<Integer> numbers = new ArrayList<>(chunks.size() * CHUNK_NUMBERS);
        for (ChunkPos pos : chunks) {
            numbers.add(pos.x());
            numbers.add(pos.y());
            numbers.add(pos.z());
        }
        node.add(KEY_ROADS_PENDING, NodeType.INTEGER_ARRAY, numbers);
        Saves.write(node, file);
    }

    /** Private constructor so this class is not instantiated. */
    private Saves() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
