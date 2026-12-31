package com.ikalagaming.rpg.server;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Hiding;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.rules.Skills;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Consequence;
import com.ikalagaming.rpg.talk.TalkFacts;
import com.ikalagaming.rpg.talk.Topic;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Has characters talk to people. A conversation goes on while the character does other things, as
 * long as both stay close.
 */
@Slf4j
final class Conversations {

    /** How far apart two can be who talk, in thousandths of a meter. */
    private static final int FURTHEST = 4000;

    /** How far away one still hears what is said, in thousandths of a meter. */
    private static final int EARSHOT = 10_000;

    /** The most lines that can follow each other by themselves. More is a mistake in a pack. */
    private static final int LONGEST = 100;

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Told what is said. */
    private final Party party;

    /** Keeps quests and what is remembered. */
    private final Stories stories;

    /** Has come true what comes of it. */
    private final Consequences consequences;

    /** Rolls dice. */
    private final Happenings happenings;

    /** Runs what only scripts can do. */
    private final Scripts scripts;

    /** Knows how conversations go. */
    private DialogRunner<Formula, Consequence> runner;

    /** What it goes through. */
    private Map<String, Dialog<Formula, Consequence>> dialogs;

    Conversations(
            @NonNull GameState state,
            @NonNull Surroundings surroundings,
            @NonNull Party party,
            @NonNull Stories stories,
            @NonNull Consequences consequences,
            @NonNull Happenings happenings,
            @NonNull Scripts scripts) {
        this.state = state;
        this.surroundings = surroundings;
        this.party = party;
        this.stories = stories;
        this.consequences = consequences;
        this.happenings = happenings;
        this.scripts = scripts;
        dialogs = state.getPacks().talks().dialogs();
        runner = new DialogRunner<>(dialogs);
    }

    /** Who has which part in a dialog, and how things are for them. */
    /** Go on with what people talk about now, from the lines that are still there. */
    void refresh() {
        final Map<String, Dialog<Formula, Consequence>> before = dialogs;
        dialogs = state.getPacks().talks().dialogs();
        runner = new DialogRunner<>(dialogs);
        for (long who : surroundings.sorted(state.having(Parts.TALK))) {
            final Talk talk = state.get(Parts.TALK, who);
            if (!runner.has(talk.place())) {
                end(who, true);
            } else if (talk.picked() != null && !isSame(before, talk)) {
                // The player picked something else than what it is now
                state.attach(Parts.TALK, who, talk.pick(null));
            }
        }
    }

    private boolean isSame(
            @NonNull Map<String, Dialog<Formula, Consequence>> before, @NonNull Talk talk) {
        final String name = DialogRunner.named(talk.picked());
        final Dialog.Reply<Formula, Consequence> now = reply(talk);
        return now != null && now.equals(before.get(talk.dialog()).replies().get(name));
    }

    private final class Stage implements DialogRunner.Stage<Formula> {
        private final String dialog;
        private final long who;
        private final ThingId with;

        /** Those who are there, by role, the one who talks first. */
        private final Map<String, Long> cast = new LinkedHashMap<>();

        private final Names names;

        /** Whether everyone is there without whom it can't go on. */
        private boolean isComplete = true;

        Stage(@NonNull String dialog, long who, long with) {
            this.dialog = dialog;
            this.who = who;
            this.with = surroundings.id(with);
            cast.put(Dialog.ACTOR, who);
            final var about = state.getPacks().talks().dialogs().get(dialog);
            about.cast()
                    .forEach(
                            (role, member) -> {
                                final long found =
                                        member.isPartner() ? with : closest(member.who(), with);
                                if (found != Names.NOBODY) {
                                    cast.put(role, found);
                                } else if (!member.isOptional()) {
                                    isComplete = false;
                                }
                            });
            names = stories.names(who, role -> cast.getOrDefault(role, Names.NOBODY));
        }

        /** The closest of a kind who could take part, or nobody. */
        private long closest(@NonNull String kind, long partner) {
            final Position at = state.whereIs(partner);
            return surroundings.thingsOn(at.map()).stream()
                    .filter(
                            one ->
                                    !cast.containsValue(one)
                                            && one != partner
                                            && stories.isKind(one, kind)
                                            && !surroundings.isHelpless(one)
                                            && isWithin(partner, one, EARSHOT))
                    .min(
                            Comparator.comparingDouble(
                                    one -> state.whereIs(one).at().distance(at.at())))
                    .orElse(Names.NOBODY);
        }

