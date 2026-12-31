package com.ikalagaming.rpg.server;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Hiding;
import com.ikalagaming.rpg.space.Layout;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.SaveFile;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Talks;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Collectors;

/**
 * A playthrough that is being played, alone or together. It decides everything: players ask for
 * things with {@link #receive} and hear what their characters could know.
 *
 * <p>Time passes only in {@link #tick}, which whoever runs the game calls {@link #STEPS_PER_SECOND}
 * times a second. The game never looks at the computer's clock, so the same save with the same
 * requests at the same steps always goes the same way. All methods but {@link #receive} have to be
 * called from one thread.
 */
@Slf4j
public final class Game {

    /** How often {@link #tick} should be called. */
    public static final int STEPS_PER_SECOND = 20;

    /** How long a step of time is, in thousandths of a second. */
    private static final int STEP = 1000 / STEPS_PER_SECOND;

    /** How many times faster than real time the world's turn passes. */
    private static final int WORLD_TURN_SPEED = 4;

    /** The most steps a character can have to do. */
    private static final int MOST_ORDERS = 50;

    /** The key in a save for what is beside the state of the maps. */
    private static final String KEY_SERVER = "server";

    /**
     * The state of the maps.
     *
     * @return The state.
     */
    @Getter private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** The party. */
    private final Party party;

    /** Who takes turns. */
    private final Turns turns;

    /** Works out what comes of things, and what happens by itself. */
    private final Happenings happenings;

    /** Keeps quests and what is remembered. */
    private final Stories stories;

    /** Has characters talk to people. */
    private final Conversations conversations;

    /** Has people say things without being spoken to. */
    private final Barks barks;

    /** Has people notice characters where they shouldn't be. */
    private final Watches watches;

    /** Has characters trade with people. */
    private final Trades trades;

    /** Has people attack someone. */
    private final Fights fights;

    /** Has characters do things. */
    private final Actions actions;

    /** Has characters look around. */
    private final Perception perception;

    /** The players who are here. */
    private final Map<String, Teller> players = new TreeMap<>();

    /** What players asked for since the last step. */
    private final Queue<Request> requests = new ConcurrentLinkedQueue<>();

    /** The ID that all saves of this playthrough share. */
    @Getter private final String playthrough;

    /**
     * Something a player asked for.
     *
     * @param player The player's ID.
     * @param message What they sent.
     */
    private record Request(@NonNull String player, byte @NonNull [] message) {}

    /**
     * Set up a game, without what is kept in the state.
     *
     * @param state The state of the maps.
     * @param playthrough The ID that all its saves share.
     */
    private Game(@NonNull GameState state, @NonNull String playthrough) {
        this.state = state;
        this.playthrough = playthrough;
        final int stepsPerRound =
                Math.max(1, state.getPacks().definitions().turns().round() / STEP);
        surroundings = new Surroundings(state);
        party =
                new Party(
                        state,
                        surroundings,
                        // A game without anyone waits for whoever comes first
                        player -> !players.isEmpty() && !players.containsKey(player),
                        (player, told) -> {
                            final Teller teller = players.get(player);
                            if (teller != null) {
                                teller.send(told);
                            }
                        });
        turns = new Turns(state, surroundings, party, stepsPerRound);
        happenings = new Happenings(state, surroundings, party, stepsPerRound);
        stories = new Stories(state, surroundings, party);
        fights = new Fights(state, surroundings, happenings, this::awaken);
        final Scripts scripts = new Scripts(state, surroundings, party, happenings, this::prepare);
        conversations =
                new Conversations(
                        state,
                        surroundings,
                        party,
                        stories,
                        new Consequences(
                                state, surroundings, party, happenings, stories, fights, turns),
                        happenings,
                        scripts);
        watches =
                new Watches(
                        state,
                        surroundings,
                        party,
                        happenings,
                        stories,
                        conversations,
                        scripts,
                        this::prepare,
                        turns,
                        stepsPerRound);
        barks =
                new Barks(
                        state,
                        surroundings,
                        party,
                        happenings,
                        stories,
                        conversations,
                        scripts,
                        stepsPerRound);
        trades =
                new Trades(state, surroundings, party, happenings, stories, conversations, scripts);
        actions =
                new Actions(
                        state,
                        surroundings,
                        party,
                        happenings,
                        conversations,
                        trades,
                        stepsPerRound);
        perception = new Perception(state, surroundings);
    }

