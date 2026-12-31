package com.ikalagaming.rpg.server;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Consequence;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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

    /** Works out what comes of it. */
    private final Happenings happenings;

    /** Keeps quests and what is remembered. */
    private final Stories stories;

    /** Knows how conversations go. */
    private final DialogRunner<Formula, Consequence> runner;

    Conversations(
            @NonNull GameState state,
            @NonNull Surroundings surroundings,
            @NonNull Party party,
            @NonNull Happenings happenings,
            @NonNull Stories stories) {
        this.state = state;
        this.surroundings = surroundings;
        this.party = party;
        this.happenings = happenings;
        this.stories = stories;
        runner = new DialogRunner<>(state.getPacks().talks().dialogs());
    }

    /** Who has which part in a dialog, and how things are for them. */
    private final class Stage implements DialogRunner.Stage<Formula> {
        private final String dialog;
        private final long who;
        private final ThingId with;

        /** Those who are there, by role. */
        private final Map<String, Long> cast = new HashMap<>();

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
        public boolean isThere(@NonNull String role) {
            return cast.containsKey(role);
        }

        @Override
        public boolean wasPicked(@NonNull String reply) {
            return stories.of(who).heard().contains(heard(reply));
        }

        Memory.Heard heard(@NonNull String name) {
            return new Memory.Heard(with, dialog, name);
        }

        List<ToClient.Part> parts() {
            final List<ToClient.Part> out = new ArrayList<>();
            cast.forEach((role, one) -> out.add(new ToClient.Part(role, surroundings.id(one))));
            out.sort(Comparator.comparing(ToClient.Part::role));
            return out;
        }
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
        if (surroundings.isHelpless(with)) {
            return MessageIds.TALK_NOT_NOW;
        }
        if (state.having(Parts.TALK).stream()
                .anyMatch(one -> one != who && state.get(Parts.TALK, one).with().equals(partner))) {
            return MessageIds.TALK_BUSY;
        }
        final Stage stage = new Stage(dialog.id(), who, with);
        final DialogRunner.Place place = stage.isComplete ? runner.start(dialog.id(), stage) : null;
        if (place == null) {
            return MessageIds.TALK_NOT_NOW;
        }
        if (before != null) {
            end(who, true);
        }
        go(who, with, place, 0);
        return null;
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
            final boolean isAgain = say(stage, place.line(), number, number == 1);
            state.attach(
                    Parts.TALK,
                    who,
                    new Talk(
                            stage.with,
                            place.dialog(),
                            place.line(),
                            number,
                            party.time(),
                            isAgain,
                            null));
            line.effects().forEach(effect -> carryOut(stage, effect));
            if (!canGoOn(who, with)) {
                end(who, true);
                return;
            }
            if (!line.replies().isEmpty() && !runner.offers(place, stage).isEmpty()) {
                return;
            }
            place = runner.next(place, stage);
        }
        end(who, false);
    }

    private boolean say(@NonNull Stage stage, @NonNull String name, int number, boolean isFirst) {
        final Memory memory = stories.of(stage.who);
        final Memory.Heard heard = stage.heard(name);
        // Meeting someone again is enough for a greeting, whatever they said the last time
        final boolean isAgain =
                memory.heard().contains(heard) || isFirst && memory.hasMet(stage.with);
        party.tellSaid(listeners(stage.who), said(stage, name, number, party.time(), isAgain));
        stories.hear(stage.who, heard);
        return isAgain;
    }

    private ToClient.Said said(
            @NonNull Stage stage, @NonNull String name, int number, long time, boolean isAgain) {
        return new ToClient.Said(
                surroundings.id(stage.who),
                stage.with,
                stage.dialog,
                name,
                number,
                stage.parts(),
                isAgain ? List.of(ToClient.Said.AGAIN) : List.of(),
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
                        talk.isAgain());
    }

    private void carryOut(@NonNull Stage stage, @NonNull Consequence what) {
        switch (what) {
            case Consequence.SetQuest(String quest, String to) ->
                    stories.move(stage.who, quest, to);
            case Consequence.Remember(String memory) -> stories.remember(stage.who, memory);
            case Consequence.Introduce(String role) -> {
                final Long whom = stage.cast.get(role);
                if (whom != null) {
                    stories.introduce(whom);
                }
            }
            case Consequence.SetState(String role, var now) -> {
                final Long whom = stage.cast.get(role);
                if (whom != null) {
                    happenings.set(stage.who, whom, now);
                    stories.refresh();
                }
            }
        }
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
     * Have a player pick a reply, which is given with the next step of time.
     *
     * @param who The character.
     * @param number How much had been said when it was picked.
     * @param reply The name of the reply.
     */
    void pick(long who, int number, @NonNull String reply) {
        final Talk talk = state.get(Parts.TALK, who);
        if (talk != null && talk.number() == number) {
            state.attach(Parts.TALK, who, talk.pick(reply));
        }
    }

    /** Have every conversation go on, or end if those who talk are no longer close. */
    void pass() {
        for (long who : surroundings.sorted(state.having(Parts.TALK))) {
            final Talk talk = state.get(Parts.TALK, who);
            final long with = state.find(talk.with()).orElse(Names.NOBODY);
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
        say(stage, talk.picked(), talk.number(), false);
        reply.effects().forEach(effect -> carryOut(stage, effect));
        if (canGoOn(who, with)) {
            go(who, with, runner.after(talk.place(), reply, stage), talk.number());
        } else {
            end(who, true);
        }
    }

    /**
     * Who of the party hears what a character says.
     *
     * @param who The character.
     * @return Them, and the character.
     */
    private List<Long> listeners(long who) {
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
        final List<ToClient.Offer> offers =
                with == Names.NOBODY
                        ? List.of()
                        : runner.offers(talk.place(), new Stage(talk.dialog(), who, with)).stream()
                                .map(one -> new ToClient.Offer(one.reply(), one.locked()))
                                .toList();
        return new ToClient.Talk(
                surroundings.id(who), talk.with(), talk.dialog(), talk.number(), offers);
    }
}
