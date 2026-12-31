package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.Manners;
import com.ikalagaming.rpg.space.Layout;
import com.ikalagaming.rpg.space.Sight;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Bark;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Has people say things without being spoken to. Once a round, whoever has the most important thing
 * to say in earshot of the party says it, so nobody talks over anyone.
 */
@RequiredArgsConstructor
final class Barks {

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Hears it. */
    private final Party party;

    /** Knows what fits. */
    private final Happenings happenings;

    /** Knows what is true of people. */
    private final Stories stories;

    /** Knows who hears someone. */
    private final Conversations conversations;

    /** Knows who has something else to do. */
    private final Scripts scripts;

    /** How many steps of time are in a round. */
    private final int stepsPerRound;

    /**
     * Something someone could say.
     *
     * @param bark What.
     * @param who Who.
     * @param cast Who has which part in it.
     * @param before When they said anything last.
     */
    private record Chance(
            @NonNull Bark bark, long who, @NonNull Map<String, Long> cast, long before) {}

    /**
     * Have people say something, if it is time for that.
     *
     * @param time What time it is.
     */
    void pass(long time) {
        final var all = state.getPacks().talks().barks().values();
        if (all.isEmpty() || Math.floorMod(time, (long) stepsPerRound) != 0) {
            return;
        }
        final Set<String> maps = new TreeSet<>();
        party.members().forEach(who -> maps.add(state.whereIs(who).map()));
        for (String map : maps) {
            final List<Chance> chances = new ArrayList<>();
            final List<Long> things = surroundings.thingsOn(map);
            for (long who : things) {
                final List<Long> listeners = isFree(who) ? conversations.listeners(who) : List.of();
                if (!listeners.isEmpty()) {
                    for (Bark bark : all) {
                        if (happenings.fits(bark.by(), who)) {
                            consider(bark, who, things, listeners, time, chances);
                        }
                    }
                }
            }
            chances.stream()
                    .min(
                            Comparator.<Chance>comparingInt(one -> -one.bark().urgency())
                                    .thenComparingLong(Chance::before))
                    .ifPresent(one -> say(one, time));
        }
    }

    /** Whether someone the computer runs has nothing else on their mind. */
    private boolean isFree(long who) {
        final ThingId id = surroundings.id(who);
        return Layout.isCreature(state.blueprint(who))
                && state.get(Parts.CONTROL, who) == null
                && state.get(Parts.FOE, who) == null
                && !surroundings.isHelpless(who)
                && !scripts.isIn(id)
                && state.having(Parts.TALK).stream()
                        .noneMatch(one -> state.get(Parts.TALK, one).with().equals(id))
                && state.having(Parts.BARGAIN).stream()
                        .noneMatch(one -> state.get(Parts.BARGAIN, one).with().equals(id));
    }

    private Remarks of(long who) {
        final Remarks out = state.get(Parts.REMARKS, who);
        return out == null ? Remarks.NONE : out;
    }

    private void consider(
            @NonNull Bark bark,
            long who,
            @NonNull List<Long> things,
            @NonNull List<Long> listeners,
            long time,
            @NonNull List<Chance> out) {
        final Long patient;
        if (bark.isSeen()) {
            patient = notice(bark, who, things);
            if (patient == null) {
                return;
            }
        } else if (isIn(who, bark.state())) {
            patient = null;
        } else {
            return;
        }
        final boolean isListening =
                listeners.stream().anyMatch(one -> state.get(Parts.TALK, one) != null);
        if (isListening && bark.urgency() < Bark.INTERRUPTS
                || isResting(bark, who, things, time)
                || roll(bark, who, time) >= bark.chance()) {
            return;
        }
        final Map<String, Long> cast = new HashMap<>();
        cast.put(Manners.SPEAKER, who);
        if (patient != null) {
            cast.put(Bark.PATIENT, patient);
        }
        for (Map.Entry<String, String> role : bark.with().entrySet()) {
            final Long found = closest(role.getValue(), who, things, cast);
            if (found == null) {
                return;
            }
            cast.put(role.getKey(), found);
        }
        if (bark.test() == null
                || bark.test()
                        .isTrue(
                                stories.names(
                                        Names.NOBODY,
                                        role -> cast.getOrDefault(role, Names.NOBODY)))) {
            out.add(new Chance(bark, who, cast, of(who).latest()));
        }
    }