        @Override
        public boolean isTrue(@NonNull Formula test) {
            return test.isTrue(names);
        }

        @Override
        public List<String> found(@NonNull String use) {
            // The only thing there is to find so far
            final long partner = partner();
            final Names asked =
                    stories.names(
                            who,
                            role ->
                                    switch (role) {
                                        case Rules.ACTOR -> who;
                                        case Topic.OTHER -> partner;
                                        default -> Names.NOBODY;
                                    });
            return state.getPacks().talks().topics().values().stream()
                    .filter(topic -> topic.test() == null || topic.test().isTrue(asked))
                    .map(Topic::id)
                    .toList();
        }

        @Override
        public boolean isThere(@NonNull String role) {
            return cast.containsKey(role);
        }

        @Override
        public boolean wasPicked(@NonNull String reply) {
            return stories.of(who).heard().contains(heard(reply));
        }

        @Override
        public boolean isSettled(@NonNull String reply) {
            return stories.isSettled(heard(reply));
        }

        @Override
        public String obstacle(@NonNull DialogRunner.Place place, @NonNull String reply) {
            return Conversations.this.obstacle(this, place, reply);
        }

        Consequences.People people() {
            return new Consequences.People(names, List.copyOf(cast.values()));
        }

        /** Whom it is with, who is the first of the cast. */
        long partner() {
            return cast.getOrDefault(
                    state.getPacks().talks().dialogs().get(dialog).partner(), Names.NOBODY);
        }

        Memory.Heard heard(@NonNull String name) {
            return new Memory.Heard(with, dialog, name);
        }

        /** Have come true what does before anyone fights or trades or a script runs. */
        void carryOut(@NonNull List<Consequence> effects) {
            for (Consequence effect : effects) {
                if (!(effect instanceof Consequence.Fight
                        || effect instanceof Consequence.Trade
                        || effect instanceof Consequence.Run)) {
                    consequences.carryOut(people(), effect);
                }
            }
        }

        List<ToClient.Part> parts() {
            final List<ToClient.Part> out = new ArrayList<>();
            cast.forEach((role, one) -> out.add(new ToClient.Part(role, surroundings.id(one))));
            out.sort(Comparator.comparing(ToClient.Part::role));
            return out;
        }
    }

    /**
     * Whether two are close enough to hear each other.
     *
     * @param one One.
     * @param other The other.
     * @return True if so.
     */
    boolean isInEarshot(long one, long other) {
        return isWithin(one, other, EARSHOT);
    }

    private boolean isWithin(long one, long other, int distance) {
        final Position from = state.whereIs(one);
        final Position to = state.whereIs(other);
        return from.map().equals(to.map()) && from.at().distance(to.at()) <= distance;
    }

    /**
     * Have a character talk to someone it stands next to.
     *
     * @param who The character.
     * @param with Whom to talk to.
     * @return The ID of the message about why that can't be, or null if they talk.
     */
    String start(long who, long with) {
        return Guard.isBusy(state.get(Parts.GUARD, with))
                ? MessageIds.TALK_NOT_NOW
                : start(who, with, null);
    }