    /**
     * Start a new playthrough.
     *
     * @param packs The packs, with a campaign among them.
     * @param host The ID of the player whose game it is.
     * @return The game, without anyone in the party.
     */
    public static Game start(@NonNull LoadedPacks packs, @NonNull String host) {
        return start(packs, host, new SecureRandom().nextLong());
    }

    /**
     * Start a new playthrough whose dice are known.
     *
     * @param packs The packs, with a campaign among them.
     * @param host The ID of the player whose game it is.
     * @param seed Decides all rolls. The same things done with the same seed go the same way.
     * @return The game, without anyone in the party.
     */
    public static Game start(@NonNull LoadedPacks packs, @NonNull String host, long seed) {
        final GameState state = new GameState(packs);
        state.share(Parts.SESSION, new Session(host, 0, false, false));
        state.share(Parts.ENCOUNTERS, new Encounters(List.of(), 0));
        state.share(Parts.ROLLS, new Rolls(seed));
        state.share(Parts.ACCOUNTS, Accounts.NONE);
        return new Game(state, UUID.randomUUID().toString());
    }

    /**
     * Load a playthrough.
     *
     * @param file The save.
     * @param library The packs there are.
     * @return The game, exactly as it was.
     * @throws IOException If the file can't be read.
     * @throws PackException If it isn't a save, or its packs can't load it.
     */
    public static Game load(@NonNull Path file, @NonNull PackLibrary library)
            throws IOException, PackException {
        final SaveFile.Loaded loaded = SaveFile.load(file, library);
        loaded.notes().forEach(note -> log.warn("{}", note));
        try {
            final Node saved = loaded.root().get(KEY_SERVER);
            RecordTrees.fromNode(SavedGame.class, saved).restore(loaded.state());
        } catch (IllegalArgumentException | ClassCastException | NullPointerException e) {
            final Problems problems = new Problems();
            problems.add(file.getFileName().toString(), "", ProblemKind.SAVE_UNREADABLE);
            final PackException out = new PackException(problems.all());
            out.initCause(e);
            throw out;
        }
        final String playthrough = loaded.root().get(SaveFile.KEY_PLAYTHROUGH);
        return new Game(
                loaded.state(), playthrough == null ? UUID.randomUUID().toString() : playthrough);
    }

    /**
     * Go on with what people talk about now. Whoever is in the middle of a line that is still there
     * stays there.
     *
     * @param talks What they talk about, from the same packs with the same maps, things and rules.
     */
    public void refresh(@NonNull Talks talks) {
        state.getPacks().take(talks);
        stories.forget();
        conversations.refresh();
    }

    /**
     * Save the playthrough, which works at any time.
     *
     * @param file Where to save it.
     * @throws IOException If it can't be written.
     */
    public void save(@NonNull Path file) throws IOException {
        final Node root = SaveFile.write(state);
        root.add(
                KEY_SERVER, RecordTrees.toNode(SavedGame.class, SavedGame.of(state, surroundings)));
        root.add(SaveFile.KEY_PLAYTHROUGH, playthrough);
        SaveFile.save(root, file);
    }

    /**
     * What there is one of.
     *
     * @return The session.
     */
    private Session session() {
        return state.shared(Parts.SESSION);
    }

    /**
     * Bring a new character into the party where the campaign starts.
     *
     * @param blueprint What kind of creature it is.
     * @param player The ID of the player in charge of it.
     * @return What it is called.
     * @throws IllegalStateException If there is no room left there.
     */
    public ThingId enter(@NonNull String blueprint, @NonNull String player) {
        final PackManifest.Start start = state.getPacks().packs().campaign().orElseThrow().start();
        final Blueprint kind = state.getPacks().blueprint(blueprint);
        state.open(start.map());
        final Point at =
                Actions.place(
                        surroundings.space(kind, start.map(), -1, true),
                        surroundings.map(start.map()).areas().get(start.area()));
        if (at == null) {
            throw new IllegalStateException("There is no room left at " + start);
        }
        final long who = state.make(blueprint, new Position(start.map(), at, 0, 0));
        recruit(surroundings.id(who), player);
        return surroundings.id(who);
    }

