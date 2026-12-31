package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.MapThing;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.Hiding;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.space.Layout;
import com.ikalagaming.rpg.space.Sight;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Topic;
import com.ikalagaming.rpg.talk.Watch;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Has people notice characters where they mind them being, and go and say so. Afterwards they go
 * back to where their map put them.
 */
@RequiredArgsConstructor
final class Watches {

    /** How far away anyone is noticed if no pack says, in thousandths of a meter. */
    private static final int REACH = 9000;

    /** How close they come to say something, from the middle of one to that of the other. */
    private static final int CLOSE = 1500;

    /** How far from their place they can be without going back, in thousandths of a meter. */
    private static final int HOME = 50;

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Whom they mind. */
    private final Party party;

    /** Rolls dice, and changes states. */
    private final Happenings happenings;

    /** Knows what is true of people. */
    private final Stories stories;

    /** Has them say something. */
    private final Conversations conversations;

    /** Knows who has something else to do. */
    private final Scripts scripts;

    /** Gets them ready to go somewhere. */
    private final Scripts.Guide guide;

    /** Knows whose turn it is. */
    private final Turns turns;

    /** How many steps of time are in a round. */
    private final int stepsPerRound;

    /**
     * Have everyone look around and do something about it.
     *
     * @param time What time it is.
     */
    void pass(long time) {
        final List<Watch> all = List.copyOf(state.getPacks().talks().watches().values());
        if (all.isEmpty()) {
            return;
        }
        final Set<String> maps = new TreeSet<>();
        party.members().forEach(who -> maps.add(state.whereIs(who).map()));
        for (String map : maps) {
            final List<Watch> here = all.stream().filter(one -> one.map().equals(map)).toList();
            if (here.isEmpty()) {
                continue;
            }
            for (long who : surroundings.thingsOn(map)) {
                final List<Watch> own =
                        here.stream()
                                .filter(one -> state.blueprint(who).id().equals(one.by()))
                                .toList();
                if (!own.isEmpty() && isFree(who)) {
                    pass(who, own, time);
                }
            }
        }
    }

    /** Whether someone can mind anything right now. */
    private boolean isFree(long who) {
        return state.get(Parts.CONTROL, who) == null
                && state.get(Parts.FOE, who) == null
                && !surroundings.isHelpless(who)
                && !scripts.isIn(surroundings.id(who));
    }

    private Guard of(long who) {
        final Guard out = state.get(Parts.GUARD, who);
        return out == null ? Guard.NONE : out;
    }

    private void pass(long who, @NonNull List<Watch> own, long time) {
        if (of(who).whom() == null) {
            look(who, own, time);
        }
        final Guard now = of(who);
        if (now.whom() != null) {
            goAfter(who, now, own);
        } else if (conversations.partnerOf(who) == Names.NOBODY) {
            goBack(who, time);
        }
    }

    private void look(long who, @NonNull List<Watch> own, long time) {
        for (Watch watch : own) {
            for (long whom : party.members()) {
                if (isMinded(watch, who, whom)
                        && conversations.partnerOf(who) != whom
                        && isNoticed(who, whom, time)) {
                    final long other = conversations.partnerOf(who);
                    if (other != Names.NOBODY) {
                        conversations.end(other, true);
                    }
                    state.attach(
                            Parts.GUARD, who, of(who).after(watch.id(), surroundings.id(whom)));
                    return;
                }
            }
        }
    }

    /** Whether someone would mind a character being where it is. */
    private boolean isMinded(@NonNull Watch watch, long who, long whom) {
        final Position at = state.whereIs(whom);
        return at.map().equals(watch.map())
                && surroundings.map(at.map()).areas().get(watch.area()).contains(at.at())
                && !surroundings.isHelpless(whom)
                && (watch.test() == null
                        || watch.test()
                                .isTrue(
                                        stories.names(
                                                whom,
                                                role ->
                                                        switch (role) {
                                                            case Rules.ACTOR -> whom;
                                                            case Topic.OTHER -> who;
                                                            default -> Names.NOBODY;
                                                        })));
    }

    private boolean isNoticed(long who, long whom, long time) {
        final Hiding hiding = state.getPacks().rules().hiding();
        final Position from = state.whereIs(who);
        final Position to = state.whereIs(whom);
        if (from.at().distance(to.at()) > (hiding == null ? REACH : hiding.reach())
                || !sees(who, whom, to)) {
            return false;
        }
        if (hiding == null || !happenings.isIn(whom, hiding.state())) {
            return true;
        }
        return hiding.isInFront(from.at(), from.turn(), to.at())
                && isDue(who, whom, time)
                && isGivenAway(who, whom, hiding);
    }