    /**
     * Have someone start a conversation with a character, or the other way around.
     *
     * @param who The character.
     * @param with Who it is with.
     * @param line The name of the line to begin with, or null for however it usually begins.
     * @return The ID of the message about why that can't be, or null if they talk.
     */
    String start(long who, long with, String line) {
        final Talk before = state.get(Parts.TALK, who);
        final ThingId partner = surroundings.id(with);
        if (before != null && before.with().equals(partner)) {
            return null;
        }
        final Dialog<Formula, Consequence> dialog =
                state.get(Parts.CONTROL, with) != null
                        ? null
                        : state.getPacks()
                                .talks()
                                .of(state.blueprint(with).id(), state.getPacks().definitions());
        if (dialog == null) {
            return MessageIds.TALK_NOTHING;
        }
        if (surroundings.isHelpless(with) || state.get(Parts.FOE, with) != null) {
            return MessageIds.TALK_NOT_NOW;
        }
        if (scripts.isIn(partner)
                || state.having(Parts.BARGAIN).stream()
                        .anyMatch(
                                one ->
                                        one != who
                                                && state.get(Parts.BARGAIN, one)
                                                        .with()
                                                        .equals(partner))) {
            return MessageIds.TALK_BUSY;
        }
        if (state.having(Parts.TALK).stream()
                .anyMatch(one -> one != who && state.get(Parts.TALK, one).with().equals(partner))) {
            return MessageIds.TALK_BUSY;
        }
        final Stage stage = new Stage(dialog.id(), who, with);
        final DialogRunner.Place place =
                line == null
                        ? runner.start(dialog.id(), stage)
                        : new DialogRunner.Place(dialog.id(), line);
        if (!stage.isComplete || place == null) {
            return MessageIds.TALK_NOT_NOW;
        }
        if (before != null) {
            end(who, true);
        }
        if (line != null) {
            state.attach(Parts.ORDERS, who, Orders.NONE);
        }
        final Hiding hiding = state.getPacks().rules().hiding();
        if (hiding != null && happenings.isIn(who, hiding.state())) {
            happenings.set(who, who, hiding.seen());
        }
        faceEachOther(who, with);
        go(who, with, place, 0);
        return null;
    }

    private void faceEachOther(long one, long other) {
        final Point at = state.whereIs(one).at();
        final Point there = state.whereIs(other).at();
        if (!at.equals(there)) {
            state.turn(one, at.turnTo(there));
            state.turn(other, there.turnTo(at));
        }
    }

    /**
     * Who talks to someone.
     *
     * @param with Whom.
     * @return The character, or {@link Names#NOBODY}.
     */
    long partnerOf(long with) {
        final ThingId id = surroundings.id(with);
        return state.having(Parts.TALK).stream()
                .filter(one -> state.get(Parts.TALK, one).with().equals(id))
                .findFirst()
                .orElse(Names.NOBODY);
    }

    /**
     * Whether a character talks to someone.
     *
     * @param who The character.
     * @param with The other.
     * @return True if so.
     */
    boolean isTalking(long who, @NonNull ThingId with) {
        final Talk talk = state.get(Parts.TALK, who);
        return talk != null && talk.with().equals(with);
    }

    /**
     * Say a line, and what follows by itself.
     *
     * @param who The character who talks.
     * @param with Whom it is with.
     * @param first The line, or null if the conversation is over.
     * @param said How much was said before.
     */
    private void go(long who, long with, DialogRunner.Place first, int said) {
        DialogRunner.Place place = first;
        int number = said;
        for (int left = LONGEST; place != null; --left) {
            if (left == 0) {
                log.warn("A conversation never stops by itself, at {}", place);
                break;
            }
            final Stage stage = new Stage(place.dialog(), who, with);
            if (!stage.isComplete) {
                end(who, true);
                return;
            }
            final Dialog.Line<Formula, Consequence> line = runner.line(place);
            ++number;
            final List<String> facts = say(stage, place.line(), number, number == 1);
            state.attach(
                    Parts.TALK,
                    who,
                    new Talk(
                            stage.with,
                            place.dialog(),
                            place.line(),
                            number,
                            party.time(),
                            facts,
                            null,
                            false));
            stage.carryOut(line.effects());
            final boolean goesOn = !line.replies().isEmpty() || !line.next().isEmpty();
            if (leaves(stage, line.effects(), number, null, goesOn)) {
                return;
            }
            if (!canGoOn(who, with)) {
                end(who, true);
                return;
            }
            if (isAsking(place, stage)) {
                return;
            }
            place = runner.next(place, stage);
        }
        end(who, false);
    }

    /** Whether there is anything to answer to a line. */
    private boolean isAsking(@NonNull DialogRunner.Place place, @NonNull Stage stage) {
        return !runner.line(place).replies().isEmpty() && !runner.offers(place, stage).isEmpty();
    }