    /**
     * Bring everyone the campaign starts with into the party.
     *
     * @param player The ID of the player in charge of them.
     * @return What they are called, or nothing if the campaign leaves that open.
     */
    public List<ThingId> enterAll(@NonNull String player) {
        return state.getPacks().packs().campaign().orElseThrow().start().party().stream()
                .map(blueprint -> enter(blueprint, player))
                .toList();
    }

    /**
     * Whom a player gets who doesn't say whom they want to play.
     *
     * @return The blueprint of the first the campaign starts with who isn't in the party. If all
     *     are, that is the very first again, and empty if the campaign names nobody.
     */
    public Optional<String> nextCharacter() {
        final List<String> all = state.getPacks().packs().campaign().orElseThrow().start().party();
        final Set<String> there =
                party.members().stream()
                        .map(who -> state.blueprint(who).id())
                        .collect(Collectors.toSet());
        return all.stream()
                .filter(blueprint -> !there.contains(blueprint))
                .findFirst()
                .or(() -> all.stream().findFirst());
    }

    /**
     * Whether a player has anyone to play.
     *
     * @param player The player's ID.
     * @return True if they are in charge of a character.
     */
    public boolean hasCharacter(@NonNull String player) {
        return !party.of(player).isEmpty();
    }

    /**
     * Find a player who joined over a network before.
     *
     * @param key Their public key as Base64 text.
     * @return The player's ID, or empty if nobody has that key.
     */
    public Optional<String> playerWith(@NonNull String key) {
        return state.shared(Parts.ACCOUNTS).all().stream()
                .filter(account -> account.key().equals(key))
                .map(Accounts.Account::player)
                .findFirst();
    }

    /**
     * The key of a player who joined over a network.
     *
     * @param player The player's ID.
     * @return Their public key as Base64 text, or empty if they never did.
     */
    Optional<String> keyOf(@NonNull String player) {
        return state.shared(Parts.ACCOUNTS).all().stream()
                .filter(account -> account.player().equals(player))
                .map(Accounts.Account::key)
                .findFirst();
    }

    /**
     * Whether someone is called that already, or so much like it that nobody could tell them apart.
     *
     * @param player What a new player wants for an ID.
     * @return True if so.
     */
    public boolean isTaken(@NonNull String player) {
        return player.equalsIgnoreCase(session().host())
                || isGuest(player)
                || party.members().stream()
                        .anyMatch(
                                who ->
                                        state.get(Parts.CONTROL, who)
                                                .player()
                                                .equalsIgnoreCase(player));
    }

    private boolean isGuest(@NonNull String player) {
        return state.shared(Parts.ACCOUNTS).all().stream()
                .anyMatch(account -> account.player().equalsIgnoreCase(player));
    }

    /**
     * Remember a new player by their key, so that they are the same one when they come back.
     *
     * @param player The player's ID, which others see.
     * @param key Their public key as Base64 text.
     */
    public void register(@NonNull String player, @NonNull String key) {
        if (isGuest(player) || playerWith(key).isPresent()) {
            throw new IllegalArgumentException(player + " is registered already");
        }
        state.share(
                Parts.ACCOUNTS,
                state.shared(Parts.ACCOUNTS).with(new Accounts.Account(player, key)));
    }

    /**
     * Whose game it is.
     *
     * @return The ID of that player.
     */
    public String getHost() {
        return session().host();
    }

    /**
     * Give the player whose game it is another ID, as when others are to join a game that was
     * played alone. Their characters stay theirs. Nobody may be here yet.
     *
     * @param player The new ID.
     * @throws IllegalArgumentException If someone else has it.
     */
    public void callHost(@NonNull String player) {
        if (!players.isEmpty()) {
            throw new IllegalStateException("Someone is playing already");
        }
        final Session now = session();
        if (!player.equalsIgnoreCase(now.host()) && isTaken(player)) {
            throw new IllegalArgumentException("Someone else is called " + player);
        }
        party.of(now.host()).forEach(who -> state.attach(Parts.CONTROL, who, new Control(player)));
        state.share(Parts.SESSION, new Session(player, now.time(), now.paused(), now.hostPauses()));
    }