    private boolean sees(long who, long whom, @NonNull Position at) {
        final Sight sight = surroundings.sight(at.map());
        return sight.seesAny(
                surroundings.eye(who),
                surroundings.spots(sight, surroundings.id(whom), state.blueprint(whom), at));
    }

    /** Whether it is a round since they could have noticed someone who hides, who tried then. */
    private boolean isDue(long who, long whom, long time) {
        final ThingId id = surroundings.id(whom);
        final InTurns own = state.get(Parts.IN_TURNS, whom);
        final int encounter = own == null ? 0 : own.encounter();
        final int round = own == null ? 0 : turns.encounter(encounter).round();
        final Guard now = of(who);
        final Guard.Look last = now.lookAt(id);
        // During turns the clock says nothing, as everyone waits for the players
        if (last != null
                && last.encounter() == encounter
                && (encounter == 0 ? time - last.at() < stepsPerRound : last.round() == round)) {
            return false;
        }
        state.attach(Parts.GUARD, who, now.with(new Guard.Look(id, time, encounter, round)));
        return true;
    }

    /** Roll for whether someone who hides is noticed. */
    private boolean isGivenAway(long who, long whom, @NonNull Hiding hiding) {
        final Happenings.Fall fall =
                happenings.roll(
                        state.getPacks().rules().checks().get(hiding.check()),
                        new Names(
                                state,
                                role ->
                                        switch (role) {
                                            case Rules.PATIENT -> who;
                                            case Rules.ACTOR -> whom;
                                            default -> Names.NOBODY;
                                        },
                                Map.of()));
        final boolean isUnseen = fall.degree().equals(hiding.unseen());
        final List<ToClient.Value> values = new ArrayList<>();
        values.add(new ToClient.Value(MessageIds.THING, surroundings.id(who).toString()));
        values.addAll(fall.values());
        party.tellAround(
                whom, who, isUnseen ? MessageIds.HIDING_KEPT : MessageIds.HIDING_SEEN, values);
        if (!isUnseen) {
            happenings.set(whom, whom, hiding.seen());
        }
        return !isUnseen;
    }

    private void goAfter(long who, @NonNull Guard now, @NonNull List<Watch> own) {
        final long whom = state.find(now.whom()).orElse(Names.NOBODY);
        final Watch watch =
                own.stream().filter(one -> one.id().equals(now.watch())).findFirst().orElse(null);
        if (watch == null
                || whom == Names.NOBODY
                || state.get(Parts.CONTROL, whom) == null
                || !isMinded(watch, who, whom)) {
            state.attach(Parts.GUARD, who, now.calm());
            stop(who);
            return;
        }
        final Position from = state.whereIs(who);
        final Position to = state.whereIs(whom);
        if (from.at().distance(to.at()) <= CLOSE && sees(who, whom, to)) {
            stop(who);
            if (conversations.start(whom, who, watch.go()) == null) {
                state.attach(Parts.GUARD, who, now.calm());
            }
            return;
        }
        if (isIdle(who)) {
            guide.prepare(who, whom);
            state.attach(Parts.ORDERS, who, Orders.only(new Step.GoTo(now.whom())));
        }
    }

    private boolean isIdle(long who) {
        final Orders orders = state.get(Parts.ORDERS, who);
        return orders == null || orders.steps().isEmpty();
    }

    private void stop(long who) {
        if (!isIdle(who)) {
            state.attach(Parts.ORDERS, who, Orders.NONE);
        }
    }

    /** Have someone who has nothing to do go back to where their map put them. */
    private void goBack(long who, long time) {
        final ThingId id = surroundings.id(who);
        final GameMap map = surroundings.map(id.map());
        final MapThing start = map == null ? null : map.things().get(id.id());
        final Position at = state.whereIs(who);
        if (start == null
                || start.place().relation() != null
                || !at.map().equals(id.map())
                || !isIdle(who)
                || !Layout.isCreature(state.blueprint(who))) {
            return;
        }
        if (at.at().distance(start.place().at()) <= HOME) {
            state.turn(who, start.place().turn());
        } else if (Math.floorMod(time, (long) Game.STEPS_PER_SECOND) == 0) {
            // If someone stands there, this gets as close as it can, over and over
            guide.prepare(who, Names.NOBODY);
            state.attach(
                    Parts.ORDERS, who, Orders.only(new Step.WalkTo(id.map(), start.place().at())));
        }
    }
}