    /**
     * Fight, trade or run a script, if that is the last thing that comes of something said.
     *
     * @param stage Who is there.
     * @param effects What comes of it.
     * @param number How much was said.
     * @param result How it went if something was tried, or null.
     * @param goesOn Whether there is more to say after that.
     * @return Whether the conversation is over, or has to wait. Otherwise there was no such thing.
     */
    private boolean leaves(
            @NonNull Stage stage,
            @NonNull List<Consequence> effects,
            int number,
            String result,
            boolean goesOn) {
        switch (effects.isEmpty() ? null : effects.getLast()) {
            case Consequence.Fight fight -> {
                end(stage.who, false);
                consequences.carryOut(stage.people(), fight);
                // Whoever else talks to them has to stop
                for (long other : surroundings.sorted(state.having(Parts.TALK))) {
                    final long with =
                            state.find(state.get(Parts.TALK, other).with()).orElse(Names.NOBODY);
                    if (with != Names.NOBODY && state.get(Parts.FOE, with) != null) {
                        end(other, true);
                    }
                }
                return true;
            }
            case Consequence.Trade trade -> {
                end(stage.who, false);
                consequences.carryOut(stage.people(), trade);
                return true;
            }
            case Consequence.Run run -> {
                scripts.start(
                        run, surroundings.id(stage.who), stage.parts(), number, result, goesOn);
                if (!goesOn) {
                    end(stage.who, false);
                }
                return true;
            }
            case null, default -> {
                return false;
            }
        }
    }

    /**
     * Go on with a conversation after the script it waited for.
     *
     * @param running The script.
     */
    private void resume(@NonNull Running running) {
        final Long who = running.isAwaited() ? party.find(running.who()) : null;
        final Talk talk = who == null ? null : state.get(Parts.TALK, who);
        if (talk == null || talk.number() != running.number()) {
            return;
        }
        final long with = state.find(talk.with()).orElse(Names.NOBODY);
        if (with == Names.NOBODY || !canGoOn(who, with)) {
            end(who, true);
            return;
        }
        final Stage stage = new Stage(talk.dialog(), who, with);
        if (talk.picked() != null) {
            goOn(stage, with, talk, running.result());
        } else if (!isAsking(talk.place(), stage)) {
            go(who, with, runner.next(talk.place(), stage), talk.number());
        }
    }

    /**
     * Go on after a reply.
     *
     * @param stage Who is there.
     * @param with Whom it is with.
     * @param talk The conversation, with the reply that was picked.
     * @param result How it went if something was tried, or null.
     */
    private void goOn(@NonNull Stage stage, long with, @NonNull Talk talk, String result) {
        final Dialog.Reply<Formula, Consequence> reply = reply(talk);
        go(
                stage.who,
                with,
                result == null
                        ? runner.after(talk.place(), reply, stage)
                        : runner.after(talk.place(), reply.trial(), result, stage),
                talk.number());
    }

    private Dialog.Reply<Formula, Consequence> reply(@NonNull Talk talk) {
        return state.getPacks()
                .talks()
                .dialogs()
                .get(talk.dialog())
                .replies()
                .get(DialogRunner.named(talk.picked()));
    }

    /**
     * What is in the way of a reply: its price, or something that couldn't happen of all that comes
     * of it before the player can choose again, however the dice fall.
     *
     * @param stage Who is there.
     * @param place Where the conversation is.
     * @param name The name of the reply.
     * @return The ID of the message about it, or null if nothing is.
     */
    private String obstacle(
            @NonNull Stage stage, @NonNull DialogRunner.Place place, @NonNull String name) {
        final Dialog.Reply<Formula, Consequence> reply =
                state.getPacks()
                        .talks()
                        .dialogs()
                        .get(place.dialog())
                        .replies()
                        .get(DialogRunner.named(name));
        final Consequences.People people = stage.people();
        final Consequences.Plan plan = consequences.new Plan();
        String out =
                reply.price() == null
                        ? null
                        : plan.pay(
                                people,
                                stage.who,
                                stage.partner(),
                                Consequences.amount(people, reply.price()));
        for (Consequence effect : reply.effects()) {
            out = out == null ? plan.add(people, effect) : out;
        }
        if (out != null) {
            return out;
        }
        if (reply.trial() == null) {
            return isUnclear(reply.effects(), reply.next())
                    ? plan.finish(people)
                    : ahead(plan, stage, runner.after(place, reply, stage), reply.effects());
        }
        for (Map.Entry<String, List<Dialog.Branch<Formula>>> way :
                reply.trial().then().entrySet()) {
            final Consequences.Plan one = plan.copy();
            final String reason =
                    isUnclear(reply.effects(), way.getValue())
                            ? one.finish(people)
                            : ahead(
                                    one,
                                    stage,
                                    runner.after(place, reply.trial(), way.getKey(), stage),
                                    reply.effects());
            if (reason != null) {
                return reason;
            }
        }
        return null;
    }