    /**
     * Have a creature that is already somewhere join the party.
     *
     * @param who The creature.
     * @param player The ID of the player in charge of it from now on.
     */
    public void recruit(@NonNull ThingId who, @NonNull String player) {
        final long entity = creature(who);
        awaken(entity);
        state.attach(Parts.CONTROL, entity, new Control(player));
    }

    /**
     * Find a creature.
     *
     * @param who What it is called.
     * @return The creature.
     * @throws IllegalArgumentException If there is none.
     */
    private long creature(@NonNull ThingId who) {
        final long entity =
                state.find(who)
                        .orElseThrow(() -> new IllegalArgumentException("There is no " + who));
        if (!Layout.isCreature(state.blueprint(entity))) {
            throw new IllegalArgumentException(who + " isn't a creature");
        }
        return entity;
    }

    /**
     * Make sure a creature can be told to do things and knows what is around it.
     *
     * @param entity The creature.
     */
    private void awaken(long entity) {
        if (state.get(Parts.ORDERS, entity) == null) {
            state.attach(Parts.ORDERS, entity, Orders.NONE);
        }
        perception.look(entity, session().time());
    }

    /**
     * Make sure a creature can do something to a thing it may not have seen yet.
     *
     * @param who The creature.
     * @param thing The thing, or {@link Names#NOBODY}.
     */
    private void prepare(long who, long thing) {
        awaken(who);
        if (thing != Names.NOBODY) {
            perception.learn(who, thing, session().time());
        }
    }

    /**
     * Tell a creature to do something, for those the computer runs. Players use {@link #receive}.
     *
     * @param who The creature.
     * @param step What to do.
     * @param then Whether to do it after what it already has to do, rather than instead.
     */
    public void order(@NonNull ThingId who, @NonNull Step step, boolean then) {
        final long entity = creature(who);
        awaken(entity);
        final Orders orders = state.get(Parts.ORDERS, entity);
        state.attach(
                Parts.ORDERS,
                entity,
                then && !orders.steps().isEmpty() ? orders.then(step) : Orders.only(step));
    }

    /**
     * Have a player join, new or returning. They are in charge of the same characters as before.
     *
     * @param player The player's ID. Whoever opened the way has made sure it is them.
     * @param client The way to them.
     */
    public void join(@NonNull String player, @NonNull Client client) {
        final Teller teller =
                new Teller(
                        state, surroundings, party, conversations, trades, stories, player, client);
        final boolean isNew = players.put(player, teller) == null;
        teller.send(new ToClient.Welcome(player, session().host()));
        if (isNew) {
            tellAll(MessageIds.PLAYER_JOINED, new ToClient.Value(MessageIds.PLAYER, player));
        }
        teller.update(situation());
    }

    /**
     * Have a player leave. Their characters stay, and the host can give them to someone else.
     *
     * @param player The player's ID.
     */
    public void leave(@NonNull String player) {
        if (players.remove(player) != null) {
            tellAll(MessageIds.PLAYER_LEFT, new ToClient.Value(MessageIds.PLAYER, player));
        }
    }

    /**
     * Take a request, which is looked at in the next step. Any thread may call this.
     *
     * @param player The ID of the player it came from.
     * @param message A {@link ToServer} as bytes. Anything else is ignored.
     */
    public void receive(@NonNull String player, byte @NonNull [] message) {
        requests.add(new Request(player, message));
    }

    /**
     * Tell every player something.
     *
     * @param message The ID of the message.
     * @param values What it is about.
     */
    private void tellAll(@NonNull String message, @NonNull ToClient.Value... values) {
        final ToClient.Told told = ToClient.Told.at(message, List.of(values), session().time());
        players.values().forEach(teller -> teller.send(told));
    }

    /**
     * Do what players asked for, let one step of time pass unless the game is paused, and tell
     * players what they notice.
     */
    public void tick() {
        final List<Runnable> checks = new ArrayList<>();
        // Only what is there now, so a flood of requests can't stop time
        for (int left = requests.size(); left > 0; --left) {
            final Request request = requests.remove();
            // Someone who left can't ask for anything any more
            if (players.containsKey(request.player())) {
                handle(request, checks);
            }
        }
        if (!session().paused()) {
            pass();
        }
        final ToClient.Situation situation = situation();
        players.values().forEach(teller -> teller.update(situation));
        checks.forEach(Runnable::run);
    }

