package com.ikalagaming.rpg.game;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.check.ChangedTalks;
import com.ikalagaming.rpg.client.PartingException;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.network.Parting;
import com.ikalagaming.rpg.network.RpgNetwork;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackKind;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.Problem;
import com.ikalagaming.rpg.pack.TrustedPacks;
import com.ikalagaming.rpg.state.SaveFile;
import com.ikalagaming.rpg.state.SaveFolder;
import com.ikalagaming.rpg.talk.Talks;

import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Everything around the games: starting, loading, joining, saving and leaving them, and which page
 * of the menus is open. It draws nothing. Whatever takes long happens on a thread of its own, and
 * everything here is called from one other thread, which has to {@link #update} it.
 */
@Slf4j
@RequiredArgsConstructor
final class Lobby implements AutoCloseable {

    /** How long it is between two saves the game makes by itself. */
    private static final Duration SAVING = Duration.ofMinutes(5);

    /** How long to wait for the last things to be done when everything ends, in seconds. */
    private static final int PATIENCE = 10;

    /** How long to wait between looks for changed files, in nanoseconds. */
    private static final long LOOKING = TimeUnit.MILLISECONDS.toNanos(500);

    /** How many things that are wrong with changed files are told at once. */
    private static final int MOST_PROBLEMS = 3;

    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT);

    /** The pages of the menus. */
    enum Page {
        START,
        NEW_GAME,
        SAVES,
        MULTIPLAYER,
        JOIN,
        HOST,
        OPTIONS,
        CREDITS,
        /** The menu of a game. */
        GAME,
        SAVE,
        /** Who else plays, and letting others join. */
        OTHERS
    }

    /** Where games are shown. */
    interface Stage {
        /**
         * Show a game from now on.
         *
         * @param game The game, which nobody has entered yet.
         * @return Told what the server says, on any thread.
         */
        Consumer<ToClient> show(@NonNull OpenGame game);

        /**
         * Go on with what people talk about now. The game's thread calls this.
         *
         * @param talks What they talk about.
         * @param language The words for it.
         */
        void refresh(@NonNull Talks talks, @NonNull PackLanguage language);

        /** Show no game. */
        void clear();

        /**
         * Tell the player something in the game.
         *
         * @param text What.
         */
        void tell(@NonNull String text);

        /**
         * Show something for whoever is making the game, instead of what was shown before. Players
         * have no use for it, so it doesn't belong with what {@link #tell} tells.
         *
         * @param lines What.
         * @param isKept Whether it stays until there is something else to show.
         */
        void debug(@NonNull List<String> lines, boolean isKept);

        /**
         * Tell the player whether the game was saved. This is called from any thread.
         *
         * @param isDone Whether it was.
         */
        void saved(boolean isDone);

        /** End the program. */
        void quit();
    }

    /**
     * A campaign.
     *
     * @param id Its ID.
     * @param name What players call it.
     */
    record Campaign(@NonNull String id, @NonNull String name) {}

    /**
     * A save in the list.
     *
     * @param save The save.
     * @param title What it is called.
     * @param campaign What it is of.
     * @param time When it was made.
     */
    record Row(
            @NonNull SaveFolder.Save save,
            @NonNull String title,
            @NonNull String campaign,
            @NonNull String time) {}

    /**
     * A question that has to be answered before a game can go on.
     *
     * @param packs The names of the packs whose scripts would run.
     * @param ids Their IDs.
     * @param then What the player wanted to do.
     */
    record Asking(@NonNull List<String> packs, @NonNull List<String> ids, @NonNull Runnable then) {}

    /** Knows which packs a game needs before it is there. */
    private interface Needs {
        List<String> packs() throws IOException;
    }

    /** Gets a game ready. */
    private interface Opening {
        /** Gives null if something has to be decided first. */
        OpenGame open() throws IOException, PackException, PartingException, InterruptedException;
    }

    /** Something that takes a moment. */
    private interface Task {
        void run() throws IOException, InterruptedException;
    }

    private final Stage stage;

    /** Finds the packs, which can change while the program runs. */
    private final Supplier<PackLibrary> packs;

    private final SaveFolder folder;

    /** Whose scripts may run. */
    private final TrustedPacks trusted;

    /** The thread for what takes long. */
    private final ExecutorService worker =
            Executors.newSingleThreadExecutor(
                    Thread.ofPlatform().name("rpg-lobby").daemon().factory());

    /** What it wants done here. */
    private final Queue<Runnable> waiting = new ConcurrentLinkedQueue<>();

    /** The pages that are open, the one that is seen last. There are none while playing. */
    private final Deque<Page> pages = new ArrayDeque<>(List.of(Page.START));

    /** The game that is played, or null. */
    @Getter private OpenGame game;

    /** How the next game lets others join, or null if it won't. */
    @Getter private Hosting hosting;

    /** What the player has to know, like what went wrong. */
    @Getter private List<String> notes = List.of();

    /** What the player has to decide first, or null if that is nothing. */
    @Getter private Asking asking;

    /** What is being done, or null while nothing is. */
    @Getter private String busy;

    /** What can be given up of that, or null. */
    private Future<?> opening;

    /** Counts what was begun, so that what was given up doesn't count anymore. */
    private int begun;

    @Getter private List<Campaign> campaigns = List.of();
    @Getter private List<Row> saves = List.of();

    /** When the game was last saved by itself. */
    private long saved;

    /** Notices when files change that the game was made from. Only the worker uses it. */
    private ChangedTalks changed;

    /** When it looked last. */
    private long looked;

    /** Whether it still does. */
    private boolean isLooking;

    /**
     * Which page is open.
     *
     * @return The page, or null while playing.
     */
    Page page() {
        return pages.peekLast();
    }

    /** Take in what is done by now, and save the game now and then. */
    void update() {
        Runnable next = waiting.poll();
        while (next != null) {
            next.run();
            next = waiting.poll();
        }
        if (!(game instanceof LocalGame local)) {
            return;
        }
        // Others don't wait because someone looks at a menu
        final boolean isHeld = !pages.isEmpty() && local.guests().isEmpty();
        local.hold(isHeld);
        final long now = System.nanoTime();
        lookForChanges(local, now);
        if (!isHeld && now - saved > SAVING.toNanos()) {
            saved = now;
            local.saveByItself();
        }
    }

    /**
     * Look now and then whether someone saved a file with conversations. While others can join,
     * they have to stay as they are, since everyone needs the same.
     */
    private void lookForChanges(@NonNull LocalGame local, long now) {
        if (isLooking || busy != null || local.getHosting() != null || now - looked < LOOKING) {
            return;
        }
        looked = now;
        isLooking = true;
        work(() -> changed.look().ifPresent(change -> refresh(local, change)));
    }

    private void work(@NonNull Runnable look) {
        worker.submit(
                () -> {
                    try {
                        look.run();
                    } catch (RuntimeException e) {
                        log.warn("Can't look for changed files", e);
                    } finally {
                        waiting.add(() -> isLooking = false);
                    }
                });
    }

    private void refresh(@NonNull LocalGame local, @NonNull ChangedTalks.Change change) {
        final List<String> told = new ArrayList<>();
        boolean isDone = false;
        if (change.isRestChanged()) {
            told.add(GameStrings.format("CHANGED_REST"));
        } else if (change.talks() == null) {
            told.add(GameStrings.format("CHANGED_BROKEN"));
        } else if (!trusted.unknown(local.packs().packs()).isEmpty()) {
            // Nobody was asked about scripts that weren't there when the game began
            told.add(GameStrings.format("CHANGED_SCRIPTS"));
        } else {
            local.refresh(change.talks(), () -> stage.refresh(change.talks(), change.language()));
            told.add(GameStrings.format("CHANGED"));
            isDone = change.problems().isEmpty();
        }
        change.problems().stream().limit(MOST_PROBLEMS).map(Problem::toString).forEach(told::add);
        final int more = change.problems().size() - MOST_PROBLEMS;
        if (more > 0) {
            told.add(GameStrings.format("CHANGED_MORE", String.valueOf(more)));
        }
        final boolean isKept = !isDone;
        waiting.add(
                () -> {
                    if (game == local) {
                        stage.debug(told, isKept);
                    }
                });
    }

    /**
     * Go to another page.
     *
     * @param page The page.
     */
    void go(@NonNull Page page) {
        if (busy != null) {
            return;
        }
        notes = List.of();
        if (page == Page.START || page == Page.MULTIPLAYER || page == Page.GAME) {
            hosting = null;
        }
        if (page == Page.START || page == Page.GAME) {
            pages.clear();
        }
        pages.add(page);
        refresh();
    }

    /** Go back to the page before, or to the game, or give up on what is being done. */
    void back() {
        if (busy != null) {
            if (opening != null) {
                ++begun;
                opening.cancel(true);
                opening = null;
                busy = null;
            }
            return;
        }
        if (asking != null) {
            asking = null;
            return;
        }
        notes = List.of();
        if (page() != Page.START && !pages.isEmpty()) {
            pages.removeLast();
        }
        if (page() == Page.HOST || page() == Page.START) {
            hosting = null;
        }
    }

    /**
     * Whether what is being done can be given up with {@link #back}.
     *
     * @return True if so.
     */
    boolean canGiveUp() {
        return opening != null;
    }

    /** Close every page and go on playing. */
    void resume() {
        if (busy == null && game != null) {
            notes = List.of();
            pages.clear();
        }
    }

    /** Look for campaigns and saves again. */
    void refresh() {
        worker.submit(
                () -> {
                    try {
                        final PackLibrary library = packs.get();
                        final List<Campaign> found =
                                library.packs().values().stream()
                                        .filter(pack -> pack.kind() == PackKind.CAMPAIGN)
                                        .map(pack -> new Campaign(pack.id(), name(pack)))
                                        .toList();
                        final List<Row> rows = new ArrayList<>();
                        folder.list().forEach(save -> rows.add(row(save, library)));
                        waiting.add(
                                () -> {
                                    campaigns = found;
                                    saves = List.copyOf(rows);
                                });
                    } catch (IOException | RuntimeException e) {
                        log.error("Can't read the saves in {}", folder.folder(), e);
                    }
                });
    }

    private static String name(@NonNull PackManifest pack) {
        return PackLanguage.nameOf(pack, PackLanguage.SOURCE);
    }

    private static Row row(@NonNull SaveFolder.Save save, @NonNull PackLibrary library) {
        String campaign;
        try {
            final List<String> ids = SaveFile.summary(save.file()).packs();
            campaign =
                    ids.stream()
                            .flatMap(id -> library.pack(id).stream())
                            .filter(pack -> pack.kind() == PackKind.CAMPAIGN)
                            .findFirst()
                            .map(Lobby::name)
                            .orElseGet(() -> GameStrings.format("SAVE_PACKS_GONE"));
        } catch (IOException e) {
            log.warn("Can't read {}", save.file(), e);
            campaign = GameStrings.format("SAVE_BROKEN");
        }
        final String title =
                switch (save.kind()) {
                    case NAMED -> save.name();
                    case QUICK -> GameStrings.format("SAVE_QUICK");
                    case AUTO -> GameStrings.format("SAVE_AUTO");
                };
        return new Row(
                save, title, campaign, TIME.format(save.time().atZone(ZoneId.systemDefault())));
    }

    /**
     * Start a new game.
     *
     * @param campaign The ID of the campaign.
     * @param isKept Whether it saves itself.
     */
    void start(@NonNull String campaign, boolean isKept) {
        openTrusted(
                () -> List.of(campaign),
                () ->
                        LocalGame.start(
                                LoadedPacks.load(PackSet.resolve(packs.get(), List.of(campaign))),
                                isKept ? folder : null));
    }

    /** Go on with the newest save. */
    void goOn() {
        if (!saves.isEmpty()) {
            load(saves.getFirst().save());
        }
    }

    /**
     * Go on with a saved game. The one that is played now is saved by itself before.
     *
     * @param save The save.
     */
    void load(@NonNull SaveFolder.Save save) {
        openTrusted(
                () -> SaveFile.summary(save.file()).packs(),
                () -> LocalGame.load(save.file(), packs.get(), folder));
    }

    /** Get a game ready that runs here, unless the player has to be asked about its packs first. */
    private void openTrusted(@NonNull Needs needs, @NonNull Opening how) {
        open(
                GameStrings.format("LOADING"),
                () -> {
                    final List<PackManifest> unknown =
                            trusted.unknown(PackSet.resolve(packs.get(), needs.packs()));
                    if (unknown.isEmpty()) {
                        return how.open();
                    }
                    final int number = begun;
                    final Asking question =
                            new Asking(
                                    unknown.stream().map(Lobby::name).toList(),
                                    unknown.stream().map(PackManifest::id).toList(),
                                    () -> openTrusted(needs, how));
                    waiting.add(() -> ask(number, question));
                    return null;
                });
    }

    private void ask(int number, @NonNull Asking question) {
        if (number == begun) {
            busy = null;
            opening = null;
            asking = question;
        }
    }

    /** Let the scripts run that were asked about, and go on. */
    void allow() {
        if (asking != null) {
            final Asking answered = asking;
            asking = null;
            trusted.allow(answered.ids());
            answered.then().run();
        }
    }

    /** Go back to the last quick save of the game that is played. */
    void loadQuick() {
        if (!(game instanceof LocalGame local)) {
            stage.tell(GameStrings.format("HOST_LOADS"));
            return;
        }
        open(
                GameStrings.format("LOADING"),
                () -> {
                    // It may have been saved just now
                    local.settle();
                    final SaveFolder.Save save =
                            folder.newest(SaveFolder.Kind.QUICK, local.id())
                                    .orElseThrow(
                                            () ->
                                                    new IllegalStateException(
                                                            GameStrings.format("NO_QUICK_SAVE")));
                    return LocalGame.load(save.file(), packs.get(), folder);
                });
    }

    /**
     * Join a game on another computer.
     *
     * @param address Where it is.
     * @param name What the others call the player.
     * @param password What the host asks for, or nothing without one.
     */
    void join(@NonNull String address, @NonNull String name, @NonNull String password) {
        if (address.isBlank()) {
            notes = List.of(GameStrings.format("NEEDS_ADDRESS"));
            return;
        }
        final String called = RpgNetwork.name(name).orElse(null);
        if (called == null) {
            notes = List.of(GameStrings.format(Parting.NAME_BAD.name()));
            return;
        }
        open(
                GameStrings.format("JOINING", address.strip()),
                () -> {
                    try {
                        return GuestGame.connect(
                                address.strip(),
                                called,
                                password.isBlank() ? null : password,
                                packs.get());
                    } catch (IllegalArgumentException e) {
                        throw new IllegalStateException(GameStrings.format("ADDRESS_BAD"), e);
                    }
                });
    }

    /**
     * How others can join, if that makes sense. Otherwise, the notes say what doesn't.
     *
     * @param name What they call the player.
     * @param password What they have to know, or nothing to let anyone in.
     * @param port The port as typed.
     * @return It, or null.
     */
    private Hosting hosting(@NonNull String name, @NonNull String password, @NonNull String port) {
        final String called = RpgNetwork.name(name).orElse(null);
        if (called == null) {
            notes = List.of(GameStrings.format(Parting.NAME_BAD.name()));
            return null;
        }
        final int number;
        try {
            number = RpgNetwork.port(port.strip());
        } catch (IllegalArgumentException e) {
            log.debug("Not a port", e);
            notes = List.of(GameStrings.format("PORT_BAD"));
            return null;
        }
        notes = List.of();
        return new Hosting(called, password.isBlank() ? null : password, number);
    }

    /**
     * Pick a game that others can join.
     *
     * @param name What they call the player.
     * @param password What they have to know, or nothing to let anyone in.
     * @param port The port as typed.
     * @param page Where to pick it.
     */
    void host(
            @NonNull String name,
            @NonNull String password,
            @NonNull String port,
            @NonNull Page page) {
        final Hosting how = hosting(name, password, port);
        if (how != null) {
            hosting = how;
            go(page);
        }
    }

    /**
     * Let others join the game that is played.
     *
     * @param name What they call the player.
     * @param password What they have to know, or nothing to let anyone in.
     * @param port The port as typed.
     */
    void letJoin(@NonNull String name, @NonNull String password, @NonNull String port) {
        final Hosting how = hosting(name, password, port);
        if (how != null && game instanceof LocalGame local) {
            work(GameStrings.format("OPENING"), () -> local.open(how), () -> {});
        }
    }

    /** Let nobody else into the game that is played, and send the guests away. */
    void shut() {
        if (game instanceof LocalGame local) {
            work(GameStrings.format("CLOSING"), local::shut, () -> {});
        }
    }

    /**
     * Get a game ready, and then play it instead of the one that is played now.
     *
     * @param what What to say meanwhile.
     * @param how Gets it ready.
     */
    private void open(@NonNull String what, @NonNull Opening how) {
        if (busy != null) {
            return;
        }
        busy = what;
        notes = List.of();
        final int number = ++begun;
        opening =
                worker.submit(
                        () -> {
                            try {
                                final OpenGame next = how.open();
                                if (next != null) {
                                    waiting.add(() -> take(number, next));
                                }
                            } catch (InterruptedException e) {
                                log.debug("Given up", e);
                            } catch (IOException
                                    | PackException
                                    | PartingException
                                    | RuntimeException e) {
                                log.info("Can't open the game", e);
                                final List<String> why = reasons(e);
                                waiting.add(() -> fail(number, why));
                            }
                        });
    }

    private void fail(int number, @NonNull List<String> why) {
        if (number != begun) {
            return;
        }
        busy = null;
        opening = null;
        notes = why;
        if (pages.isEmpty()) {
            // As when a key loads a save that is broken
            why.forEach(stage::tell);
        }
    }

    /** What went wrong, for the player. */
    private static List<String> reasons(@NonNull Exception e) {
        return switch (e) {
            case PackException bad -> bad.getProblems().stream().map(Problem::toString).toList();
            case PartingException why -> List.of(GameStrings.format(why.getWhy().name()));
            case UnknownHostException host ->
                    List.of(GameStrings.format("NO_COMPUTER", host.getMessage()));
            case IllegalStateException said when said.getMessage() != null ->
                    List.of(said.getMessage());
            default -> List.of(GameStrings.format("WENT_WRONG", String.valueOf(e.getMessage())));
        };
    }

    /** Play a game that is ready, unless the player gave up on it. */
    private void take(int number, @NonNull OpenGame next) {
        if (number != begun) {
            worker.submit(next::close);
            return;
        }
        opening = null;
        final OpenGame before = game;
        // Whoever goes on with a save of a game that others were in still wants them there
        final Hosting how =
                hosting == null && before instanceof LocalGame local ? local.getHosting() : hosting;
        final List<String> wrong = new ArrayList<>();
        clear();
        work(
                GameStrings.format("LOADING"),
                () -> {
                    if (before != null) {
                        before.close();
                    }
                    if (how != null && next instanceof LocalGame local) {
                        try {
                            local.open(how);
                        } catch (IOException | IllegalStateException e) {
                            log.info("Others can't join", e);
                            wrong.addAll(reasons(e));
                        }
                    }
                },
                () -> {
                    play(next);
                    wrong.forEach(stage::tell);
                });
    }

    private void clear() {
        if (game != null) {
            game = null;
            stage.clear();
        }
    }

    private void play(@NonNull OpenGame next) {
        game = next;
        hosting = null;
        pages.clear();
        saved = System.nanoTime();
        next.enter(stage.show(next));
        if (next instanceof LocalGame local) {
            looked = System.nanoTime();
            isLooking = true;
            work(() -> changed = new ChangedTalks(local.packs(), PackLanguage.SOURCE));
        }
        if (next instanceof GuestGame guest) {
            guest.onEnd(why -> waiting.add(() -> ended(guest, why)));
        }
    }

    /** The host is gone, or sent the player away. */
    private void ended(@NonNull GuestGame guest, @NonNull Parting why) {
        if (game == guest) {
            clear();
            busy = null;
            go(Page.START);
            notes = List.of(GameStrings.format(why.name()));
        }
    }

    /**
     * Do something that can't be given up.
     *
     * @param what What to say meanwhile.
     * @param task What to do.
     * @param then What to do here afterwards.
     */
    private void work(@NonNull String what, @NonNull Task task, @NonNull Runnable then) {
        busy = what;
        worker.submit(
                () -> {
                    List<String> why = List.of();
                    try {
                        task.run();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } catch (IOException | RuntimeException e) {
                        log.warn("That didn't work", e);
                        why = reasons(e);
                    }
                    final List<String> wrong = why;
                    waiting.add(
                            () -> {
                                busy = null;
                                notes = wrong;
                                then.run();
                            });
                });
    }

    /**
     * Save the game.
     *
     * @param name What to call the save, which replaces one that is called that, or null for a
     *     quick one.
     */
    void save(String name) {
        if (!(game instanceof LocalGame local)) {
            stage.tell(GameStrings.format("HOST_SAVES"));
            return;
        }
        if (name != null && !SaveFolder.isName(name)) {
            notes = List.of(GameStrings.format("SAVE_NAME_BAD"));
            return;
        }
        local.save(
                name == null ? SaveFolder.Kind.QUICK : SaveFolder.Kind.NAMED, name, stage::saved);
        if (name != null) {
            resume();
        }
    }

    /**
     * Delete a save for good.
     *
     * @param save The save.
     */
    void delete(@NonNull SaveFolder.Save save) {
        work(
                GameStrings.format("DELETING"),
                () -> Files.deleteIfExists(save.file()),
                this::refresh);
    }

    /** Save the game and go back to the start. */
    void leave() {
        final OpenGame before = game;
        if (before == null || busy != null) {
            return;
        }
        clear();
        pages.clear();
        pages.add(Page.START);
        work(GameStrings.format("LEAVING"), before::close, this::refresh);
    }

    /** Save the game and end the program. */
    void quit() {
        stage.quit();
    }

    /**
     * Have something done with the next {@link #update}. This can be called from any thread.
     *
     * @param what What.
     */
    void later(@NonNull Runnable what) {
        waiting.add(what);
    }

    /** Save the game, and stop everything. */
    @Override
    public void close() {
        if (opening != null) {
            opening.cancel(true);
        }
        final OpenGame last = game;
        game = null;
        if (last != null) {
            worker.submit(last::close);
        }
        worker.shutdown();
        try {
            if (!worker.awaitTermination(PATIENCE, TimeUnit.SECONDS)) {
                log.warn("Not everything was done after {} seconds", PATIENCE);
                worker.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