    /** Whether nobody can tell yet how it goes on, since something happens first. */
    private static boolean isUnclear(
            @NonNull List<Consequence> before, @NonNull List<Dialog.Branch<Formula>> ways) {
        return !before.isEmpty()
                && (before.getLast() instanceof Consequence.Run
                        || ways.stream().anyMatch(way -> way.test() != null));
    }

    private String ahead(
            @NonNull Consequences.Plan plan,
            @NonNull Stage stage,
            DialogRunner.Place first,
            @NonNull List<Consequence> before) {
        final List<Consequence> all = new ArrayList<>(before);
        DialogRunner.Place place = first;
        for (int left = LONGEST; place != null && left > 0; --left) {
            final Stage there =
                    place.dialog().equals(stage.dialog)
                            ? stage
                            : new Stage(
                                    place.dialog(),
                                    stage.who,
                                    state.find(stage.with).orElseThrow());
            final Dialog.Line<Formula, Consequence> line = runner.line(place);
            for (Consequence effect : line.effects()) {
                final String reason = plan.add(there.people(), effect);
                if (reason != null) {
                    return reason;
                }
                all.add(effect);
            }
            if (!line.replies().isEmpty() || isUnclear(all, line.next())) {
                break;
            }
            place = runner.next(place, there);
        }
        return plan.finish(stage.people());
    }

    private List<String> say(
            @NonNull Stage stage, @NonNull String name, int number, boolean isFirst) {
        final Memory memory = stories.of(stage.who);
        final Memory.Heard heard = stage.heard(name);
        // Meeting someone again is enough for a greeting, whatever they said the last time
        final boolean isAgain =
                memory.heard().contains(heard) || isFirst && memory.hasMet(stage.with);
        final List<String> facts = facts(stage, name, isFirst, isAgain);
        party.tellSaid(listeners(stage.who), said(stage, name, number, party.time(), facts));
        stories.hear(stage.who, heard);
        return facts;
    }

    /** What is true of whoever says something, for the words that need it. */
    private List<String> facts(
            @NonNull Stage stage, @NonNull String name, boolean isFirst, boolean isAgain) {
        final Dialog<Formula, Consequence> dialog =
                state.getPacks().talks().dialogs().get(stage.dialog);
        final Dialog.Line<Formula, Consequence> line = dialog.lines().get(name);
        final List<String> out = new ArrayList<>();
        if (isAgain) {
            out.add(TalkFacts.AGAIN);
        }
        final long by;
        if (line == null) {
            by = DialogRunner.found(name) == null ? stage.who : stage.partner();
        } else {
            by = stage.cast.getOrDefault(dialog.speaker(line), stage.partner());
            out.add(isFirst ? TalkFacts.FIRST : TalkFacts.LATER);
            out.addAll(line.facts());
        }
        out.addAll(stories.facts(by, by == stage.who ? stage.partner() : stage.who));
        return out;
    }

    private ToClient.Said said(
            @NonNull Stage stage,
            @NonNull String name,
            int number,
            long time,
            @NonNull List<String> facts) {
        return new ToClient.Said(
                surroundings.id(stage.who),
                stage.with,
                stage.dialog,
                name,
                number,
                stage.parts(),
                facts,
                ToClient.rollAt(time));
    }

    /**
     * The last line of a conversation once more, for someone who only hears it now.
     *
     * @param id The character who talks.
     * @return The line, or null if they no longer talk.
     */
    ToClient.Said last(@NonNull ThingId id) {
        final Long who = party.find(id);
        final Talk talk = who == null ? null : state.get(Parts.TALK, who);
        final long with =
                talk == null ? Names.NOBODY : state.find(talk.with()).orElse(Names.NOBODY);
        return with == Names.NOBODY
                ? null
                : said(
                        new Stage(talk.dialog(), who, with),
                        talk.line(),
                        talk.number(),
                        talk.at(),
                        talk.facts());
    }

    /** Whether two can still talk, whatever has happened to them. */
    private boolean canGoOn(long who, long with) {
        return state.get(GameState.KIND, who) != null
                && state.get(GameState.KIND, with) != null
                && !surroundings.isHelpless(who)
                && !surroundings.isHelpless(with)
                && isWithin(who, with, FURTHEST);
    }