    /**
     * Do what a player asked for.
     *
     * @param request The request.
     * @param after What to do once players were told what is new. This can add to it.
     */
    private void handle(@NonNull Request request, @NonNull List<Runnable> after) {
        final String player = request.player();
        final ToServer message;
        try {
            message = RecordTrees.fromBytes(ToServer.class, request.message());
        } catch (IllegalArgumentException e) {
            log.debug("Ignored a message that isn't one", e);
            return;
        }
        switch (message) {
            case ToServer.Order(ThingId who, Step step, boolean then) -> {
                final Long entity = own(player, who);
                if (entity != null) {
                    order(entity, step, then);
                }
            }
            case ToServer.Stop(ThingId who) -> {
                final Long entity = own(player, who);
                if (entity != null) {
                    state.detach(Parts.ROLLING, entity);
                    state.attach(Parts.ORDERS, entity, Orders.NONE);
                }
            }
            case ToServer.CarryOn(ThingId who) -> {
                final Long entity = own(player, who);
                if (entity != null) {
                    state.attach(Parts.ORDERS, entity, state.get(Parts.ORDERS, entity).carryOn());
                }
            }
            case ToServer.TakeTurns(ThingId who, boolean on) -> {
                final Long entity = own(player, who);
                if (entity != null && on) {
                    turns.start(entity, player);
                } else if (entity != null) {
                    turns.stop(entity, player);
                }
            }
            case ToServer.EndTurns(ThingId who) -> {
                final Long entity = own(player, who);
                if (entity != null) {
                    turns.endTurns(entity, player);
                }
            }
            case ToServer.EndTurn(ThingId who, boolean on) -> {
                final Long entity = own(player, who);
                if (entity != null) {
                    turns.endTurn(entity, on);
                }
            }
            case ToServer.Roll(ThingId who) -> {
                final Long entity = own(player, who);
                final Rolling rolling = entity == null ? null : Rolling.of(state, entity);
                if (rolling != null) {
                    state.attach(Parts.ROLLING, entity, new Rolling(rolling.step(), true));
                } else if (entity != null) {
                    conversations.roll(entity);
                }
            }
            case ToServer.Answer(ThingId who, int number, String reply) -> {
                final Long entity = own(player, who);
                if (entity != null) {
                    conversations.pick(entity, number, reply);
                }
            }
            case ToServer.EndTalk(ThingId who) -> {
                final Long entity = own(player, who);
                if (entity != null) {
                    conversations.end(entity, true);
                }
            }
            case ToServer.Deal deal -> {
                final Long entity = own(player, deal.who());
                if (entity != null) {
                    trades.offer(entity, deal);
                }
            }
            case ToServer.Pause(boolean on) -> pause(player, on);
            case ToServer.KeepPausing(boolean hostOnly) -> keepPausing(player, hostOnly);
            case ToServer.Give(ThingId who, String to) -> give(player, who, to);
            case ToServer.Check(int number) ->
                    after.add(() -> players.get(player).send(new ToClient.Checked(number)));
        }
    }

    /**
     * Tell one player something.
     *
     * @param player The player's ID.
     * @param message The ID of the message.
     * @param values What it is about.
     */
    private void tell(
            @NonNull String player, @NonNull String message, @NonNull ToClient.Value... values) {
        players.get(player).send(ToClient.Told.at(message, List.of(values), session().time()));
    }

    /**
     * The character a player wants to do something with.
     *
     * @param player The player's ID.
     * @param who What they called it.
     * @return The character, or null if they aren't in charge of it, which they are told.
     */
    private Long own(@NonNull String player, @NonNull ThingId who) {
        final Long entity = party.find(who);
        if (entity == null || !party.isOf(entity, player)) {
            tell(
                    player,
                    MessageIds.ORDER_NOT_YOURS,
                    new ToClient.Value(MessageIds.WHO, who.toString()));
            return null;
        }
        return entity;
    }

