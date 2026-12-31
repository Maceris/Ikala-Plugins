package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.language.Choice;
import com.ikalagaming.rpg.language.Deed;
import com.ikalagaming.rpg.language.GameCommand;
import com.ikalagaming.rpg.language.ItemCard;
import com.ikalagaming.rpg.language.Known;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.language.Places;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.rules.Check;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Talks;
import com.ikalagaming.textcommand.Answer;
import com.ikalagaming.textcommand.Reply;

import lombok.NonNull;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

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

    /** How many things "it" could mean besides what was clicked last. */
    private static final int MOST_MENTIONED = 4;

    private final ReentrantLock lock = new ReentrantLock();
    private final LoadedPacks packs;

    /** The conversations in earshot, and the quests. */
    private final Conversations talks;

    /** The language the player types in. */
    private PackLanguage language;

    private final Narration narration;
    private final Surface surface;

    /** What the server said last about the quests, or null. */
    private ToClient.Quests quests;

    /** What the server said last about conversations, or null. */
    private ToClient.Talking talking;

    /** What the player's characters trade in, by who does. */
    private final Map<ThingId, Bargain> bargains = new LinkedHashMap<>();

    /** What the player knows of each thing. */
    private final Map<ThingId, ThingView> things = new HashMap<>();

    /** Whose names the player knows, besides those of their own characters. */
    private List<ThingId> introduced = List.of();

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

    /** How often each character was told to stop. */
    private final Map<ThingId, Integer> stops = new HashMap<>();

    /** What is left to do once the character is done with what it does now. */
    private Waiting waiting;

    /** Goes up whenever the player knows something new. */
    private int version;

    /** What {@link #now} gave last, or null. */
    private Moment moment;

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
     * @param asking How that was asked.
     * @param options How each option of the question was written.
     */
    private record Asked(
            @NonNull String text,
            @NonNull List<List<ThingId>> mentioned,
            @NonNull List<Reply<ThingId>> replies,
            @NonNull Answer.Unclear<ThingId> question,
            @NonNull String asking,
            @NonNull List<String> options) {
        private Asked(@NonNull String text, @NonNull List<List<ThingId>> mentioned) {
            this(text, mentioned, List.of(), NOTHING_ASKED, "", List.of());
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
        talks = new Conversations(packs, narration);
    }

    /**
     * Go on with what people talk about now, and in other words.
     *
     * @param talks What they talk about, from the same packs with the same maps, things and rules.
     * @param languages The languages to use, the wanted one first.
     */
    public void refresh(@NonNull Talks talks, @NonNull List<PackLanguage> languages) {
        lock.lock();
        try {
            packs.take(talks);
            language = languages.getFirst();
            narration.use(languages);
            if (talking != null) {
                this.talks.update(talking.all(), known(), own());
            }
            if (quests != null) {
                this.talks.update(quests.all());
            }
            ++version;
        } finally {
            lock.unlock();
        }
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
                case ToClient.Plan plan -> {
                    plans.put(plan.who(), plan);
                    // It may be about to do something else than what was rolled for just now
                    if (!surface.asksForRolls() && rolling().contains(plan.who())) {
                        surface.send(new ToServer.Roll(plan.who()));
                    }
                }
                case ToClient.Told told -> tell(told);
                case ToClient.Lost lost -> lose(lost);
                case ToClient.Introduced now -> introduced = now.all();
                case ToClient.Said said -> talks.hear(said, known()).forEach(surface::print);
                case ToClient.Barked barked -> talks.hear(barked, known()).forEach(surface::print);
                case ToClient.Talking now -> converse(now);
                case ToClient.Trades now -> trade(now);
                case ToClient.Quests now -> {
                    quests = now;
                    talks.update(now.all())
                            .forEach(
                                    task ->
                                            surface.print(
                                                    new Line(
                                                            talks.written(task, known()),
                                                            Line.Kind.QUEST,
                                                            List.of(),
                                                            null)));
                }
                case ToClient.Checked now -> checked = now.number();
            }
            ++version;
            goOn();
        } finally {
            lock.unlock();
        }
    }

    /** Write what can be answered, unless the player sees it. */
    private void tellAnswers(@NonNull Conversation talk) {
        if (!surface.showsTalks()) {
            surface.print(
                    new Line(
                            talks.written(talk, known()),
                            Line.Kind.QUESTION,
                            List.of(talk.with()),
                            null));
        }
    }

    private void converse(@NonNull ToClient.Talking now) {
        talking = now;
        final Conversation before = talk();
        for (Conversation talk : talks.update(now.all(), known(), own())) {
            tellAnswers(talk);
        }
        final Conversation after = talk();
        if (after != null && (before == null || before.number() != after.number())) {
            // Numbers are for what was asked last
            asked = null;
        }
    }

    private void trade(@NonNull ToClient.Trades now) {
        bargains.keySet()
                .removeIf(who -> now.all().stream().noneMatch(trade -> trade.who().equals(who)));
        for (ToClient.Trade trade : now.all()) {
            final Bargain before = bargains.get(trade.who());
            if (before != null && before.with().equals(trade.with())) {
                bargains.put(trade.who(), before.update(trade));
                continue;
            }
            final Bargain begun = Bargain.of(trade);
            bargains.put(trade.who(), begun);
            // What was said before it is read by now
            talks.forget(trade.who());
            if (!surface.showsTalks()) {
                say(
                        MessageIds.TRADE_BEGUN,
                        Map.of(
                                MessageIds.WHO,
                                trade.who(),
                                MessageIds.THING,
                                trade.with(),
                                MessageIds.MONEY,
                                new Narration.Money(trade.money())));
                if (trade.attitude() != null) {
                    say(
                            MessageIds.TRADE_ATTITUDE,
                            Map.of(
                                    MessageIds.WHO,
                                    trade.who(),
                                    MessageIds.THING,
                                    trade.with(),
                                    MessageIds.WORDS,
                                    narration.attitude(trade.attitude())));
                }
                print(wares(begun));
            }
        }
    }

    /** Everything for sale, a line for each kind of thing and price. */
    private String wares(@NonNull Bargain bargain) {
        if (bargain.wares().isEmpty()) {
            return narration.say(
                    MessageIds.TRADE_WARES_NONE, known(), Map.of(MessageIds.THING, bargain.with()));
        }
        final Map<String, List<ThingId>> alike = new LinkedHashMap<>();
        bargain.wares()
                .forEach(
                        (thing, price) ->
                                alike.computeIfAbsent(
                                                narration.title(thing, known()) + price,
                                                kind -> new ArrayList<>())
                                        .add(thing));
        return alike.values().stream()
                .map(
                        same ->
                                priced(
                                        MessageIds.TRADE_WARE,
                                        same,
                                        bargain.wares().get(same.getFirst())))
                .collect(Collectors.joining("\n"));
    }

    private String priced(@NonNull String message, @NonNull List<ThingId> all, long amount) {
        return narration.say(
                message,
                known(),
                Map.of(
                        MessageIds.THINGS,
                        all,
                        MessageIds.MONEY,
                        new Narration.Money((int) Math.min(amount, Integer.MAX_VALUE))));
    }

    /** Tell what is laid out in a trade. */
    private String laidOut(@NonNull Bargain bargain) {
        final List<String> out = new ArrayList<>();
        if (!bargain.offered().isEmpty()) {
            out.add(priced(MessageIds.TRADE_OFFERED, bargain.offered(), bargain.offeredValue()));
        }
        if (bargain.pays() > 0) {
            out.add(
                    narration.say(
                            MessageIds.TRADE_OFFERED_MONEY,
                            known(),
                            Map.of(MessageIds.MONEY, new Narration.Money(bargain.pays()))));
        }
        if (!bargain.wanted().isEmpty()) {
            out.add(priced(MessageIds.TRADE_WANTED, bargain.wanted(), bargain.wantedValue()));
        }
        if (bargain.earns() > 0) {
            out.add(
                    narration.say(
                            MessageIds.TRADE_WANTED_MONEY,
                            known(),
                            Map.of(MessageIds.MONEY, new Narration.Money(bargain.earns()))));
        }
        return out.isEmpty()
                ? narration.say(MessageIds.TRADE_EMPTY, known(), Map.of())
                : String.join("\n", out);
    }

    /**
     * Do something typed that is about a trade.
     *
     * @param who The character.
     * @param command What.
     * @param thing The thing it is about, or null.
     */
    private void trade(@NonNull ThingId who, @NonNull GameCommand command, ThingId thing) {
        final Bargain bargain = bargains.get(who);
        if (bargain == null) {
            say(MessageIds.TRADE_NOBODY, Map.of());
            return;
        }
        final boolean isBought = command == GameCommand.BUY || command == GameCommand.ASK_FOR;
        if (thing != null && !(isBought ? bargain.wares() : bargain.goods()).containsKey(thing)) {
            say(MessageIds.TRADE_NOT_WARE, Map.of(MessageIds.THING, thing));
            return;
        }
        switch (command) {
            case BUY, SELL -> deal(bargain.only(thing));
            case OFFER, ASK_FOR -> layOut(bargain.toggle(thing, world()::isFrom));
            case BALANCE -> layOut(bargain.balanced(member(who).money()));
            case WARES -> print(wares(bargain) + "\n" + laidOut(bargain));
            default -> deal(bargain);
        }
    }

    private void layOut(@NonNull Bargain bargain) {
        bargains.put(bargain.who(), bargain);
        print(laidOut(bargain));
    }

    private void deal(@NonNull Bargain bargain) {
        final String obstacle = bargain.obstacle(member(bargain.who()).money());
        if (obstacle == null) {
            surface.send(bargain.deal());
            check();
        } else {
            print(why(obstacle, bargain));
        }
    }

    private String why(@NonNull String obstacle, @NonNull Bargain bargain) {
        return narration.say(
                obstacle,
                known(),
                MessageIds.TRADE_EMPTY.equals(obstacle)
                        ? Map.of()
                        : Map.of(MessageIds.WHO, bargain.who(), MessageIds.THING, bargain.with()));
    }

    /**
     * Why there can't be a deal.
     *
     * @param bargain What is laid out.
     * @return It in words, or nothing if the player knows of no reason.
     */
    public String obstacle(@NonNull Bargain bargain) {
        lock.lock();
        try {
            final ToClient.Member member = member(bargain.who());
            final String out = member == null ? null : bargain.obstacle(member.money());
            return out == null ? "" : why(out, bargain);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Change what is laid out in a trade.
     *
     * @param who The character who trades. Nothing happens if it doesn't.
     * @param how What to do with it.
     */
    private void change(@NonNull ThingId who, @NonNull UnaryOperator<Bargain> how) {
        whenReady(() -> bargains.computeIfPresent(who, (id, bargain) -> how.apply(bargain)));
    }

    /**
     * Lay something out in a trade, or take it back.
     *
     * @param who The character who trades.
     * @param thing The thing.
     */
    public void layOut(@NonNull ThingId who, @NonNull ThingId thing) {
        change(who, bargain -> bargain.toggle(thing, world()::isFrom));
    }

    /**
     * Lay out money in a trade.
     *
     * @param who The character who trades.
     * @param pays How much is offered, in the smallest coin.
     * @param earns How much is wanted.
     */
    public void layOutMoney(@NonNull ThingId who, int pays, int earns) {
        change(who, bargain -> bargain.withMoney(pays, earns));
    }

    /**
     * Lay out as much money in a trade as one side is short of.
     *
     * @param who The character who trades.
     */
    public void balance(@NonNull ThingId who) {
        change(who, bargain -> bargain.balanced(member(who).money()));
    }

    /**
     * Swap what is laid out in a trade.
     *
     * @param who The character who trades.
     * @param isSettled Whether money makes up for the difference, whatever of it is laid out.
     */
    public void deal(@NonNull ThingId who, boolean isSettled) {
        whenReady(
                () -> {
                    final Bargain bargain = bargains.get(who);
                    if (bargain != null) {
                        deal(isSettled ? bargain.settled() : bargain);
                    }
                });
    }

    /**
     * Buy or sell one thing for money.
     *
     * @param who The character who trades.
     * @param thing The thing.
     */
    public void dealIn(@NonNull ThingId who, @NonNull ThingId thing) {
        whenReady(
                () -> {
                    final Bargain bargain = bargains.get(who);
                    if (bargain != null) {
                        deal(bargain.only(thing));
                    }
                });
    }

    /** The conversation that typing can answer in, or null. */
    private Conversation talk() {
        final Conversation mine = self == null ? null : talks.of(self);
        if (mine != null && !mine.isOver()) {
            return mine;
        }
        return own().stream()
                .map(talks::of)
                .filter(talk -> talk != null && !talk.isOver())
                .findFirst()
                .orElse(null);
    }

    /**
     * Pick something to answer in a conversation.
     *
     * @param talk The conversation.
     * @param picked Which of the answers.
     */
    private void pick(@NonNull Conversation talk, @NonNull Conversation.Answer picked) {
        if (isHeldByDice(talk.who())) {
            say(MessageIds.ROLL_FIRST, Map.of());
            return;
        }
        asked = null;
        if (picked.isMenu()) {
            tellAnswers(talks.open(talk.who(), picked.reply()));
            return;
        }
        if (picked.reason() != null) {
            print(picked.reason());
            return;
        }
        surface.send(new ToServer.Answer(talk.who(), talk.number(), picked.reply()));
        check();
    }

    /**
     * Pick something to answer in the conversation of one of the player's characters.
     *
     * @param who The character.
     * @param answer Which of the answers, from 0. Nothing happens if there is no such answer.
     */
    public void reply(@NonNull ThingId who, int answer) {
        whenReady(
                () -> {
                    final Conversation talk = talks.of(who);
                    if (talk != null
                            && own().contains(who)
                            && answer >= 0
                            && answer < talk.answers().size()) {
                        pick(talk, talk.answers().get(answer));
                    }
                });
    }

    /**
     * Take back an answer that waits for dice.
     *
     * @param who The character who talks.
     */
    public void takeBack(@NonNull ThingId who) {
        whenReady(
                () -> {
                    final Conversation talk = talks.of(who);
                    if (talk != null && talk.rolling() != null) {
                        surface.send(new ToServer.Answer(who, talk.number(), null));
                    }
                });
    }

    /**
     * Be done with a conversation, whether it is over or not. One of someone else's characters is
     * only no longer shown until something else is said in it.
     *
     * @param who The character who talks.
     */
    public void endTalk(@NonNull ThingId who) {
        whenReady(
                () -> {
                    final Conversation talk = talks.of(who);
                    if (talk != null && !talk.isOver() && own().contains(who)) {
                        surface.send(new ToServer.EndTalk(who));
                    }
                    talks.forget(who);
                });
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
                ++version;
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
        return isDone(who) || plan.held() || isTalking(who, plan) || isTrading(who, plan);
    }

    private boolean isTrading(@NonNull ThingId who, @NonNull ToClient.Plan plan) {
        final Bargain bargain = bargains.get(who);
        return bargain != null && new Step.Trade(bargain.with()).equals(plan.steps().getFirst());
    }

    /** Whether a character is in the middle of a conversation, and it is the player's turn. */
    private boolean isTalking(@NonNull ThingId who, @NonNull ToClient.Plan plan) {
        final Conversation talk = talks.of(who);
        return talk != null
                && !talk.isOver()
                // Something else goes on before one can answer
                && !talk.answers().isEmpty()
                // Without anyone to ask, the dice are on their way
                && (surface.asksForRolls() || !member(who).rolling())
                && new Step.Talk(talk.with()).equals(plan.steps().getFirst());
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
        return Known.of(things.values(), own()).introducedTo(introduced);
    }

    private void say(@NonNull String message, @NonNull Map<String, ?> values) {
        final List<ThingId> about =
                values.values().stream()
                        .filter(ThingId.class::isInstance)
                        .map(ThingId.class::cast)
                        .toList();
        surface.print(
                new Line(narration.say(message, known(), values), Line.Kind.ANSWER, about, null));
    }

    private void print(@NonNull String text, @NonNull ThingId... about) {
        surface.print(new Line(text, Line.Kind.ANSWER, List.of(about), null));
    }

    private void tell(@NonNull ToClient.Told told) {
        final boolean isOwnArrival =
                MessageIds.PLAYER_JOINED.equals(told.message())
                        && told.values().contains(new ToClient.Value(MessageIds.PLAYER, player));
        if (isOwnArrival) {
            return;
        }
        final Map<String, String> values = new HashMap<>();
        told.values().forEach(value -> values.put(value.name(), value.value()));
        if (MessageIds.TALK_OVER.equals(told.message())) {
            talks.forget(ThingId.parse(values.get(MessageIds.WHO)));
        }
        final List<ThingId> about =
                Stream.of(MessageIds.THING, MessageIds.WHO, MessageIds.INSTRUMENT)
                        .map(values::get)
                        .filter(Objects::nonNull)
                        .map(ThingId::parse)
                        .toList();
        final String detail =
                values.containsKey(MessageIds.DICE)
                        ? narration.say(MessageIds.CHECK_DETAIL, known(), values)
                        : null;
        // First, since whoever shows dice may want to keep the rest back until they lie still
        if (values.containsKey(MessageIds.DICE) && values.containsKey(MessageIds.WHO)) {
            tellRoll(ThingId.parse(values.get(MessageIds.WHO)), values);
        }
        final String text = narration.tell(told, known());
        if (MessageIds.TALK_ROLLED.equals(told.message())) {
            talks.add(ThingId.parse(values.get(MessageIds.WHO)), text);
        }
        surface.print(new Line(text, Line.Kind.TOLD, about, detail));
        if (values.containsKey(MessageIds.DEGREE) && !about.isEmpty()) {
            narration
                    .degree(values.get(MessageIds.DEGREE))
                    .ifPresent(word -> show(about.getFirst(), word, Floating.PLAIN));
        }
    }

    /**
     * Show how a roll went that a player had to decide on.
     *
     * @param who Who does what was rolled for.
     * @param values What was told about it.
     */
    private void tellRoll(@NonNull ThingId who, @NonNull Map<String, String> values) {
        final ToClient.Member member = member(who);
        final Check check =
                values.containsKey(MessageIds.SKILL)
                        ? packs.rules().skills().check()
                        : checkOf(plans.get(who));
        // They are how they were before the roll
        if (member == null || !member.rolling() || !own().contains(who) || check == null) {
            return;
        }
        final String degree = values.get(MessageIds.DEGREE);
        surface.show(
                new Rolled(
                        who,
                        Arrays.stream(values.get(MessageIds.DICE).split(","))
                                .map(String::strip)
                                .filter(die -> !die.isEmpty())
                                .map(Integer::valueOf)
                                .toList(),
                        values.get(MessageIds.TOTAL),
                        values.get(MessageIds.AGAINST),
                        check.degrees().getFirst().name().equals(degree),
                        narration.degree(degree).orElse("")));
    }

    /** The check for what a character is about to do, or null if it does nothing with one. */
    private Check checkOf(ToClient.Plan plan) {
        if (plan == null
                || plan.steps().isEmpty()
                || !(plan.steps().getFirst() instanceof Step.Act act)) {
            return null;
        }
        final String check = packs.rules().actions().get(act.action()).check();
        return check == null ? null : packs.rules().checks().get(check);
    }

    /**
     * Take in that something lost hit points, or whatever the rules call it.
     *
     * @param lost What, and how much.
     */
    private void lose(@NonNull ToClient.Lost lost) {
        final Info.Health health = packs.rules().info().health();
        final BigDecimal amount = BigDecimal.valueOf(lost.amount(), DECIMALS).stripTrailingZeros();
        show(
                lost.thing(),
                "-" + amount.toPlainString(),
                health.colors().getOrDefault(lost.why(), Floating.PLAIN));
        surface.print(
                new Line(
                        narration.say(
                                health.say(),
                                known(),
                                Map.of(MessageIds.THING, lost.thing(), MessageIds.AMOUNT, amount)),
                        Line.Kind.NUMBERS,
                        List.of(lost.thing()),
                        null));
    }

    private void show(@NonNull ThingId thing, @NonNull String text, int color) {
        final ThingView view = things.get(thing);
        if (view != null) {
            surface.show(new Floating(thing, view.at(), text, color));
        }
    }

    /**
     * Take in what the clock does now.
     *
     * @param now The party and the clock.
     */
    private void clock(@NonNull ToClient.Situation now) {
        final ToClient.Member before = member(self);
        final Set<ThingId> asked = rolling();
        situation = now;
        final List<ThingId> own = own();
        if (!surface.asksForRolls()) {
            rolling().stream()
                    .filter(who -> !asked.contains(who))
                    .forEach(who -> surface.send(new ToServer.Roll(who)));
        }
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

    /** The player's characters who wait for a roll. */
    private Set<ThingId> rolling() {
        return own().stream().filter(who -> member(who).rolling()).collect(Collectors.toSet());
    }

    /**
     * Roll for what one of the player's characters is about to do.
     *
     * @param who The character. Nothing happens if it doesn't wait for that.
     */
    public void roll(@NonNull ThingId who) {
        whenReady(() -> surface.send(new ToServer.Roll(who)));
    }

    /**
     * Have one of the player's characters do nothing anymore.
     *
     * @param who The character.
     */
    public void stop(@NonNull ThingId who) {
        whenReady(() -> surface.send(new ToServer.Stop(who)));
    }

    /**
     * Tell that the character's turn has begun, once. Someone who joins in the middle of one hears
     * about the clock before they know who they are.
     */
    private void tellTurn() {
        final ToClient.Member now = member(self);
        if (isTurnNews && now != null && things.containsKey(self)) {
            isTurnNews = false;
            final String text =
                    narration.say(
                            MessageIds.TURNS_NOW,
                            known(),
                            Map.of(
                                    MessageIds.WHO,
                                    now.who(),
                                    MessageIds.ROUND,
                                    now.round(),
                                    MessageIds.METERS,
                                    BigDecimal.valueOf(now.moveLeft(), DECIMALS)
                                            .stripTrailingZeros(),
                                    MessageIds.ACTIONS,
                                    now.actionsLeft()));
            surface.print(new Line(text, Line.Kind.TURN, List.of(now.who()), null));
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
            print(narration.arrive(view.at().map(), known(), List.of()));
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

    private KnownWorld world() {
        final Bargain bargain = self == null ? null : bargains.get(self);
        return new KnownWorld(packs, self, own(), things.values())
                .introducedTo(introduced)
                .with(places)
                .trading(
                        bargain == null
                                ? KnownWorld.Stock.NONE
                                : new KnownWorld.Stock(
                                        bargain.with(),
                                        bargain.wares().keySet(),
                                        bargain.goods().keySet()));
    }

    private void understand(@NonNull String text) {
        final Conversation talk = talk();
        if (talk != null) {
            final int number = asked == null ? number(text) - 1 : -1;
            final Conversation.Answer called =
                    number >= 0 && number < talk.answers().size()
                            ? talk.answers().get(number)
                            : talk.called(text);
            if (called != null) {
                pick(talk, called);
                return;
            }
        }
        final KnownWorld world = world();
        final Answer<ThingId> answer = language.understand(text, world, mentioned);
        if (!(answer instanceof Answer.Understood<ThingId>)) {
            // Not a whole new thing to do, so it may be what was asked about
            final Reply<ThingId> reply = asked == null ? null : reply(text, world);
            if (reply != null) {
                takeReply(reply, world);
                return;
            }
            final Conversation.Answer part = talk == null ? null : talk.partly(text);
            if (part != null) {
                pick(talk, part);
                return;
            }
        }
        answer(new Asked(text, mentioned), answer, world);
    }

    /**
     * Go on with what was typed, now that more of it is clear.
     *
     * @param reply What was said to the question about it.
     * @param world What the player knows.
     */
    private void takeReply(@NonNull Reply<ThingId> reply, @NonNull KnownWorld world) {
        final List<Reply<ThingId>> replies = new ArrayList<>(asked.replies());
        replies.add(reply);
        final Asked before = asked;
        answer(
                new Asked(
                        before.text(),
                        before.mentioned(),
                        replies,
                        before.question(),
                        before.asking(),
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
            begin(clear.who(), world.deeds(clear), false, true);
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
                                question.text(),
                                question.options());
                surface.print(
                        new Line(
                                text(question),
                                Line.Kind.QUESTION,
                                unclear.options().stream().filter(things::containsKey).toList(),
                                null));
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
        print(out.toString());
    }

    private static String text(@NonNull Narration.Question question) {
        final StringBuilder out = new StringBuilder(question.text());
        for (int i = 0; i < question.options().size(); ++i) {
            out.append("\n  ").append(i + 1).append(". ").append(question.options().get(i));
        }
        return out.toString();
    }

    /**
     * Begin with something the player wants.
     *
     * @param who Who is to do it.
     * @param deeds What.
     * @param then Whether to do it after what they do already.
     * @param isTold Whether to say where they go, for someone who may not see it.
     */
    private void begin(
            @NonNull ThingId who, @NonNull List<Deed> deeds, boolean then, boolean isTold) {
        if (!then && deeds.stream().anyMatch(this::isKeptFromRolling) && isHeldByDice(who)) {
            say(MessageIds.ROLL_FIRST, Map.of());
            return;
        }
        if (then && waiting != null && waiting.who().equals(who)) {
            final List<Deed> all = new ArrayList<>(waiting.deeds());
            all.addAll(deeds);
            waiting = new Waiting(who, all);
            return;
        }
        if (deeds.stream().anyMatch(Deed.Do.class::isInstance)) {
            // Just looking doesn't keep anyone from what they are at
            waiting = null;
        }
        if (isTold && deeds.getFirst() instanceof Deed.Do(Step step)) {
            setOut(who, step);
        }
        carryOut(who, deeds, then);
    }

    /** Whether a character's player has to roll or call that off before it does anything else. */
    private boolean isHeldByDice(@NonNull ThingId who) {
        return surface.asksForRolls() && member(who).rolling();
    }

    /** Whether something would drop what is about to be rolled for. */
    private boolean isKeptFromRolling(@NonNull Deed deed) {
        return switch (deed) {
            case Deed.Do what -> true;
            case Deed.Command command ->
                    command.what() == GameCommand.END_TURN
                            || command.what() == GameCommand.END_TURNS;
        };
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
                    case Step.Talk(ThingId whom) when isFar(who, whom) -> whom;
                    case Step.Trade(ThingId whom) when isFar(who, whom) -> whom;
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
     * @param then Whether to do it after what they do already.
     */
    private void carryOut(@NonNull ThingId who, @NonNull List<Deed> deeds, boolean then) {
        boolean isBusy = then;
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
            carryOut(now.who(), now.deeds(), false);
        }
    }

    private void carryOut(@NonNull ThingId who, @NonNull GameCommand command, ThingId thing) {
        switch (command) {
            case LOOK_AROUND -> {
                print(narration.lookAround(things.get(who).at().map(), known(), List.of()));
                tellPlaces(who);
            }
            case LOOK_AT -> {
                if (things.containsKey(thing)) {
                    print(narration.look(thing, known(), List.of()), thing);
                } else {
                    say(MessageIds.LOOK_PLAIN, Map.of(MessageIds.THING, thing));
                }
            }
            case LOOK_IN -> {
                // Why they didn't get there was told already
                if (things.containsKey(thing) && isClose(who, thing)) {
                    print(narration.lookInto(thing, known()), thing);
                    surface.open(who, thing);
                }
            }
            case INSPECT -> {
                if (things.containsKey(thing)) {
                    print(
                            String.join("\n", narration.card(thing, known(), List.of()).plain()),
                            thing);
                    surface.examine(thing);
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
                final Conversation talk = talks.of(who);
                if (talk != null && talk.rolling() != null) {
                    // Only what is rolled for is called off, like with the button for it
                    surface.send(new ToServer.Answer(who, talk.number(), null));
                    return;
                }
                stops.merge(who, 1, Integer::sum);
                surface.send(new ToServer.Stop(who));
                if (talk != null && !talk.isOver()) {
                    surface.send(new ToServer.EndTalk(who));
                }
            }
            case QUESTS -> tellQuests();
            case CARRY_ON ->
                    surface.send(
                            situation.paused()
                                    ? new ToServer.Pause(false)
                                    : new ToServer.CarryOn(who));
            case TAKE_TURNS -> surface.send(new ToServer.TakeTurns(who, true));
            case LEAVE_TURNS -> surface.send(new ToServer.TakeTurns(who, false));
            case END_TURN -> {
                surface.send(new ToServer.EndTurn(who, true));
                final ThingId next = who.equals(self) ? next() : null;
                if (next != null) {
                    playAs(next);
                }
            }
            case END_TURNS -> surface.send(new ToServer.EndTurns(who));
            case KEEP_TURN -> surface.send(new ToServer.EndTurn(who, false));
            case ROLL -> {
                if (member(who).rolling()) {
                    surface.send(new ToServer.Roll(who));
                } else {
                    say(MessageIds.ROLL_NOTHING, Map.of());
                }
            }
            case PAUSE -> surface.send(new ToServer.Pause(true));
            case HELP -> say(MessageIds.HELP, Map.of());
            case SAVE -> surface.save();
            case QUIT -> surface.quit();
            case BUY, SELL, OFFER, ASK_FOR, BALANCE, DEAL, WARES -> trade(who, command, thing);
            case GO_TO, LEAVE, FOLLOW, TALK, TRADE ->
                    throw new IllegalArgumentException(command + " is for the server");
        }
    }

    private void tellQuests() {
        final List<Task> left = talks.tasks().stream().filter(task -> !task.isOver()).toList();
        if (left.isEmpty()) {
            say(MessageIds.QUEST_NONE, Map.of());
        }
        left.forEach(task -> print(talks.told(task, known())));
    }

    /** Whoever else of the player's could act now, or null. */
    private ThingId next() {
        final Moment now = now();
        return now == null ? null : now.nextInTurn(self);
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
        final List<ThingView> packed = known.on(who, Relation.CARRIED_BY);
        final int money = member(who).money();
        final List<String> out = new ArrayList<>();
        if (held.isEmpty() && worn.isEmpty() && packed.isEmpty()) {
            out.add(narration.say(MessageIds.CARRY_NOTHING, known, Map.of(MessageIds.WHO, who)));
        }
        list(MessageIds.CARRY_HELD, MessageIds.WHO, who, held, out);
        list(MessageIds.CARRY_WORN, MessageIds.WHO, who, worn, out);
        list(MessageIds.CARRY_PACKED, MessageIds.WHO, who, packed, out);
        final List<ThingView> all = new ArrayList<>(held);
        all.addAll(worn);
        all.addAll(packed);
        for (ThingView thing : all) {
            list(
                    MessageIds.LOOK_IN,
                    MessageIds.THING,
                    thing.id(),
                    known.on(thing.id(), Relation.IN),
                    out);
        }
        if (money > 0) {
            out.add(
                    narration.say(
                            MessageIds.CARRY_MONEY,
                            known,
                            Map.of(
                                    MessageIds.WHO,
                                    who,
                                    MessageIds.MONEY,
                                    new Narration.Money(money))));
        }
        print(String.join("\n", out));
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

    /**
     * All the player knows now. It is the same object as long as nothing changes.
     *
     * @return It, or null before they are {@link #isReady ready}.
     */
    public Moment now() {
        lock.lock();
        try {
            if (!isReady()) {
                return null;
            }
            if (moment == null || moment.version() != version) {
                moment =
                        new Moment(
                                version,
                                world(),
                                known(),
                                self,
                                own(),
                                situation,
                                plans,
                                stops,
                                talks.all(),
                                talks.tasks(),
                                List.copyOf(bargains.values()),
                                asked == null
                                        ? null
                                        : new Moment.Question(
                                                asked.asking(),
                                                asked.question().options(),
                                                asked.options()));
            }
            return moment;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Do something that was clicked, the same way as if it was typed. It isn't told that someone
     * sets out for it, since that is plain to see.
     *
     * @param action The ID of an action or a {@link GameCommand}.
     * @param involved Who and what it involves, by role.
     * @param then Whether to do it after what the character does already.
     */
    public void act(@NonNull String action, @NonNull Map<String, ThingId> involved, boolean then) {
        whenReady(() -> act(self, action, involved, then));
    }

    /**
     * Do something with one of the player's characters, whoever they play right now.
     *
     * @param who The character. Nothing happens if it isn't theirs.
     * @param action The ID of an action or a {@link GameCommand}.
     * @param involved Who and what it involves, by role.
     * @param then Whether to do it after what the character does already.
     */
    public void act(
            @NonNull ThingId who,
            @NonNull String action,
            @NonNull Map<String, ThingId> involved,
            boolean then) {
        whenReady(
                () -> {
                    if (own().contains(who)) {
                        asked = null;
                        involved.values().forEach(this::remember);
                        begin(
                                who,
                                world().actingAs(who).deeds(KnownWorld.order(action, involved)),
                                then,
                                false);
                    }
                });
    }

    /**
     * Have one of the player's characters stay with another, without a word about it.
     *
     * @param who The character. Nothing happens if it isn't theirs.
     * @param whom Whom to follow, or null to stop.
     */
    public void follow(@NonNull ThingId who, ThingId whom) {
        whenReady(
                () -> {
                    if (own().contains(who) && !isHeldByDice(who)) {
                        surface.send(
                                whom == null
                                        ? new ToServer.Stop(who)
                                        : new ToServer.Order(who, new Step.Follow(whom), false));
                        check();
                    }
                });
    }

    /**
     * Everything there is to show about a thing.
     *
     * @param thing The thing.
     * @return Its card, or null if the player doesn't know it.
     */
    public ItemCard card(@NonNull ThingId thing) {
        lock.lock();
        try {
            return things.containsKey(thing) ? narration.card(thing, known(), List.of()) : null;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Do something to a place that was clicked, such as throwing something there.
     *
     * @param action The ID of an action that can be aimed at places.
     * @param at The place, on the character's map.
     * @param instrument What to do it with.
     * @param turn How much further to turn that if it ends up there, in thousandths of a degree.
     * @param then Whether to do it after what the character does already.
     */
    public void actAt(
            @NonNull String action,
            @NonNull Point at,
            @NonNull ThingId instrument,
            int turn,
            boolean then) {
        whenReady(() -> actAt(self, action, at, instrument, turn, then));
    }

    /**
     * Do something to a place with one of the player's characters, whoever they play right now.
     *
     * @param who The character. Nothing happens if it isn't theirs.
     * @param action The ID of an action that can be aimed at places.
     * @param at The place, on the character's map.
     * @param instrument What to do it with.
     * @param turn How much further to turn that if it ends up there, in thousandths of a degree.
     * @param then Whether to do it after what the character does already.
     */
    public void actAt(
            @NonNull ThingId who,
            @NonNull String action,
            @NonNull Point at,
            @NonNull ThingId instrument,
            int turn,
            boolean then) {
        whenReady(
                () -> {
                    if (own().contains(who)) {
                        asked = null;
                        remember(instrument);
                        begin(
                                who,
                                world().actingAs(who).deedsAt(action, at, instrument, turn),
                                then,
                                false);
                    }
                });
    }

    /**
     * Walk to a place that was clicked.
     *
     * @param at The place, on the character's map.
     * @param then Whether to do it after what the character does already.
     */
    public void walk(@NonNull Point at, boolean then) {
        whenReady(
                () -> {
                    asked = null;
                    final String map = things.get(self).at().map();
                    begin(self, List.of(new Deed.Do(new Step.WalkTo(map, at))), then, false);
                });
    }

    /**
     * Play another of the player's characters from now on.
     *
     * @param who The character. Nothing happens if it isn't theirs.
     */
    public void select(@NonNull ThingId who) {
        whenReady(
                () -> {
                    if (!who.equals(self) && own().contains(who)) {
                        playAs(who);
                    }
                });
    }

    /**
     * Do something that isn't about a thing, such as {@link GameCommand#END_TURN}.
     *
     * @param command What.
     */
    public void command(@NonNull GameCommand command) {
        whenReady(() -> begin(self, List.of(new Deed.Command(command, null)), false, false));
    }

    /**
     * Pick an option of the question about something typed.
     *
     * @param option Which, from 0. Nothing happens if there is no such option.
     */
    public void answer(int option) {
        whenReady(
                () -> {
                    if (asked != null
                            && option >= 0
                            && option < asked.question().options().size()) {
                        takeReply(option(asked.question(), option), world());
                    }
                });
    }

    /**
     * Answer the question about something typed with a thing that was clicked.
     *
     * @param thing The thing.
     * @return Whether there is a question it could be the answer to.
     */
    public boolean answer(@NonNull ThingId thing) {
        lock.lock();
        try {
            if (!isReady() || asked == null || asked.question().action() == null) {
                return false;
            }
            final List<ThingId> options = asked.question().options();
            final int option = options.indexOf(thing);
            if (option < 0 && !options.isEmpty()) {
                return false;
            }
            takeReply(
                    option < 0
                            ? new Reply<>(
                                    asked.question().action(),
                                    asked.question().role(),
                                    List.of(thing),
                                    true)
                            : option(asked.question(), option),
                    world());
            ++version;
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** Forget the question about something typed, and what it was about. */
    public void dropQuestion() {
        whenReady(() -> asked = null);
    }

    private void whenReady(@NonNull Runnable what) {
        lock.lock();
        try {
            if (isReady()) {
                what.run();
                ++version;
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Have "it" mean something that was clicked, unless that is unclear.
     *
     * @param thing The thing.
     */
    private void remember(@NonNull ThingId thing) {
        if (thing.equals(self) || Places.isPlace(thing)) {
            return;
        }
        final List<List<ThingId>> all = new ArrayList<>(List.of(List.of(thing)));
        mentioned.stream()
                .filter(one -> !one.equals(all.getFirst()))
                .limit(MOST_MENTIONED)
                .forEach(all::add);
        mentioned = all;
    }

    /**
     * Whether someone is close enough to a thing to look into it.
     *
     * @param who The character.
     * @param thing The thing.
     * @return True if so, as far as the player knows.
     */
    public boolean isNear(@NonNull ThingId who, @NonNull ThingId thing) {
        lock.lock();
        try {
            return isClose(who, thing);
        } finally {
            lock.unlock();
        }
    }

    /**
     * What there is in something.
     *
     * @param thing The thing.
     * @return A text about it, or an empty one if the player doesn't know the thing.
     */
    public String inside(@NonNull ThingId thing) {
        lock.lock();
        try {
            return things.containsKey(thing) ? narration.lookInto(thing, known()) : "";
        } finally {
            lock.unlock();
        }
    }

    /**
     * What to call something that can be done.
     *
     * @param choice What.
     * @return Its name and what it does.
     */
    public Narration.Label label(@NonNull Choice choice) {
        return label(choice.action());
    }

    /**
     * What to call something that can be done.
     *
     * @param action The ID of the action.
     * @return Its name and what it does.
     */
    public Narration.Label label(@NonNull String action) {
        return narration.label(action);
    }

    /**
     * What to call something that is added to a roll.
     *
     * @param add What the rules call it.
     * @return Its name.
     */
    public String bonus(@NonNull String add) {
        return narration.bonus(add);
    }

    /**
     * Say why something can't be done.
     *
     * @param reason Why.
     * @return The text.
     */
    public String say(@NonNull Choice.Reason reason) {
        lock.lock();
        try {
            return narration.say(reason.message(), known(), reason.about());
        } finally {
            lock.unlock();
        }
    }

    /**
     * What it is called that someone thinks of someone.
     *
     * @param attitude What the rules call it, or null if they have no word for it.
     * @return The word, or nothing.
     */
    public String attitude(String attitude) {
        return attitude == null ? "" : narration.attitude(attitude);
    }

    /**
     * How much money someone of the party has.
     *
     * @param who Who.
     * @return It in a few letters, or nothing if the packs know no money.
     */
    public String money(@NonNull ThingId who) {
        lock.lock();
        try {
            return packs.rules().info().money() == null ? "" : coins(member(who).money());
        } finally {
            lock.unlock();
        }
    }

    /**
     * An amount of money.
     *
     * @param amount How much, in the smallest coin.
     * @return It in a few letters.
     */
    public String coins(long amount) {
        lock.lock();
        try {
            return narration.say(
                    MessageIds.PURSE,
                    known(),
                    Map.of(
                            MessageIds.MONEY,
                            new Narration.Money((int) Math.min(amount, Integer.MAX_VALUE))));
        } finally {
            lock.unlock();
        }
    }

    /**
     * What to call a thing or a place on a label.
     *
     * @param thing What.
     * @return The name.
     */
    public String title(@NonNull ThingId thing) {
        lock.lock();
        try {
            return narration.title(thing, known());
        } finally {
            lock.unlock();
        }
    }

    /**
     * What is to be seen of a thing.
     *
     * @param thing The thing.
     * @return The remarks, or none if the player doesn't know it.
     */
    public List<String> remarks(@NonNull ThingId thing) {
        lock.lock();
        try {
            return things.containsKey(thing) ? narration.remarks(thing, known()) : List.of();
        } finally {
            lock.unlock();
        }
    }
}
