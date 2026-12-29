package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.language.Deed;
import com.ikalagaming.rpg.language.GameCommand;
import com.ikalagaming.rpg.language.Known;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.language.Places;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.textcommand.Answer;
import com.ikalagaming.textcommand.Reply;

import lombok.NonNull;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.IntStream;

/**
 * Plays the game by text: takes what the server says and what the player types, and tells the
 * player what comes of both in their language. It knows nothing but what it was told, and decides
 * nothing.
 *
 * <p>The server and the player can use it from different threads.
 */
public final class TextPlayer {

    /** Thousandths, as decimals. */
    private static final int DECIMALS = 3;

    /** From how far away it is worth telling that someone walks to something first. */
    private static final int FAR = 2500;

    private final ReentrantLock lock = new ReentrantLock();
    private final LoadedPacks packs;

    /** The language the player types in. */
    private final PackLanguage language;

    private final Narration narration;
    private final Surface surface;

    /** What the player knows of each thing. */
    private final Map<ThingId, ThingView> things = new HashMap<>();

    /** The areas the player knows. */
    private final Set<ThingId> places = new LinkedHashSet<>();

    /** What each of the player's characters has to do. */
    private final Map<ThingId, ToClient.Plan> plans = new HashMap<>();

    /** The map each of the player's characters was on when its surroundings were last told. */
    private final Map<ThingId, String> maps = new HashMap<>();

    /** The player's ID, or empty before the server said. */
    private String player = "";

    /** The party and the clock, or null before the server said. */
    private ToClient.Situation situation;

    /** The character that is typed for, or null before there is one. */
    private ThingId self;

    /** What "it" could mean. */
    private List<List<ThingId>> mentioned = List.of();

    /** What isn't clear and was asked, or null. */
    private Asked asked;

    /** Whether the character's turn has begun and the player wasn't told yet. */
    private boolean isTurnNews;

    /** What is left to do once the character is done with what it does now. */
    private Waiting waiting;

    /** How often the server was asked to say when it is up to date. */
    private int checks;

    /** The last of those it answered. */
    private int checked;

    /**
     * Something typed that isn't clear.
     *
     * @param text What was typed.
     * @param mentioned What "it" could mean then.
     * @param replies What was said to earlier questions about it.
     * @param question What isn't clear now.
     * @param options How each option of the question was written.
     */
    private record Asked(
            @NonNull String text,
            @NonNull List<List<ThingId>> mentioned,
            @NonNull List<Reply<ThingId>> replies,
            @NonNull Answer.Unclear<ThingId> question,
            @NonNull List<String> options) {
        private Asked(@NonNull String text, @NonNull List<List<ThingId>> mentioned) {
            this(text, mentioned, List.of(), NOTHING_ASKED, List.of());
        }
    }

    /**
     * Things to do later.
     *
     * @param who Who has to do them.
     * @param deeds What.
     */
    private record Waiting(@NonNull ThingId who, @NonNull List<Deed> deeds) {}

    /**
     * Start playing.
     *
     * @param packs The packs, the same that the server has.
     * @param languages The languages to use. What the first one lacks is said in the next, but only
     *     the first is understood.
     * @param surface The way to the server and to the player.
     */
    public TextPlayer(
            @NonNull LoadedPacks packs,
            @NonNull List<PackLanguage> languages,
            @NonNull Surface surface) {
        this.packs = packs;
        this.surface = surface;
        language = languages.getFirst();
        narration = new Narration(packs, languages);
    }

