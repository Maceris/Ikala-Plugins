package com.ikalagaming.rpg.console;

import com.ikalagaming.launcher.AppPaths;
import com.ikalagaming.networking.auth.ClientSignIn;
import com.ikalagaming.networking.auth.HostIdentity;
import com.ikalagaming.networking.auth.Identity;
import com.ikalagaming.networking.auth.KnownHosts;
import com.ikalagaming.networking.udp.PacketEndpoint;
import com.ikalagaming.networking.udp.UdpServer;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.PartingException;
import com.ikalagaming.rpg.client.RemoteGame;
import com.ikalagaming.rpg.client.Surface;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.network.PackPrint;
import com.ikalagaming.rpg.network.Parting;
import com.ikalagaming.rpg.network.RpgNetwork;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackKind;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.server.Game;
import com.ikalagaming.rpg.server.GameHost;
import com.ikalagaming.rpg.server.GameLoop;
import com.ikalagaming.rpg.tool.PackOptions;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.io.Reader;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Plays the game in a plain console, from the game's {@code bin/play}: one line for each thing
 * typed, and time that goes on in between. It runs without the plugin system. The game is in this
 * process, where others can join it, or on another computer.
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
    private static final String USUAL_CAMPAIGN = "test_world";

    /** Whose game it is if they play alone. There is nobody else to tell them from. */
    private static final String PLAYER = "you";

    /** Waits until everything typed is done. */
    private static final String WAIT = "--wait";

    /** Lets others join. */
    private static final String HOST = "--host";

    /** The folder with saves, in the game's Home. */
    static final String SAVES_FOLDER = "saves";

    /** What saves end in. */
    static final String SAVE = ".save";

    /** The folder with the player's secret, in the game's Home. */
    private static final String IDENTITY_FOLDER = "identity";

    /** The file with the player's secret, which their key for every host comes from. */
    private static final String IDENTITY_FILE = "identity.key";

    /** How often to see whether everything is done, in thousandths of a second. */
    private static final int GLANCE = 10;

    /** How many times as fast time passes for lines from a file. */
    private static final int HURRY = 50;

    /** Where the player reads. */
    private final PrintStream out;

    /** Where to report what is wrong. */
    private final PrintStream err;

    /** What was asked. */
    private final PackOptions options = new PackOptions(Set.of(WAIT, HOST), this::readOption);

    private String load;
    private String blueprint;

    /** Where the game to join is, or null to play here. */
    private String join;

    /** What others call the player, or null if they didn't say. */
    private String name;

    /** What everyone needs to join, or null without one. */
    private String password;

    /** The port to host on, or null for the usual one. */
    private Integer port;

    /** Where the game is saved. */
    private Path file;

    /** Whether the player wants to stop, or can't go on. */
    private volatile boolean isOver;

    /** What was typed and not looked at yet. An empty one means that nothing more comes. */
    private final BlockingQueue<Optional<String>> typed = new LinkedBlockingQueue<>();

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
            if (console.name != null && RpgNetwork.name(console.name).isEmpty()) {
                err.println(ConsoleStrings.format(Parting.NAME_BAD.name()));
                return BAD;
            }
            if (console.join != null) {
                return console.join(in);
            }
            final Game game = console.open();
            return game == null ? BAD : console.play(game, in);
        } catch (PackException e) {
            e.getProblems().forEach(err::println);
        } catch (PartingException e) {
            log.info("Can't join", e);
            err.println(ConsoleStrings.format(e.getWhy().name()));
        } catch (IOException | IllegalArgumentException e) {
            err.println(ConsoleStrings.format("CANT_PLAY", e.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return BAD;
    }

    private boolean read(@NonNull List<String> args) {
        if (!options.read(args) || options.getWords().size() > 1) {
            return false;
        }
        final boolean isHosting = options.has(HOST);
        if (join != null
                && (isHosting
                        || load != null
                        || !options.getWords().isEmpty()
                        || !options.getWith().isEmpty())) {
            // The host has picked all that
            return false;
        }
        if (port != null && !isHosting
                || (name != null || password != null) && !isHosting && join == null) {
            return false;
        }
        // A save knows what it is of
        return load == null
                || options.getWords().isEmpty() && options.getWith().isEmpty() && blueprint == null;
    }

    private boolean readOption(@NonNull String option, @NonNull String value) {
        switch (option) {
            case "--load" -> load = value;
            case "--as" -> blueprint = value;
            case "--join" -> join = value;
            case "--name" -> name = value;
            case "--password" -> {
                if (value.isBlank()) {
                    // Someone who gives one doesn't expect to do without
                    return false;
                }
                password = value;
            }
            case "--port" -> port = RpgNetwork.port(value);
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
        if (options.has(HOST) && name == null && load == null) {
            err.println(ConsoleStrings.format("NEEDS_NAME"));
            return null;
        }
        final Path saves = AppPaths.home().resolve(SAVES_FOLDER);
        final PackLibrary library = PackLibrary.find(options.getFolders());
        if (load != null) {
            // Only a name, so that nothing outside the folder is meant
            final List<String> names = names(saves);
            if (!names.contains(load)) {
                err.println(ConsoleStrings.format("NO_SAVE", load, String.join(", ", names)));
                return null;
            }
            file = saves.resolve(load + SAVE);
            final Game loaded = Game.load(file, library);
            if (name != null) {
                loaded.callHost(called());
            } else if (options.has(HOST) && PLAYER.equals(loaded.getHost())) {
                err.println(ConsoleStrings.format("NEEDS_NAME"));
                return null;
            }
            return loaded;
        }
        final String id =
                options.getWords().isEmpty() ? USUAL_CAMPAIGN : options.getWords().getFirst();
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
        ids.addAll(options.getWith());
        final String player = name == null ? PLAYER : called();
        final Game game = Game.start(LoadedPacks.load(PackSet.resolve(library, ids)), player);
        if (blueprint != null) {
            game.enter(blueprint, player);
        } else if (game.enterAll(player).isEmpty()) {
            err.println(ConsoleStrings.format("NOBODY"));
            return null;
        }
        return game;
    }

    private String called() {
        return RpgNetwork.name(name).orElseThrow();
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
     * @throws IOException If the game can't be opened to others.
     * @throws InterruptedException If something wants this to stop.
     */
    private int play(@NonNull Game game, @NonNull Reader in)
            throws IOException, InterruptedException {
        final LoadedPacks packs = game.getState().getPacks();
        final List<PackLanguage> languages = languages(packs);
        if (languages.isEmpty()) {
            return BAD;
        }
        final String host = game.getHost();
        try (GameLoop loop = new GameLoop(game)) {
            final HostTable table = new HostTable(game, loop, host);
            final TextPlayer player = new TextPlayer(packs, languages, table);
            table.player = player;
            finish(
                    loop.submit(
                            () -> {
                                game.join(
                                        host,
                                        bytes ->
                                                player.hear(
                                                        RecordTrees.fromBytes(
                                                                ToClient.class, bytes)));
                                return null;
                            }));
            loop.start(options.has(WAIT) ? HURRY : 1);
            if (!options.has(HOST)) {
                listen(in, player);
                return GOOD;
            }
            try (GameHost opened = host(game, loop)) {
                out.println(
                        ConsoleStrings.format(
                                password == null ? "HOSTING_OPEN" : "HOSTING_LOCKED",
                                String.valueOf(opened.getPort())));
                listen(in, player);
                return GOOD;
            }
        }
    }

    private GameHost host(@NonNull Game game, @NonNull GameLoop loop) throws IOException {
        final int at = port == null ? RpgNetwork.DEFAULT_PORT : port;
        // One for all games hosted here, so that saves stay single files
        final HostIdentity identity = HostIdentity.loadOrCreate(RpgNetwork.GAME, AppPaths.home());
        try {
            return new GameHost(
                    game,
                    loop,
                    identity,
                    password,
                    new InetSocketAddress(at),
                    PacketEndpoint.Settings.DEFAULT,
                    UdpServer.packetLossFromProperties());
        } catch (IllegalStateException e) {
            throw new IOException(ConsoleStrings.format("CANT_HOST", String.valueOf(at)), e);
        }
    }

    /**
     * Play a game on another computer until the player or that game wants to stop, or there is
     * nothing more to read.
     *
     * @param in What the player types.
     * @return The exit code.
     * @throws IOException If a file can't be read.
     * @throws PackException If this computer's packs aren't the same, or are broken.
     * @throws PartingException If the game can't be joined.
     * @throws InterruptedException If something wants this to stop.
     */
    private int join(@NonNull Reader in)
            throws IOException, PackException, PartingException, InterruptedException {
        if (name == null) {
            err.println(ConsoleStrings.format("NEEDS_NAME"));
            return BAD;
        }
        final InetSocketAddress address = RpgNetwork.address(join);
        if (address.isUnresolved()) {
            err.println(ConsoleStrings.format("NO_COMPUTER", address.getHostString()));
            return BAD;
        }
        final Path home = AppPaths.home();
        final ClientSignIn signIn =
                new ClientSignIn(
                        RpgNetwork.GAME,
                        Identity.loadOrCreate(
                                RpgNetwork.GAME,
                                home.resolve(IDENTITY_FOLDER).resolve(IDENTITY_FILE)),
                        new KnownHosts(home.resolve(KnownHosts.FILE)),
                        called());
        out.println(ConsoleStrings.format("JOINING", join));
        try (RemoteGame remote =
                RemoteGame.connect(
                        address,
                        signIn,
                        password,
                        PacketEndpoint.Settings.DEFAULT,
                        UdpServer.packetLossFromProperties())) {
            final LoadedPacks packs =
                    LoadedPacks.load(
                            PackPrint.find(
                                    remote.getPacks(), PackLibrary.find(options.getFolders())));
            final List<PackLanguage> languages = languages(packs);
            if (languages.isEmpty()) {
                return BAD;
            }
            final TextPlayer player = new TextPlayer(packs, languages, new GuestTable(remote));
            final AtomicBoolean isLost = new AtomicBoolean();
            remote.getEnded()
                    .thenAccept(
                            why -> {
                                if (!isOver) {
                                    isLost.set(true);
                                    err.println(ConsoleStrings.format(why.name()));
                                    stop();
                                }
                            });
            remote.enter(
                    blueprint,
                    message -> {
                        if (message instanceof ToClient.Welcome(String you, String host)) {
                            out.println(ConsoleStrings.format("JOINED", host, you));
                        }
                        player.hear(message);
                    });
            // It takes a moment, and what is typed too early would be lost
            while (!isOver && !player.isReady()) {
                Thread.sleep(GLANCE);
            }
            listen(in, player);
            return isLost.get() ? BAD : GOOD;
        }
    }

    /**
     * Read the languages to use.
     *
     * @param packs The packs.
     * @return The one asked for and the one to fall back on, or none if the packs don't have it,
     *     which is reported.
     */
    private List<PackLanguage> languages(@NonNull LoadedPacks packs) {
        final Problems problems = new Problems();
        final String language = options.getLanguage();
        final PackLanguage words = PackLanguage.read(packs, language, problems).orElse(null);
        problems.all().forEach(err::println);
        if (words == null) {
            err.println(ConsoleStrings.format("NO_LANGUAGE", language));
            return List.of();
        }
        final List<PackLanguage> languages = new ArrayList<>(List.of(words));
        if (!PackLanguage.SOURCE.equals(language)) {
            PackLanguage.read(packs, PackLanguage.SOURCE, problems).ifPresent(languages::add);
        }
        return languages;
    }

    /**
     * Pass on what the player types until it is over.
     *
     * @param in What they type.
     * @param player The player.
     * @throws InterruptedException If something wants this to stop.
     */
    private void listen(@NonNull Reader in, @NonNull TextPlayer player)
            throws InterruptedException {
        final boolean isWaiting = options.has(WAIT);
        // Nothing can interrupt reading, and a game elsewhere can end before the next line
        Thread.ofPlatform().name("rpg-console").daemon().start(() -> read(in));
        while (!isOver) {
            if (isWaiting) {
                settle(player);
            }
            final Optional<String> line = typed.take();
            if (line.isEmpty() || isOver) {
                break;
            }
            if (isWaiting) {
                out.println("> " + line.get());
            }
            player.type(line.get());
        }
        if (isWaiting) {
            settle(player);
        }
        isOver = true;
    }

    private void read(@NonNull Reader in) {
        try {
            final BufferedReader lines = new BufferedReader(in);
            String line = lines.readLine();
            while (line != null) {
                typed.add(Optional.of(line));
                line = lines.readLine();
            }
        } catch (IOException e) {
            log.error("Can't read what is typed", e);
        }
        typed.add(Optional.empty());
    }

    private void stop() {
        isOver = true;
        typed.add(Optional.empty());
    }

    private void settle(@NonNull TextPlayer player) throws InterruptedException {
        while (!isOver && !player.isIdle()) {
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

    /** What is around every player: the console. */
    private abstract class Table implements Surface {
        @Override
        public void print(@NonNull String text) {
            out.println(text);
        }

        @Override
        public void quit() {
            isOver = true;
        }
    }

    /** What is around someone whose game is on another computer. */
    @RequiredArgsConstructor
    private final class GuestTable extends Table {
        private final RemoteGame remote;

        @Override
        public void send(@NonNull ToServer message) {
            remote.send(message);
        }

        @Override
        public void save() {
            out.println(ConsoleStrings.format("HOST_SAVES"));
        }
    }

    /** What is around the player whose game it is: the server in this process. */
    @RequiredArgsConstructor
    private final class HostTable extends Table {
        private final Game game;
        private final GameLoop loop;

        /** The player's ID. */
        private final String id;

        /** The player, once there is one. */
        private TextPlayer player;

        @Override
        public void send(@NonNull ToServer message) {
            game.receive(id, RecordTrees.toBytes(ToServer.class, message));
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
    }

    private static String name(@NonNull Path file) {
        final String name = file.getFileName().toString();
        return name.substring(0, name.length() - SAVE.length());
    }
}