    /**
     * End the conversation of a character, if it has one.
     *
     * @param who The character.
     * @param isBrokenOff Whether that is before it was over.
     */
    void end(long who, boolean isBrokenOff) {
        final Talk talk = state.get(Parts.TALK, who);
        if (talk == null) {
            return;
        }
        state.detach(Parts.TALK, who);
        final Orders orders = state.get(Parts.ORDERS, who);
        if (!orders.steps().isEmpty()
                && new Step.Talk(talk.with()).equals(orders.steps().getFirst())) {
            state.attach(Parts.ORDERS, who, orders.next());
        }
        if (isBrokenOff) {
            party.tell(
                    who,
                    MessageIds.TALK_OVER,
                    new ToClient.Value(MessageIds.THING, talk.with().toString()));
        }
    }

    /**
     * Have a player pick a reply, which is given with the next step of time. If it is something to
     * try, that waits for the dice, and nothing else can be picked before it is taken back.
     *
     * @param who The character.
     * @param number How much had been said when it was picked.
     * @param reply The name of the reply, or null to take one back.
     */
    void pick(long who, int number, String reply) {
        final Talk talk = state.get(Parts.TALK, who);
        if (talk != null
                && talk.number() == number
                && (reply == null || !isWaitingForDice(who))
                && !isWaitingForScript(who, talk)) {
            state.attach(Parts.TALK, who, talk.pick(reply));
        }
    }

    /**
     * Throw the dice for the reply a character has picked, if it waits for that.
     *
     * @param who The character.
     */
    void roll(long who) {
        if (isWaitingForDice(who)) {
            state.attach(Parts.TALK, who, state.get(Parts.TALK, who).roll());
        }
    }

    /**
     * Whether the dice have to be thrown before a character's conversation goes on.
     *
     * @param who The character.
     * @return True if so.
     */
    boolean isWaitingForDice(long who) {
        final Talk talk = state.get(Parts.TALK, who);
        if (talk == null || talk.picked() == null || talk.isRolled()) {
            return false;
        }
        final Dialog.Reply<Formula, Consequence> reply = reply(talk);
        return reply != null && reply.trial() != null;
    }

    private boolean isWaitingForScript(long who, @NonNull Talk talk) {
        return scripts.isAwaited(surroundings.id(who), talk.number());
    }

    /**
     * Have every script and conversation go on. One ends if those who talk are no longer close, but
     * a script may have them walk around.
     */
    void pass() {
        scripts.pass(this::resume);
        for (long who : surroundings.sorted(state.having(Parts.TALK))) {
            final Talk talk = state.get(Parts.TALK, who);
            final long with = state.find(talk.with()).orElse(Names.NOBODY);
            if (isWaitingForScript(who, talk)) {
                continue;
            }
            if (with == Names.NOBODY || !canGoOn(who, with)) {
                end(who, true);
            } else if (talk.picked() != null) {
                answer(who, with, talk);
            }
        }
    }

    private void answer(long who, long with, @NonNull Talk talk) {
        final Stage stage = new Stage(talk.dialog(), who, with);
        final Dialog.Reply<Formula, Consequence> reply =
                runner.pick(talk.place(), talk.picked(), stage);
        if (reply == null) {
            // Something changed since the player saw it, and they see that now too
            state.attach(Parts.TALK, who, talk.pick(null));
            return;
        }
        final Dialog.Trial<Formula> trial = reply.trial();
        if (trial != null && !talk.isRolled()) {
            return;
        }
        // Before anything the reply does could change it
        final ToClient.Attempt attempt = trial == null ? null : attempt(stage, trial);
        say(stage, talk.picked(), talk.number(), false);
        if (reply.price() != null) {
            final Consequences.People people = stage.people();
            consequences.pay(
                    people, who, stage.partner(), Consequences.amount(people, reply.price()));
        }
        stage.carryOut(reply.effects());
        final String result = trial == null ? null : roll(stage, talk.picked(), trial, attempt);
        if (leaves(stage, reply.effects(), talk.number(), result, !reply.ways().isEmpty())) {
            return;
        }
        if (canGoOn(who, with)) {
            goOn(stage, with, talk, result);
        } else {
            end(who, true);
        }
    }