    /**
     * Take in something the server says.
     *
     * @param message What.
     */
    public void hear(@NonNull ToClient message) {
        lock.lock();
        try {
            switch (message) {
                case ToClient.Welcome welcome -> player = welcome.you();
                case ToClient.Seen seen -> {
                    seen.things().forEach(view -> things.put(view.id(), view));
                    seen.things().stream()
                            .map(view -> view.at().map())
                            .distinct()
                            .forEach(
                                    map -> places.addAll(Places.seen(packs, map, things.values())));
                    arrive();
                    tellTurn();
                }
                case ToClient.Forgotten forgotten -> forgotten.things().forEach(things::remove);
                case ToClient.Situation now -> clock(now);
                case ToClient.Plan plan -> plans.put(plan.who(), plan);
                case ToClient.Told told -> tell(told);
                case ToClient.Checked now -> checked = now.number();
            }
            goOn();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether the player knows whom they play and where that is. Until then, what they type means
     * nothing.
     *
     * @return True once the server told them.
     */
    public boolean isReady() {
        lock.lock();
        try {
            return self != null && things.containsKey(self);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Take in something the player types. It is ignored before they are {@link #isReady ready}.
     *
     * @param typed What.
     */
    public void type(@NonNull String typed) {
        lock.lock();
        try {
            final String text = typed.strip();
            if (isReady() && !text.isEmpty()) {
                understand(text);
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether everything typed so far is done, as far as it gets done by itself.
     *
     * @return False while something is still going on.
     */
    public boolean isIdle() {
        lock.lock();
        try {
            return isReady()
                    && checked == checks
                    && (situation.paused()
                            || waiting == null && own().stream().allMatch(this::isStill));
        } finally {
            lock.unlock();
        }
    }

    private boolean isStill(@NonNull ThingId who) {
        // What the rest of the world does with its turn ends by itself
        if (member(who).mode() == ToClient.Mode.WORLD_TURN) {
            return false;
        }
        final ToClient.Plan plan = plans.get(who);
        return isDone(who) || plan.held();
    }

    /**
     * Whether a character did all it was told to. Following someone never ends, so it doesn't
     * count.
     *
     * @param who The character.
     * @return True if so.
     */
    private boolean isDone(@NonNull ThingId who) {
        final ToClient.Plan plan = plans.get(who);
        return plan == null
                || plan.steps().isEmpty()
                || plan.steps().getFirst() instanceof Step.Follow;
    }

    /**
     * The player's characters.
     *
     * @return What they are called.
     */
    private List<ThingId> own() {
        return situation == null
                ? List.of()
                : situation.party().stream()
                        .filter(member -> member.player().equals(player))
                        .map(ToClient.Member::who)
                        .toList();
    }

    private Known known() {
        return Known.of(things.values(), own());
    }

    private void say(@NonNull String message, @NonNull Map<String, ?> values) {
        surface.print(narration.say(message, known(), values));
    }

    private void tell(@NonNull ToClient.Told told) {
        final boolean isOwnArrival =
                MessageIds.PLAYER_JOINED.equals(told.message())
                        && told.values().contains(new ToClient.Value(MessageIds.PLAYER, player));
        if (!isOwnArrival) {
            surface.print(narration.tell(told, known()));
        }
    }

    /**
     * Take in what the clock does now.
     *
     * @param now The party and the clock.
     */
    private void clock(@NonNull ToClient.Situation now) {
        final ToClient.Member before = member(self);
        situation = now;
        final List<ThingId> own = own();
        if (!own.contains(self)) {
            // Whoever it was is someone else's now
            self = own.isEmpty() ? null : own.getFirst();
        }
        final ToClient.Member after = member(self);
        if (after != null
                && after.mode() == ToClient.Mode.TURN
                && (before == null
                        || !before.who().equals(after.who())
                        || before.mode() != ToClient.Mode.TURN
                        || before.round() != after.round())) {
            isTurnNews = true;
            tellTurn();
        }
    }

    /**
     * Tell that the character's turn has begun, once. Someone who joins in the middle of one hears
     * about the clock before they know who they are.
     */
    private void tellTurn() {
        final ToClient.Member now = member(self);
        if (isTurnNews && now != null && things.containsKey(self)) {
            isTurnNews = false;
            say(
                    MessageIds.TURNS_NOW,
                    Map.of(
                            MessageIds.WHO,
                            now.who(),
                            MessageIds.ROUND,
                            now.round(),
                            MessageIds.METERS,
                            BigDecimal.valueOf(now.moveLeft(), DECIMALS).stripTrailingZeros(),
                            MessageIds.ACTIONS,
                            now.actionsLeft()));
        }
    }

    private ToClient.Member member(ThingId who) {
        return situation == null
                ? null
                : situation.party().stream()
                        .filter(member -> member.who().equals(who))
                        .findFirst()
                        .orElse(null);
    }

    /** Tell what is around if the character that is typed for came to another map. */
    private void arrive() {
        final ThingView view = self == null ? null : things.get(self);
        if (view != null && !view.at().map().equals(maps.put(self, view.at().map()))) {
            surface.print(narration.arrive(view.at().map(), known(), List.of()));
            tellPlaces(self);
        }
    }

    /**
     * Tell where one can go on the same map. Without seeing it there is no other way to know.
     *
     * @param who Who is there.
     */
    private void tellPlaces(@NonNull ThingId who) {
        final Position at = things.get(who).at();
        final List<ThingId> others =
                places.stream()
                        .filter(place -> place.map().equals(at.map()))
                        .filter(place -> !Places.contains(packs, place, at.at()))
                        .toList();
        if (!others.isEmpty()) {
            say(MessageIds.LOOK_PLACES, Map.of(MessageIds.THINGS, others));
        }
    }

    private void understand(@NonNull String text) {
        final KnownWorld world = new KnownWorld(packs, self, own(), things.values()).with(places);
        final Answer<ThingId> answer = language.understand(text, world, mentioned);
        if (answer instanceof Answer.Understood<ThingId> || asked == null) {
            answer(new Asked(text, mentioned), answer, world);
            return;
        }
        // Not a whole new thing to do, so it may be what was asked about
        final Reply<ThingId> reply = reply(text, world);
        if (reply == null) {
            answer(new Asked(text, mentioned), answer, world);
            return;
        }
        final List<Reply<ThingId>> replies = new ArrayList<>(asked.replies());
        replies.add(reply);
        final Asked before = asked;
        answer(
                new Asked(
                        before.text(),
                        before.mentioned(),
                        replies,
                        before.question(),
                        before.options()),
                language.understand(before.text(), world, before.mentioned(), replies),
                world);
    }

    /** Stands for a question before there is one. */
    private static final Answer.Unclear<ThingId> NOTHING_ASKED =
            new Answer.Unclear<>(Answer.Reason.MISSING, null, null, "", List.of());

    /**
     * Understand something as the reply to what was asked: the number of an option, a name, or a
     * part of how only one option was written.
     *
     * @param text What was typed.
     * @param world What the player knows.
     * @return The reply, or null if it isn't one.
     */
    private Reply<ThingId> reply(@NonNull String text, @NonNull KnownWorld world) {
        final Answer.Unclear<ThingId> question = asked.question();
        final int number = number(text);
        if (number > 0 && number <= question.options().size()) {
            return option(question, number - 1);
        }
        final Reply<ThingId> reply = language.reply(text, question, world).orElse(null);
        if (reply != null) {
            return reply;
        }
        final String part = text.toLowerCase(Locale.ROOT);
        final List<Integer> fitting =
                IntStream.range(0, asked.options().size())
                        .filter(i -> asked.options().get(i).toLowerCase(Locale.ROOT).contains(part))
                        .boxed()
                        .toList();
        return fitting.size() == 1 ? option(question, fitting.getFirst()) : null;
    }

    private static Reply<ThingId> option(@NonNull Answer.Unclear<ThingId> question, int option) {
        return new Reply<>(
                question.action(), question.role(), List.of(question.options().get(option)), true);
    }

    /**
     * Read a number written in digits, in whatever script.
     *
     * @param text The text.
     * @return The number, or 0 if it isn't one that could be an option's.
     */
    private static int number(@NonNull String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Do what was typed, ask about it, or tell what is wrong with it.
     *
     * @param about What was typed and said about it so far.
     * @param answer How it was understood.
     * @param world What the player knew.
     */
    private void answer(
            @NonNull Asked about, @NonNull Answer<ThingId> answer, @NonNull KnownWorld world) {
        if (answer instanceof Answer.Understood<ThingId> clear) {
            asked = null;
            mentioned = clear.mentioned();
            begin(clear.who(), world.deeds(clear));
            return;
        }
        if (answer instanceof Answer.Unclear<ThingId> unclear) {
            final Narration.Question question = narration.ask(unclear, known(), self).orElse(null);
            if (question != null) {
                asked =
                        new Asked(
                                about.text(),
                                about.mentioned(),
                                about.replies(),
                                unclear,
                                question.options());
                surface.print(text(question));
                return;
            }
            if (unclear.reason() == Answer.Reason.NOT_THEIRS) {
                say(
                        MessageIds.TYPED_NOT_THEIRS,
                        Map.of(MessageIds.THING, unclear.options().getFirst()));
                return;
            }
        }
        final StringBuilder out = new StringBuilder(narration.answer(answer).orElse(""));
        if (answer instanceof Answer.Unknown<ThingId> unknown) {
            language.suggest(unknown.words(), world)
                    .ifPresent(
                            other ->
                                    out.append(' ')
                                            .append(
                                                    narration.say(
                                                            MessageIds.TYPED_SUGGESTION,
                                                            known(),
                                                            Map.of(MessageIds.OTHER, other))));
        }
        surface.print(out.toString());
    }

    private static String text(@NonNull Narration.Question question) {
        final StringBuilder out = new StringBuilder(question.text());
        for (int i = 0; i < question.options().size(); ++i) {
            out.append("\n  ").append(i + 1).append(". ").append(question.options().get(i));
        }
        return out.toString();
    }

    /**
     * Begin with what was typed.
     *
     * @param who Who is to do it.
     * @param deeds What.
     */
    private void begin(@NonNull ThingId who, @NonNull List<Deed> deeds) {
        if (deeds.stream().anyMatch(Deed.Do.class::isInstance)) {
            // Just looking doesn't keep anyone from what they are at
            waiting = null;
        }
        if (deeds.getFirst() instanceof Deed.Do(Step step)) {
            setOut(who, step);
        }
        carryOut(who, deeds);
    }

    /**
     * Tell that someone goes somewhere, if that takes a while.
     *
     * @param who Who.
     * @param step What they do first.
     */
    private void setOut(@NonNull ThingId who, @NonNull Step step) {
        final ThingId to =
                switch (step) {
                    case Step.GoTo(ThingId thing) when isFar(who, thing) -> thing;
                    case Step.Act act when isFar(who, act.patient()) -> act.patient();
                    case Step.WalkInto(String map, String area) -> Places.area(map, area);
                    default -> null;
                };
        if (to != null) {
            say(MessageIds.WALK_STARTED, Map.of(MessageIds.WHO, who, MessageIds.THING, to));
        } else if (step instanceof Step.Follow(ThingId whom) && !whom.equals(who)) {
            say(MessageIds.FOLLOW_STARTED, Map.of(MessageIds.WHO, who, MessageIds.THING, whom));
        }
    }

    private boolean isFar(@NonNull ThingId who, @NonNull ThingId thing) {
        return isOnSameMap(who, thing) && !isClose(who, thing);
    }

    private boolean isClose(@NonNull ThingId who, @NonNull ThingId thing) {
        return isOnSameMap(who, thing)
                && things.get(who).at().at().distance(things.get(thing).at().at()) <= FAR;
    }

    private boolean isOnSameMap(@NonNull ThingId who, @NonNull ThingId thing) {
        final ThingView from = things.get(who);
        final ThingView to = things.get(thing);
        return from != null && to != null && from.at().map().equals(to.at().map());
    }

    /**
     * Do things in order. What the game itself does has to wait for what the character does before
     * it.
     *
     * @param who Who is to do it.
     * @param deeds What.
     */
    private void carryOut(@NonNull ThingId who, @NonNull List<Deed> deeds) {
        boolean isBusy = false;
        for (int i = 0; i < deeds.size(); ++i) {
            switch (deeds.get(i)) {
                case Deed.Do(Step step) -> {
                    surface.send(new ToServer.Order(who, step, isBusy));
                    isBusy = true;
                }
                case Deed.Command command -> {
                    if (isBusy) {
                        waiting = new Waiting(who, List.copyOf(deeds.subList(i, deeds.size())));
                        check();
                        return;
                    }
                    carryOut(who, command.what(), command.thing());
                }
            }
        }
        check();
    }

    /** Find out when the server is done with what it was asked, which it does in its own time. */
    private void check() {
        surface.send(new ToServer.Check(++checks));
    }

    /** Go on with what had to wait, if it can. */
    private void goOn() {
        if (waiting != null && checked == checks && isDone(waiting.who())) {
            final Waiting now = waiting;
            waiting = null;
            carryOut(now.who(), now.deeds());
        }
    }

    private void carryOut(@NonNull ThingId who, @NonNull GameCommand command, ThingId thing) {
        switch (command) {
            case LOOK_AROUND -> {
                surface.print(narration.lookAround(things.get(who).at().map(), known(), List.of()));
                tellPlaces(who);
            }
            case LOOK_AT -> {
                if (things.containsKey(thing)) {
                    surface.print(narration.look(thing, known(), List.of()));
                } else {
                    say(MessageIds.LOOK_PLAIN, Map.of(MessageIds.THING, thing));
                }
            }
            case LOOK_IN -> {
                // Why they didn't get there was told already
                if (things.containsKey(thing) && isClose(who, thing)) {
                    surface.print(narration.lookInto(thing, known()));
                }
            }
            case INSPECT -> {
                if (things.containsKey(thing)) {
                    surface.print(
                            String.join("\n", narration.card(thing, known(), List.of()).plain()));
                } else {
                    say(MessageIds.LOOK_PLAIN, Map.of(MessageIds.THING, thing));
                }
            }
            case INVENTORY -> takeInventory(who);
            case PARTY ->
                    situation
                            .party()
                            .forEach(
                                    member ->
                                            say(
                                                    MessageIds.PARTY_MEMBER,
                                                    Map.of(
                                                            MessageIds.WHO,
                                                            member.who(),
                                                            MessageIds.PLAYER,
                                                            member.player())));
            case PLAY_AS -> playAs(thing);
            case STOP -> {
                waiting = null;
                surface.send(new ToServer.Stop(who));
            }
            case CARRY_ON ->
                    surface.send(
                            situation.paused()
                                    ? new ToServer.Pause(false)
                                    : new ToServer.CarryOn(who));
            case TAKE_TURNS -> surface.send(new ToServer.TakeTurns(who, true));
            case LEAVE_TURNS -> surface.send(new ToServer.TakeTurns(who, false));
            case END_TURN -> surface.send(new ToServer.EndTurn(who));
            case PAUSE -> surface.send(new ToServer.Pause(true));
            case HELP -> say(MessageIds.HELP, Map.of());
            case SAVE -> surface.save();
            case QUIT -> surface.quit();
            case GO_TO, LEAVE, FOLLOW ->
                    throw new IllegalArgumentException(command + " is for the server");
        }
    }

    /**
     * Tell whether the game was saved.
     *
     * @param isDone Whether it was.
     */
    public void saved(boolean isDone) {
        lock.lock();
        try {
            say(isDone ? MessageIds.SAVE_DONE : MessageIds.SAVE_FAILED, Map.of());
        } finally {
            lock.unlock();
        }
    }

    private void playAs(@NonNull ThingId who) {
        if (!own().contains(who)) {
            say(MessageIds.TYPED_NOT_THEIRS, Map.of(MessageIds.THING, who));
            return;
        }
        self = who;
        mentioned = List.of();
        say(MessageIds.PARTY_SELECTED, Map.of(MessageIds.WHO, who));
        arrive();
    }

    private void takeInventory(@NonNull ThingId who) {
        final Known known = known();
        final List<ThingView> held = known.on(who, Relation.HELD_BY);
        final List<ThingView> worn = known.on(who, Relation.WORN_BY);
        if (held.isEmpty() && worn.isEmpty()) {
            say(MessageIds.CARRY_NOTHING, Map.of(MessageIds.WHO, who));
            return;
        }
        final List<String> out = new ArrayList<>();
        list(MessageIds.CARRY_HELD, MessageIds.WHO, who, held, out);
        list(MessageIds.CARRY_WORN, MessageIds.WHO, who, worn, out);
        final List<ThingView> all = new ArrayList<>(held);
        all.addAll(worn);
        for (ThingView thing : all) {
            list(
                    MessageIds.LOOK_IN,
                    MessageIds.THING,
                    thing.id(),
                    known.on(thing.id(), Relation.IN),
                    out);
        }
        surface.print(String.join("\n", out));
    }

    private void list(
            @NonNull String message,
            @NonNull String name,
            @NonNull ThingId about,
            @NonNull List<ThingView> there,
            @NonNull List<String> out) {
        if (!there.isEmpty()) {
            out.add(
                    narration.say(
                            message,
                            known(),
                            Map.of(
                                    name,
                                    about,
                                    MessageIds.THINGS,
                                    there.stream().map(ThingView::id).toList())));
        }
    }
}