    /**
     * Have a character do something its player wants.
     *
     * @param who The character.
     * @param step What to do.
     * @param then Whether to do it after the rest.
     */
    private void order(long who, @NonNull Step step, boolean then) {
        final ThingId thing =
                switch (step) {
                    case Step.GoTo(ThingId to) -> to;
                    case Step.Follow(ThingId whom) -> whom;
                    case Step.Talk(ThingId whom) -> whom;
                    case Step.Trade(ThingId whom) -> whom;
                    case Step.Act act -> act.patient();
                    case Step.ActAt act -> act.instrument();
                    case Step.WalkTo walk -> null;
                    case Step.WalkInto walk -> null;
                    case Step.Leave leave -> null;
                };
        if (surroundings.isHelpless(who)) {
            party.tell(who, MessageIds.ACTION_HELPLESS);
            return;
        }
        if (thing != null) {
            party.inform(who, thing, true);
        }
        if (thing != null
                && (thing.equals(surroundings.id(who)) && !isForOneself(step)
                        || state.get(Parts.KNOWLEDGE, who).view(thing) == null)) {
            // Says the same about what isn't there and what none of the player's has noticed
            party.tell(
                    who,
                    MessageIds.THING_UNKNOWN,
                    new ToClient.Value(MessageIds.THING, thing.toString()));
            return;
        }
        final Orders orders = state.get(Parts.ORDERS, who);
        if (then && orders.steps().size() >= MOST_ORDERS) {
            party.tell(who, MessageIds.ORDER_TOO_MANY);
            return;
        }
        if (!then && !orders.held() && isHiding(step)) {
            // That is no reason to stop
            state.attach(Parts.ORDERS, who, orders.first(step));
            return;
        }
        state.attach(
                Parts.ORDERS,
                who,
                then && !orders.steps().isEmpty() ? orders.then(step) : Orders.only(step));
    }

    /** Whether it is only about walking so as not to be seen, or upright again. */
    private boolean isHiding(@NonNull Step step) {
        final Hiding hiding = state.getPacks().rules().hiding();
        return hiding != null
                && step instanceof Step.Act act
                && (act.action().equals(hiding.start()) || act.action().equals(hiding.stop()));
    }

    /**
     * Whether something can be done by a character to itself.
     *
     * @param step What.
     * @return True if so.
     */
    private boolean isForOneself(@NonNull Step step) {
        final ActionKind action =
                step instanceof Step.Act act
                        ? state.getPacks().rules().actions().get(act.action())
                        : null;
        return action != null && action.self() != ActionKind.Self.NEVER;
    }

    /**
     * Pause or go on, if the player may.
     *
     * @param player The player's ID.
     * @param on Whether to pause.
     */
    private void pause(@NonNull String player, boolean on) {
        final Session now = session();
        if (now.hostPauses() && !player.equals(now.host())) {
            tell(player, MessageIds.HOST_ONLY);
        } else if (now.paused() != on) {
            state.share(Parts.SESSION, new Session(now.host(), now.time(), on, now.hostPauses()));
            tellAll(
                    on ? MessageIds.PAUSE_ON : MessageIds.PAUSE_OFF,
                    new ToClient.Value(MessageIds.PLAYER, player));
        }
    }

    /**
     * Set who may pause, if the player is the host.
     *
     * @param player The player's ID.
     * @param hostOnly Whether only the host may.
     */
    private void keepPausing(@NonNull String player, boolean hostOnly) {
        final Session now = session();
        if (!player.equals(now.host())) {
            tell(player, MessageIds.HOST_ONLY);
        } else if (now.hostPauses() != hostOnly) {
            state.share(Parts.SESSION, new Session(now.host(), now.time(), now.paused(), hostOnly));
            tellAll(hostOnly ? MessageIds.PAUSE_KEPT : MessageIds.PAUSE_SHARED);
        }
    }

    /**
     * Put another player in charge of a character, if the player may.
     *
     * @param player The player's ID.
     * @param who What they called the character.
     * @param to The ID of the other player, who has to be here.
     */
    private void give(@NonNull String player, @NonNull ThingId who, @NonNull String to) {
        final Long entity =
                player.equals(session().host()) && party.find(who) != null
                        ? party.find(who)
                        : own(player, who);
        if (entity == null) {
            return;
        }
        if (!players.containsKey(to)) {
            tell(player, MessageIds.GIVE_NOBODY, new ToClient.Value(MessageIds.PLAYER, to));
            return;
        }
        state.attach(Parts.CONTROL, entity, new Control(to));
        tellAll(
                MessageIds.GIVEN,
                new ToClient.Value(MessageIds.WHO, who.toString()),
                new ToClient.Value(MessageIds.PLAYER, to));
    }