    /**
     * What there is to know about something that can be tried.
     *
     * @param stage Who is there.
     * @param trial What.
     * @return It.
     */
    private ToClient.Attempt attempt(@NonNull Stage stage, @NonNull Dialog.Trial<Formula> trial) {
        return new ToClient.Attempt(
                trial.check(),
                whole(stage.names.number(new Formula.Name(Rules.ACTOR, trial.check()), Dice.MOST)),
                whole(trial.difficulty().value(stage.names, Dice.MOST)),
                reasons(stage, trial.helps()),
                reasons(stage, trial.hurts()));
    }

    private static int whole(long thousandths) {
        return (int) Math.floorDiv(thousandths, Formula.ONE);
    }

    private static List<String> reasons(
            @NonNull Stage stage, @NonNull List<Dialog.Need<Formula>> all) {
        return all.stream().filter(one -> stage.isTrue(one.test())).map(Dialog.Need::say).toList();
    }

    /**
     * Try something, and tell everyone who listens how it went.
     *
     * @param stage Who is there.
     * @param reply The name of the reply that was picked for it.
     * @param trial What is tried.
     * @param attempt What there is to know about it.
     * @return How it went, as the rules call it.
     */
    private String roll(
            @NonNull Stage stage,
            @NonNull String reply,
            @NonNull Dialog.Trial<Formula> trial,
            @NonNull ToClient.Attempt attempt) {
        final Happenings.Fall fall =
                happenings.roll(state.getPacks().rules().skills().check(), new Skills.Try(attempt));
        final List<ToClient.Value> values = new ArrayList<>();
        values.add(new ToClient.Value(MessageIds.WHO, surroundings.id(stage.who).toString()));
        values.add(new ToClient.Value(MessageIds.THING, stage.with.toString()));
        values.add(new ToClient.Value(MessageIds.SKILL, trial.check()));
        values.addAll(fall.values());
        party.tellSaid(
                listeners(stage.who),
                ToClient.Told.at(MessageIds.TALK_ROLLED, values, party.time()));
        if (trial.isSettledBy(fall.degree())) {
            stories.settle(stage.heard(reply));
        }
        return fall.degree();
    }

    /**
     * Who of the party hears what a character says.
     *
     * @param who The character.
     * @return Them, and the character.
     */
    List<Long> listeners(long who) {
        final List<Long> out = party.members();
        out.removeIf(
                one ->
                        one != who
                                && (surroundings.isHelpless(one)
                                        || !isWithin(one, who, EARSHOT)
                                        || !party.isWatching(one, who)));
        return out;
    }

    /**
     * The conversations a player can listen to.
     *
     * @param player The player.
     * @return Them, with what can be answered.
     */
    List<ToClient.Talk> heardBy(@NonNull String player) {
        final List<ToClient.Talk> out = new ArrayList<>();
        for (long who : surroundings.sorted(state.having(Parts.TALK))) {
            if (listeners(who).stream().anyMatch(one -> party.isOf(one, player))) {
                out.add(told(who));
            }
        }
        return out;
    }

    private ToClient.Talk told(long who) {
        final Talk talk = state.get(Parts.TALK, who);
        final long with = state.find(talk.with()).orElse(Names.NOBODY);
        return new ToClient.Talk(
                surroundings.id(who),
                talk.with(),
                talk.dialog(),
                talk.number(),
                with == Names.NOBODY || isWaitingForScript(who, talk)
                        ? List.of()
                        : offers(talk, new Stage(talk.dialog(), who, with)),
                isWaitingForDice(who) ? talk.picked() : null);
    }

    private List<ToClient.Offer> offers(@NonNull Talk talk, @NonNull Stage stage) {
        final Map<String, Dialog.Reply<Formula, Consequence>> replies =
                state.getPacks().talks().dialogs().get(talk.dialog()).replies();
        return runner.offers(talk.place(), stage).stream()
                .map(
                        one -> {
                            final Dialog.Reply<Formula, Consequence> reply =
                                    replies.get(DialogRunner.named(one.reply()));
                            final Dialog.Trial<Formula> trial = reply.trial();
                            return new ToClient.Offer(
                                    one.reply(),
                                    one.menu(),
                                    one.locked(),
                                    reply.price() == null
                                            ? 0
                                            : Consequences.amount(stage.people(), reply.price()),
                                    trial == null ? null : attempt(stage, trial));
                        })
                .toList();
    }
}