    /**
     * Have someone look for what there is to say something about.
     *
     * @return What they see for the first time since it is like that, or null if nothing.
     */
    private Long notice(@NonNull Bark bark, long who, @NonNull List<Long> things) {
        final Remarks before = of(who);
        final Set<ThingId> known = new HashSet<>();
        before.noticed().stream()
                .filter(one -> one.bark().equals(bark.id()))
                .forEach(one -> known.add(one.what()));
        final List<Remarks.Noticed> now = new ArrayList<>(before.noticed());
        now.removeIf(one -> one.bark().equals(bark.id()));
        Long out = null;
        for (long thing : things) {
            if (thing == who
                    || !isIn(thing, bark.state())
                    || !happenings.fits(bark.patient(), thing)) {
                continue;
            }
            final ThingId id = surroundings.id(thing);
            final boolean isKnown = known.contains(id);
            if (isKnown || sees(who, thing)) {
                now.add(new Remarks.Noticed(bark.id(), id));
                out = out == null && !isKnown ? Long.valueOf(thing) : out;
            }
        }
        if (!now.equals(before.noticed())) {
            state.attach(Parts.REMARKS, who, new Remarks(before.said(), now));
        }
        return out;
    }

    private boolean isIn(long thing, @NonNull State wanted) {
        return wanted.equals(state.get(GameState.STATES, thing).of(wanted.group()));
    }

    private boolean sees(long who, long thing) {
        final Position at = state.whereIs(thing);
        if (surroundings.isInside(thing) && !surroundings.canLookInto(who, thing)) {
            return false;
        }
        final Sight sight = surroundings.sight(at.map());
        return sight.seesAny(
                surroundings.eye(who),
                surroundings.spots(sight, surroundings.id(thing), state.blueprint(thing), at));
    }

    /** Whether it was said too short a time ago, by them or by anyone close by. */
    private boolean isResting(@NonNull Bark bark, long who, @NonNull List<Long> things, long time) {
        final Long own = of(who).at(bark.id());
        if (own != null && time - own < bark.restSpeaker() * (long) stepsPerRound) {
            return true;
        }
        return bark.restRoom() > 0
                && things.stream()
                        .filter(one -> state.get(Parts.REMARKS, one) != null)
                        .filter(one -> conversations.isInEarshot(one, who))
                        .map(one -> of(one).at(bark.id()))
                        .anyMatch(
                                at ->
                                        at != null
                                                && time - at
                                                        < bark.restRoom() * (long) stepsPerRound);
    }

    /** Any number below 100, without taking one from the dice that matter. */
    private int roll(@NonNull Bark bark, long who, long time) {
        final int mixed = bark.id().hashCode() * 31 + surroundings.id(who).hashCode();
        return Math.floorMod(ToClient.rollAt(time + mixed), 100);
    }

    private Long closest(
            @NonNull String kind,
            long who,
            @NonNull List<Long> things,
            @NonNull Map<String, Long> cast) {
        final Position at = state.whereIs(who);
        return things.stream()
                .filter(
                        one ->
                                !cast.containsValue(one)
                                        && stories.isKind(one, kind)
                                        && !surroundings.isHelpless(one)
                                        && conversations.isInEarshot(who, one))
                .min(Comparator.comparingDouble(one -> state.whereIs(one).at().distance(at.at())))
                .orElse(null);
    }

    private void say(@NonNull Chance chance, long time) {
        final Remarks before = of(chance.who());
        final List<Remarks.Said> said = new ArrayList<>(before.said());
        said.removeIf(one -> one.bark().equals(chance.bark().id()));
        said.add(new Remarks.Said(chance.bark().id(), time));
        state.attach(Parts.REMARKS, chance.who(), new Remarks(said, before.noticed()));
        final List<ToClient.Part> cast = new ArrayList<>();
        chance.cast()
                .forEach((role, who) -> cast.add(new ToClient.Part(role, surroundings.id(who))));
        cast.sort(Comparator.comparing(ToClient.Part::role));
        party.tellSaid(
                conversations.listeners(chance.who()),
                new ToClient.Barked(
                        chance.bark().id(),
                        cast,
                        stories.facts(chance.who(), Names.NOBODY),
                        ToClient.rollAt(time)));
    }
}
