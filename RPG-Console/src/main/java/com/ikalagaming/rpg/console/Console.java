package com.ikalagaming.rpg.console;

import com.ikalagaming.launcher.AppPaths;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.Surface;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackKind;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.server.Game;
import com.ikalagaming.rpg.server.GameLoop;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Plays the game in a plain console, from the game's {@code bin/play}: one line for each thing
 * typed, and time that goes on in between. It runs without the plugin system.
 *
 * <p>With {@code --wait}, it waits until everything typed is done before it reads the next line,
 * and time passes faster, so a file of lines can play the game.
 */
@Slf4j
final class Console {

    /** Everything went well. */
    static final int GOOD = 0;

    /** The game can't be played. */
    static final int BAD = 1;

    /** The arguments make no sense. */
    static final int USAGE = 2;

    /** The campaign to play unless told otherwise. */
    private static final String USUAL_CAMPAIGN = "tavern";

    /** Whose game it is. There is nobody else to tell them from. */
    private static final String PLAYER = "you";

    /** The folder with saves, in the game's Home. */
    static final String SAVES_FOLDER = "saves";

    /** What saves end in. */
    static final String SAVE = ".save";

    /** How often to see whether everything is done, in thousandths of a second. */
    private static final int GLANCE = 10;

    /** How many times as fast time passes for lines from a file. */
    private static final int HURRY = 50;

    /** Where the player reads. */
    private final PrintStream out;

    /** Where to report what is wrong. */
    private final PrintStream err;

    private final List<Path> folders = new ArrayList<>();
    private final List<String> with = new ArrayList<>();
    private String campaign;
    private String load;
    private String blueprint;
    private String language = PackLanguage.SOURCE;
    private boolean isWaiting;

    /** Where the game is saved. */
    private Path file;

    /** Whether the player wants to stop. */
    private volatile boolean isOver;

    private Console(@NonNull PrintStream out, @NonNull PrintStream err) {
        this.out = out;
        this.err = err;
    }