    /** Let one step of time pass. */
    private void pass() {
        turns.gather();
        turns.passTurns();
        final Session now = session();
        fights.pass(now.time());
        // Before anyone does anything, so what starts now has a whole round
        final Map<Integer, List<Long>> things = new HashMap<>();
        for (long thing : happenings.counted()) {
            final Encounter clock = turns.clock(thing);
            if (clock == null) {
                happenings.pass(thing);
            } else {
                things.computeIfAbsent(clock.id(), id -> new ArrayList<>()).add(thing);
            }
        }
        final List<Long> busy = surroundings.sorted(state.having(Parts.ORDERS));
        // Settled for everyone first, so nobody has two steps by walking out of an encounter
        final List<Long> free = new ArrayList<>();
        final Map<Integer, List<Long>> inside = new HashMap<>();
        for (long who : busy) {
            final InTurns own = state.get(Parts.IN_TURNS, who);
            if (own != null) {
                if (own.joined() && !own.ended() && !turns.encounter(own.encounter()).worldTurn()) {
                    free.add(who);
                }
                continue;
            }
            final Encounter around = turns.around(who);
            if (around == null) {
                free.add(who);
            } else {
                inside.computeIfAbsent(around.id(), id -> new ArrayList<>()).add(who);
            }
        }
        free.forEach(who -> actions.act(who, now.time()));
        for (Encounter encounter : turns.encounters().all()) {
            if (encounter.worldTurn()) {
                passWorldTurn(
                        encounter,
                        things.getOrDefault(encounter.id(), List.of()),
                        inside.getOrDefault(encounter.id(), List.of()));
            }
        }
        stories.refresh();
        watches.pass(now.time());
        conversations.pass();
        trades.pass();
        barks.pass(now.time());
        state.share(
                Parts.SESSION,
                new Session(now.host(), now.time() + 1, now.paused(), now.hostPauses()));
        busy.forEach(who -> perception.look(who, now.time() + 1));
    }

    /**
     * Let some of the world's turn in an encounter pass.
     *
     * @param encounter The encounter.
     * @param things What something happens to by itself there.
     * @param inside The creatures in it that don't take turns.
     */
    private void passWorldTurn(
            @NonNull Encounter encounter, @NonNull List<Long> things, @NonNull List<Long> inside) {
        final int steps = Math.min(WORLD_TURN_SPEED, encounter.stepsLeft());
        for (int i = 0; i < steps; ++i) {
            // Counting down to 0 is the same as counting up, once around
            final long time = -(long) (encounter.stepsLeft() - i);
            things.forEach(happenings::pass);
            inside.forEach(who -> actions.act(who, time));
            turns.countDown(encounter.id());
        }
    }

    /**
     * The party and the clock as players are told.
     *
     * @return What to tell them.
     */
    private ToClient.Situation situation() {
        final List<ToClient.Member> members = new ArrayList<>();
        for (long who : party.members()) {
            final String player = state.get(Parts.CONTROL, who).player();
            final InTurns own = state.get(Parts.IN_TURNS, who);
            if (own == null) {
                members.add(
                        new ToClient.Member(
                                surroundings.id(who),
                                player,
                                ToClient.Mode.REAL_TIME,
                                0,
                                0,
                                0,
                                0,
                                false,
                                isWaitingForDice(who),
                                Purse.of(state, who).amount()));
                continue;
            }
            final Encounter encounter = turns.encounter(own.encounter());
            final ToClient.Mode mode;
            if (!own.joined()) {
                mode = ToClient.Mode.JOINING;
            } else if (encounter.worldTurn()) {
                mode = ToClient.Mode.WORLD_TURN;
            } else {
                mode = ToClient.Mode.TURN;
            }
            members.add(
                    new ToClient.Member(
                            surroundings.id(who),
                            player,
                            mode,
                            encounter.id(),
                            encounter.round(),
                            own.moveLeft(),
                            own.actionsLeft(),
                            own.ended(),
                            isWaitingForDice(who),
                            Purse.of(state, who).amount()));
        }
        return new ToClient.Situation(session().paused(), session().hostPauses(), members);
    }

    private boolean isWaitingForDice(long who) {
        final Rolling rolling = Rolling.of(state, who);
        return rolling != null && !rolling.isRolled() || conversations.isWaitingForDice(who);
    }
}