    /**
     * Play.
     *
     * @param args The arguments.
     * @param in What the player types.
     * @param out Where they read.
     * @param err Where to report what is wrong.
     * @return The exit code: 0 when the player is done, 1 if the game can't be played, and 2 if the
     *     arguments make no sense.
     */
    static int run(
            @NonNull List<String> args,
            @NonNull Reader in,
            @NonNull PrintStream out,
            @NonNull PrintStream err) {
        final Console console = new Console(out, err);
        if (!console.read(args)) {
            err.println(ConsoleStrings.format("USAGE"));
            return USAGE;
        }
        try {
            final Game game = console.open();
            return game == null ? BAD : console.play(game, in);
        } catch (PackException e) {
            e.getProblems().forEach(err::println);
        } catch (IOException | IllegalArgumentException e) {
            err.println(ConsoleStrings.format("CANT_PLAY", e.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return BAD;
    }

    private boolean read(@NonNull List<String> args) {
        for (int i = 0; i < args.size(); ++i) {
            final String arg = args.get(i);
            if ("--wait".equals(arg)) {
                isWaiting = true;
            } else if (!arg.startsWith("-")) {
                if (campaign != null) {
                    return false;
                }
                campaign = arg;
            } else if (++i >= args.size() || !readOption(arg, args.get(i))) {
                return false;
            }
        }
        if (folders.isEmpty()) {
            folders.add(AppPaths.install().resolve(PackLibrary.FOLDER));
            folders.add(AppPaths.home().resolve(PackLibrary.FOLDER));
        }
        // A save knows what it is of
        return load == null || campaign == null && with.isEmpty() && blueprint == null;
    }

    private boolean readOption(@NonNull String option, @NonNull String value) {
        switch (option) {
            case "--load" -> load = value;
            case "--as" -> blueprint = value;
            case "--with" -> with.add(value);
            case "--packs" -> {
                try {
                    folders.add(Path.of(value));
                } catch (InvalidPathException e) {
                    return false;
                }
            }
            case "--language" -> language = value;
            default -> {
                return false;
            }
        }
        return true;
    }

    /**
     * Start or load the game.
     *
     * @return The game, with someone to play, or null if there is something wrong, which is
     *     reported.
     * @throws IOException If the save can't be read.
     * @throws PackException If the packs are broken.
     */
    private Game open() throws IOException, PackException {
        final Path saves = AppPaths.home().resolve(SAVES_FOLDER);
        final PackLibrary library = PackLibrary.find(folders);
        if (load != null) {
            // Only a name, so that nothing outside the folder is meant
            final List<String> names = names(saves);
            if (!names.contains(load)) {
                err.println(ConsoleStrings.format("NO_SAVE", load, String.join(", ", names)));
                return null;
            }
            file = saves.resolve(load + SAVE);
            return Game.load(file, library);
        }
        final String id = campaign == null ? USUAL_CAMPAIGN : campaign;
        final List<String> campaigns =
                library.packs().values().stream()
                        .filter(pack -> pack.kind() == PackKind.CAMPAIGN)
                        .map(pack -> pack.id())
                        .toList();
        if (!campaigns.contains(id)) {
            library.problems().all().forEach(err::println);
            err.println(ConsoleStrings.format("NO_CAMPAIGN", id, String.join(", ", campaigns)));
            return null;
        }
        file = unused(saves, id);
        final List<String> ids = new ArrayList<>(List.of(id));
        ids.addAll(with);
        final Game game = Game.start(LoadedPacks.load(PackSet.resolve(library, ids)), PLAYER);
        if (blueprint != null) {
            game.enter(blueprint, PLAYER);
        } else if (game.enterAll(PLAYER).isEmpty()) {
            err.println(ConsoleStrings.format("NOBODY"));
            return null;
        }
        return game;
    }

    private static List<String> names(@NonNull Path saves) throws IOException {
        if (!Files.isDirectory(saves)) {
            return List.of();
        }
        try (Stream<Path> list = Files.list(saves)) {
            return list.map(save -> save.getFileName().toString())
                    .filter(name -> name.endsWith(SAVE))
                    .map(name -> name.substring(0, name.length() - SAVE.length()))
                    .sorted()
                    .collect(Collectors.toList());
        }
    }

    /**
     * Where a new game can be saved without replacing another.
     *
     * @param saves The folder.
     * @param name What to call it, if that isn't taken.
     * @return The file.
     */
    private static Path unused(@NonNull Path saves, @NonNull String name) {
        Path out = saves.resolve(name + SAVE);
        for (int i = 2; Files.exists(out); ++i) {
            out = saves.resolve(name + "-" + i + SAVE);
        }
        return out;
    }

    /**
     * Play until the player wants to stop or there is nothing more to read.
     *
     * @param game The game.
     * @param in What the player types.
     * @return The exit code.
     * @throws IOException If that can't be read.
     * @throws InterruptedException If something wants this to stop.
     */
    private int play(@NonNull Game game, @NonNull Reader in)
            throws IOException, InterruptedException {
        final LoadedPacks packs = game.getState().getPacks();
        final Problems problems = new Problems();
        final PackLanguage words = PackLanguage.read(packs, language, problems).orElse(null);
        problems.all().forEach(err::println);
        if (words == null) {
            err.println(ConsoleStrings.format("NO_LANGUAGE", language));
            return BAD;
        }
        final List<PackLanguage> languages = new ArrayList<>(List.of(words));
        if (!PackLanguage.SOURCE.equals(language)) {
            PackLanguage.read(packs, PackLanguage.SOURCE, problems).ifPresent(languages::add);
        }
        try (GameLoop loop = new GameLoop(game)) {
            final Table table = new Table(game, loop);
            final TextPlayer player = new TextPlayer(packs, languages, table);
            table.player = player;
            finish(
                    loop.submit(
                            () -> {
                                game.join(
                                        PLAYER,
                                        bytes ->
                                                player.hear(
                                                        RecordTrees.fromBytes(
                                                                ToClient.class, bytes)));
                                return null;
                            }));
            loop.start(isWaiting ? HURRY : 1);
            final BufferedReader lines = new BufferedReader(in);
            while (!isOver) {
                if (isWaiting) {
                    settle(player);
                }
                final String line = lines.readLine();
                if (line == null) {
                    break;
                }
                if (isWaiting) {
                    out.println("> " + line);
                }
                player.type(line);
            }
            if (isWaiting) {
                settle(player);
            }
        }
        return GOOD;
    }

    private static void settle(@NonNull TextPlayer player) throws InterruptedException {
        while (!player.isIdle()) {
            Thread.sleep(GLANCE);
        }
    }

    /**
     * Wait for something the game's thread does.
     *
     * @param task What.
     * @return Whether it went well. If not, that is in the log.
     * @throws InterruptedException If something wants this to stop.
     */
    private static boolean finish(@NonNull Future<?> task) throws InterruptedException {
        try {
            task.get();
            return true;
        } catch (ExecutionException e) {
            log.error("Something went wrong in the game", e.getCause());
            return false;
        }
    }

    /** What is around the player: the server in this process, and the console. */
    private final class Table implements Surface {
        private final Game game;
        private final GameLoop loop;

        /** The player, once there is one. */
        private TextPlayer player;

        private Table(Game game, GameLoop loop) {
            this.game = game;
            this.loop = loop;
        }

        @Override
        public void send(@NonNull ToServer message) {
            game.receive(PLAYER, RecordTrees.toBytes(ToServer.class, message));
        }

        @Override
        public void print(@NonNull String text) {
            out.println(text);
        }

        @Override
        public void save() {
            // Not waited for: what is typed holds on to the player, whom the game may want to tell
            loop.submit(
                    () -> {
                        boolean isSaved = false;
                        try {
                            Files.createDirectories(file.getParent());
                            game.save(file);
                            isSaved = true;
                        } catch (IOException | RuntimeException e) {
                            // Nobody waits for this, so nobody else would tell
                            log.error("Can't save to {}", file, e);
                        }
                        player.saved(isSaved);
                        if (isSaved) {
                            out.println(ConsoleStrings.format("SAVED_AS", file, name(file)));
                        }
                        return null;
                    });
        }

        @Override
        public void quit() {
            isOver = true;
        }
    }

    private static String name(@NonNull Path file) {
        final String name = file.getFileName().toString();
        return name.substring(0, name.length() - SAVE.length());
    }
}
