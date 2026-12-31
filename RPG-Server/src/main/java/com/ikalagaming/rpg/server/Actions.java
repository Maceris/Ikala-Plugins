package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.map.MapLink;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.Shape;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.space.Layout;
import com.ikalagaming.rpg.space.PathFinder;
import com.ikalagaming.rpg.space.Space;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.OptionalLong;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Has characters do what they have to, one step of time after the other. It is the same for
 * everyone and in every mode, except that in turns there is a limit to how far one can walk.
 */
@RequiredArgsConstructor
final class Actions {

    /** How close followers stay, from edge to edge. */
    private static final int FOLLOW = 1000;

    /** The furthest from the corner of a map a place can be. */
    private static final int FURTHEST = 100_000_000;

    /** How many steps of time to wait for someone to get out of the way. */
    private static final int PATIENCE = 40;

    /** How many steps of time are between looking for a way around them. */
    private static final int RETRY = 10;

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Told why characters stop. */
    private final Party party;

    /** Works out what comes of what they do. */
    private final Happenings happenings;

    /** Has them talk. */
    private final Conversations conversations;

    /** Has characters trade with people. */
    private final Trades trades;

    /** How many steps of time a round has. */
    private final int stepsPerRound;

    /**
     * How far a creature walks in one step of time. It adds up to exactly what the rules say each
     * round.
     *
     * @param step Which step it is. Only where it is in its round matters.
     * @param pace How much of the way the creature gets, in thousandths.
     * @return The distance.
     */
    private int share(long step, long pace) {
        final long move = state.getPacks().definitions().turns().move() * pace / Units.THOUSAND;
        final long index = Math.floorMod(step, (long) stepsPerRound);
        return (int) (move * (index + 1) / stepsPerRound - move * index / stepsPerRound);
    }

    /**
     * Have a character go on with what it has to do for one step of time.
     *
     * @param who The character.
     * @param time Which step of time it is.
     */
    void act(long who, long time) {
        recover(who);
        final Orders orders = state.get(Parts.ORDERS, who);
        final Work work = state.get(Parts.WORK, who);
        if (work != null
                && (orders.steps().isEmpty() || !orders.steps().getFirst().equals(work.step()))) {
            state.detach(Parts.WORK, who);
        }
        if (Rolling.of(state, who) == null) {
            state.detach(Parts.ROLLING, who);
        }
        if (orders.steps().isEmpty() || orders.held() || surroundings.isHelpless(who)) {
            return;
        }
        final Position from = state.whereIs(who);
        switch (orders.steps().getFirst()) {
            case Step.WalkTo walk -> walkTo(who, walk, time);
            case Step.WalkInto walk -> walkInto(who, walk, time);
            case Step.GoTo go -> goTo(who, go.thing(), time);
            case Step.Follow follow -> follow(who, follow.whom(), time);
            case Step.Talk talk -> talk(who, talk.whom(), time);
            case Step.Trade trade -> trade(who, trade.whom(), time);
            case Step.Act act -> act(who, act, time);
            case Step.ActAt act -> actAt(who, act, time);
            case Step.Leave leave -> leave(who, leave, time);
        }
        happenings.walked(who, from);
    }

    /**
     * Bring a creature one step of time closer to doing the next thing. In turns, it is the round
     * that has to pass.
     *
     * @param who The creature.
     */
    private void recover(long who) {
        final Rest rest = state.get(Parts.REST, who);
        if (rest == null || state.get(Parts.IN_TURNS, who) != null) {
            return;
        }
        if (rest.steps() > 1) {
            state.attach(Parts.REST, who, new Rest(rest.steps() - 1));
        } else {
            state.detach(Parts.REST, who);
        }
    }

    /**
     * Give up on everything a character has to do. Later steps were meant to come after this one.
     *
     * @param who The character.
     * @param message Why.
     * @param more What it is about.
     */
    private void fail(long who, @NonNull String message, @NonNull ToClient.Value... more) {
        state.attach(Parts.ORDERS, who, Orders.NONE);
        state.detach(Parts.ROLLING, who);
        party.tell(who, message, more);
    }

    /**
     * Go on to a character's next step.
     *
     * @param who The character.
     */
    private void finish(long who) {
        final Orders orders = state.get(Parts.ORDERS, who);
        // What it did may have left it unable to do more
        if (!orders.steps().isEmpty()) {
            state.attach(Parts.ORDERS, who, orders.next());
        }
    }

    /**
     * Go on walking to a place.
     *
     * @param who The character.
     * @param step The place.
     * @param time Which step of time it is.
     */
    private void walkTo(long who, @NonNull Step.WalkTo step, long time) {
        if (!state.whereIs(who).map().equals(step.map())) {
            fail(who, MessageIds.WALK_OTHER_MAP);
            return;
        }
        final Point to = step.at();
        if (isTooFar(to)) {
            fail(who, MessageIds.WALK_NO_WAY);
            return;
        }
        if (walk(who, time, space -> Layout.at(space, to), end -> true)) {
            finish(who);
        }
    }

    private static boolean isTooFar(@NonNull Point to) {
        return Math.abs((long) to.x()) > FURTHEST || Math.abs((long) to.y()) > FURTHEST;
    }

    /**
     * Go on walking into an area.
     *
     * @param who The character.
     * @param step The area.
     * @param time Which step of time it is.
     */
    private void walkInto(long who, @NonNull Step.WalkInto step, long time) {
        final Position from = state.whereIs(who);
        if (!from.map().equals(step.map())) {
            fail(who, MessageIds.WALK_OTHER_MAP);
            return;
        }
        final Shape area = surroundings.map(step.map()).areas().get(step.area());
        if (area == null) {
            fail(who, MessageIds.WALK_NO_WAY);
        } else if (isThere(who, area) || walkInto(who, area, time)) {
            finish(who);
        }
    }

    /**
     * Whether a character is in an area already, and not just on its way through the door.
     *
     * @param who The character.
     * @param area The area.
     * @return True if so.
     */
    private boolean isThere(long who, @NonNull Shape area) {
        return state.get(Parts.ORDERS, who).path().isEmpty()
                && state.get(Parts.ORDERS, who).waited() == 0
                && area.contains(state.whereIs(who).at());
    }

    /**
     * Go on walking to the closest free place in an area.
     *
     * @param who The character.
     * @param area The area.
     * @param time Which step of time it is.
     * @return True once the character is in there.
     */
    private boolean walkInto(long who, @NonNull Shape area, long time) {
        return walk(
                who,
                time,
                space -> Layout.in(space, area, state.whereIs(who).at()),
                area::contains);
    }

    /**
     * What to walk up to for a thing: itself, or what it is on.
     *
     * @param knowledge What the character knows.
     * @param thing The thing.
     * @return What is on the floor, or null if the thing isn't known.
     */
    private static ThingView root(@NonNull Knowledge knowledge, @NonNull ThingId thing) {
        ThingView out = knowledge.view(thing);
        while (out != null && out.holder() != null && knowledge.view(out.holder()) != null) {
            out = knowledge.view(out.holder());
        }
        return out;
    }

    /**
     * Whether something can be touched from a place, which it can't through a wall.
     *
     * @param who The character.
     * @param root What to touch.
     * @param from The place.
     * @param distance How far away it can be from the character's edge.
     * @return True if it can.
     */
    private boolean isInReach(
            long who, @NonNull ThingView root, @NonNull Point from, int distance) {
        return surroundings
                .layout(root.at().map())
                .isInReach(
                        state.blueprint(who),
                        new Position(root.at().map(), from, 0, 0),
                        root.id().id(),
                        state.getPacks().blueprint(root.blueprint()),
                        root.at(),
                        distance);
    }

    /**
     * Go on walking up to a thing.
     *
     * @param who The character.
     * @param root What to walk to.
     * @param time Which step of time it is.
     * @return True once the character is there.
     */
    private boolean approach(long who, @NonNull ThingView root, long time) {
        final Layout layout = surroundings.layout(root.at().map());
        return walk(
                who,
                time,
                space ->
                        layout.nextTo(
                                state.blueprint(who),
                                root.id().id(),
                                state.getPacks().blueprint(root.blueprint()),
                                root.at()),
                end -> isInReach(who, root, end, Layout.REACH));
    }

    /**
     * Go on walking up to something, wherever it goes.
     *
     * @param who The character.
     * @param thing What.
     * @param time Which step of time it is.
     */
    private void goTo(long who, @NonNull ThingId thing, long time) {
        if (reach(who, thing, time)) {
            finish(who);
        }
    }

    /**
     * Go on walking up to someone, and then talk to them until that is over.
     *
     * @param who The character.
     * @param whom Whom to talk to.
     * @param time Which step of time it is.
     */
    private void talk(long who, @NonNull ThingId whom, long time) {
        if (conversations.isTalking(who, whom) || !reach(who, whom, time)) {
            return;
        }
        final String obstacle = conversations.start(who, state.find(whom).orElseThrow());
        if (obstacle != null) {
            fail(who, obstacle, new ToClient.Value(MessageIds.THING, whom.toString()));
        }
    }

    /**
     * Go on walking up to someone, and then trade with them until told otherwise.
     *
     * @param who The character.
     * @param whom Whom to trade with.
     * @param time Which step of time it is.
     */
    private void trade(long who, @NonNull ThingId whom, long time) {
        if (trades.isTrading(who, whom) || !reach(who, whom, time)) {
            return;
        }
        final String obstacle = trades.start(who, state.find(whom).orElseThrow());
        if (obstacle != null) {
            fail(who, obstacle, new ToClient.Value(MessageIds.THING, whom.toString()));
        }
    }

    /**
     * Go on walking until something can be touched, or give up if that can't be.
     *
     * @param who The character.
     * @param thing What.
     * @param time Which step of time it is.
     * @return True once it can be.
     */
    private boolean reach(long who, @NonNull ThingId thing, long time) {
        final ToClient.Value value = new ToClient.Value(MessageIds.THING, thing.toString());
        party.inform(who, thing, false);
        final Knowledge knowledge = state.get(Parts.KNOWLEDGE, who);
        final ThingView root = root(knowledge, thing);
        if (root == null) {
            fail(who, MessageIds.THING_GONE, value);
            return false;
        }
        final Position at = state.whereIs(who);
        if (!at.map().equals(root.at().map())) {
            fail(who, MessageIds.WALK_OTHER_MAP);
            return false;
        }
        if (!isInReach(who, root, at.at(), Layout.REACH)) {
            // It only sees what is in there once it had a look
            if (!approach(who, root, time) || !knowledge.view(thing).inSight()) {
                return false;
            }
        }
        // It may be gone since the character last looked
        if (knowledge.view(thing).inSight() && state.find(thing).isPresent()) {
            return true;
        }
        state.attach(Parts.KNOWLEDGE, who, knowledge.without(thing));
        fail(who, MessageIds.THING_GONE, value);
        return false;
    }

    /**
     * Go on doing something to a thing.
     *
     * @param who The character.
     * @param step What it does.
     * @param time Which step of time it is.
     */
    private void act(long who, @NonNull Step.Act step, long time) {
        final ActionKind action = state.getPacks().rules().actions().get(step.action());
        if (action == null) {
            fail(who, MessageIds.ACTION_UNKNOWN);
            return;
        }
        final boolean isSelf = step.patient().equals(surroundings.id(who));
        final long tool = instrument(who, action, step.instrument());
        if (!isSelf
                && !(action.aim() == null || tool < 0
                        ? reach(who, step.patient(), time)
                        : comeIntoRange(
                                who, step.patient(), happenings.range(who, action, tool), time))) {
            return;
        }
        final long patient = state.find(step.patient()).orElseThrow();
        final ToClient.Value value =
                new ToClient.Value(MessageIds.THING, step.patient().toString());
        if (isCarriedByOther(who, patient)) {
            fail(who, MessageIds.ACTION_CARRIED, value);
            return;
        }
        if (action.self() == (isSelf ? ActionKind.Self.NEVER : ActionKind.Self.ONLY)
                || !happenings.fits(action.patient(), patient)) {
            fail(who, MessageIds.ACTION_CANNOT, value);
            return;
        }
        if (step.instrument() == null && action.instrument() != null) {
            fail(who, MessageIds.ACTION_NEEDS_INSTRUMENT, value);
            return;
        }
        final long instrument = instrument(who, action, step.instrument());
        if (instrument < 0 || instrument == patient && step.instrument() != null) {
            fail(
                    who,
                    MessageIds.ACTION_NOT_HELD,
                    new ToClient.Value(MessageIds.INSTRUMENT, step.instrument().toString()));
            return;
        }
        if (action.instrument() != null && !happenings.fits(action.instrument(), instrument)) {
            fail(
                    who,
                    MessageIds.ACTION_CANNOT,
                    new ToClient.Value(MessageIds.THING, step.instrument().toString()));
            return;
        }
        final String obstacle = happenings.obstacle(who, action, instrument, patient);
        if (obstacle != null) {
            if (instrument == who) {
                fail(who, obstacle, value);
            } else {
                fail(
                        who,
                        obstacle,
                        value,
                        new ToClient.Value(MessageIds.INSTRUMENT, step.instrument().toString()));
            }
            return;
        }
        final int rounds = happenings.rounds(who, action, instrument, patient);
        final Work work = state.get(Parts.WORK, who);
        final int done = work == null ? 1 : work.rounds() + 1;
        if (done >= rounds && isWaitingForDice(who, step, action)) {
            return;
        }
        if (!move(who, step, action) || !spend(who, action.cost())) {
            return;
        }
        if (rounds > 1) {
            if (done == 1) {
                happenings.begin(who, action, instrument, patient);
            }
            if (done < rounds) {
                state.attach(Parts.WORK, who, new Work(step, done, 0));
                return;
            }
        }
        state.detach(Parts.WORK, who);
        state.detach(Parts.ROLLING, who);
        final int distance = action.aim() == null || isSelf ? 0 : distance(who, step.patient());
        if (!happenings.perform(who, action, instrument, patient, distance)) {
            finish(who);
        }
    }

    /**
     * Ask the player of a character to roll, if that is theirs to do. This comes before it costs
     * anything, but only once the character could do it, since nobody wants to wait after rolling.
     *
     * @param who The character.
     * @param step What it does.
     * @param action The kind of action.
     * @return True while the player hasn't.
     */
    private boolean isWaitingForDice(long who, @NonNull Step step, @NonNull ActionKind action) {
        if (action.check() == null
                || !state.getPacks().rules().checks().get(action.check()).isAsked()
                || !party.isPlayed(who)
                || !canSpend(who, action.cost())) {
            return false;
        }
        final Rolling rolling = Rolling.of(state, who);
        if (rolling == null) {
            state.attach(Parts.ROLLING, who, new Rolling(step, false));
        }
        return rolling == null || !rolling.isRolled();
    }

    /**
     * Go on walking until something is close enough to be aimed at, or give up. Whoever has to walk
     * anyway goes on until it is close enough to hit it well.
     *
     * @param who The character.
     * @param thing What to aim at.
     * @param range How far it can be aimed.
     * @param time Which step of time it is.
     * @return True once it is close enough and in sight.
     */
    private boolean comeIntoRange(
            long who, @NonNull ThingId thing, @NonNull Happenings.Range range, long time) {
        final Knowledge knowledge = state.get(Parts.KNOWLEDGE, who);
        final ThingView root = root(knowledge, thing);
        if (root != null
                && root.at().map().equals(state.whereIs(who).map())
                && knowledge.view(thing).inSight()
                && state.find(thing).isPresent()
                && isInReach(who, root, state.whereIs(who).at(), enough(who, range))) {
            stand(who);
            return true;
        }
        return reach(who, thing, time);
    }

    private int enough(long who, @NonNull Happenings.Range range) {
        return state.get(Parts.ORDERS, who).path().isEmpty() ? range.far() : range.near();
    }

    /**
     * Forget the rest of the way a character was on.
     *
     * @param who The character.
     */
    private void stand(long who) {
        final Orders orders = state.get(Parts.ORDERS, who);
        if (!orders.path().isEmpty()) {
            state.attach(Parts.ORDERS, who, orders.along(List.of(), 0));
        }
    }

    /**
     * How far away a character is from something.
     *
     * @param who The character.
     * @param thing The thing.
     * @return The distance between them, 0 if they touch.
     */
    private int distance(long who, @NonNull ThingId thing) {
        final ThingView root = root(state.get(Parts.KNOWLEDGE, who), thing);
        return surroundings
                .layout(root.at().map())
                .distance(
                        state.blueprint(who),
                        state.whereIs(who).at(),
                        root.id().id(),
                        state.getPacks().blueprint(root.blueprint()),
                        root.at());
    }

    /**
     * Go on doing something to a place.
     *
     * @param who The character.
     * @param step What it does.
     * @param time Which step of time it is.
     */
    private void actAt(long who, @NonNull Step.ActAt step, long time) {
        final ActionKind action = state.getPacks().rules().actions().get(step.action());
        if (action == null) {
            fail(who, MessageIds.ACTION_UNKNOWN);
            return;
        }
        if (!state.whereIs(who).map().equals(step.map())) {
            fail(who, MessageIds.WALK_OTHER_MAP);
            return;
        }
        final long instrument = instrument(who, action, step.instrument());
        if (instrument < 0) {
            fail(
                    who,
                    MessageIds.ACTION_NOT_HELD,
                    new ToClient.Value(MessageIds.INSTRUMENT, step.instrument().toString()));
            return;
        }
        if (action.aim() == null
                || action.aim().place() == null
                || !happenings.fits(action.instrument(), instrument)) {
            fail(
                    who,
                    MessageIds.ACTION_CANNOT,
                    new ToClient.Value(MessageIds.THING, step.instrument().toString()));
            return;
        }
        if (isTooFar(step.at())) {
            fail(who, MessageIds.WALK_NO_WAY);
            return;
        }
        final Position from = state.whereIs(who);
        final int range = enough(who, happenings.range(who, action, instrument));
        final boolean isClose =
                from.at().distance(step.at())
                                <= Layout.radius(state.blueprint(who)) + (double) range
                        && surroundings
                                .layout(step.map())
                                .sees(state.blueprint(who), from, step.at());
        if (!isClose && !walk(who, time, space -> Layout.at(space, step.at()), end -> true)) {
            return;
        }
        stand(who);
        if (!move(who, step, action) || !spend(who, action.cost())) {
            return;
        }
        state.detach(Parts.WORK, who);
        happenings.performAt(who, action, instrument, step.at(), step.turn());
        finish(who);
    }

    /**
     * Use some of the way a character can walk in a round for something else, such as getting up.
     * In real time, that takes as long as walking there would.
     *
     * @param who The character.
     * @param step What it does.
     * @param action The kind of action, with how much of the way it takes.
     * @return False if it has to wait.
     */
    private boolean move(long who, @NonNull Step step, @NonNull ActionKind action) {
        final int share = action.move();
        if (share == 0) {
            return true;
        }
        final InTurns turns = state.get(Parts.IN_TURNS, who);
        if (turns == null) {
            final Work work = state.get(Parts.WORK, who);
            final int steps = work == null ? 1 : work.steps() + 1;
            // The rounds it has already spent on it stay, as each takes the way again
            final int rounds = work == null ? 0 : work.rounds();
            state.attach(Parts.WORK, who, new Work(step, rounds, steps));
            return (long) steps * Units.THOUSAND >= (long) share * stepsPerRound;
        }
        if (turns.actionsLeft() < action.cost()) {
            // It has to wait anyway, so this doesn't take anything yet
            return true;
        }
        final long all = state.getPacks().definitions().turns().move();
        final int needed = (int) Math.ceilDiv(all * share, Units.THOUSAND);
        if (turns.moveLeft() < needed) {
            party.hold(who);
            party.tell(who, MessageIds.WALK_OUT_OF_MOVE);
            return false;
        }
        state.attach(Parts.IN_TURNS, who, turns.walked(needed));
        return true;
    }

    /**
     * Whether another creature holds or wears a thing, or something it is in.
     *
     * @param who The character.
     * @param thing The thing.
     * @return True if one does.
     */
    private boolean isCarriedByOther(long who, long thing) {
        return state.holding(thing).stream()
                .anyMatch(held -> held.holder() != who && held.isCarried());
    }

    /**
     * What a character does something with.
     *
     * @param who The character.
     * @param action What it does.
     * @param tool What it should be, or null for bare hands.
     * @return The thing it has, the character itself for bare hands, or -1 if it doesn't have it
     *     where the action needs it.
     */
    private long instrument(long who, @NonNull ActionKind action, ThingId tool) {
        if (tool == null) {
            return who;
        }
        final OptionalLong found = state.find(tool);
        if (found.isEmpty()) {
            return -1;
        }
        final Held held = state.get(GameState.HELD, found.getAsLong());
        return held != null
                        && held.holder() == who
                        && (held.relation() == Relation.HELD_BY
                                || held.relation() == Relation.CARRIED_BY && !action.inHand())
                ? found.getAsLong()
                : -1;
    }

    /** Whether a character could do something right now that takes some of its actions. */
    private boolean canSpend(long who, int cost) {
        final InTurns turns = state.get(Parts.IN_TURNS, who);
        return cost == 0
                || (turns == null
                        ? state.get(Parts.REST, who) == null
                        : turns.actionsLeft() >= cost);
    }

    /**
     * Use some of the actions a character has in a round, if there are enough.
     *
     * @param who The character.
     * @param cost How many.
     * @return False if it has to wait.
     */
    private boolean spend(long who, int cost) {
        if (cost == 0) {
            return true;
        }
        final InTurns turns = state.get(Parts.IN_TURNS, who);
        if (turns == null) {
            if (state.get(Parts.REST, who) != null) {
                return false;
            }
            final int actions = state.getPacks().definitions().turns().actions();
            final int steps = Math.ceilDiv(cost * stepsPerRound, actions);
            state.attach(Parts.REST, who, new Rest(steps));
            return true;
        }
        if (turns.actionsLeft() < cost) {
            party.hold(who);
            party.tell(who, MessageIds.ACTION_OUT_OF_ACTIONS);
            return false;
        }
        state.attach(Parts.IN_TURNS, who, turns.acted(cost));
        return true;
    }

    /**
     * Go on staying close to someone, which nobody does during turns.
     *
     * @param who The character.
     * @param whom Who to stay close to.
     * @param time Which step of time it is.
     */
    private void follow(long who, @NonNull ThingId whom, long time) {
        if (state.get(Parts.IN_TURNS, who) != null) {
            return;
        }
        party.inform(who, whom, false);
        final ThingView root = root(state.get(Parts.KNOWLEDGE, who), whom);
        final Position at = state.whereIs(who);
        if (root == null || !at.map().equals(root.at().map())) {
            fail(who, MessageIds.THING_GONE, new ToClient.Value(MessageIds.THING, whom.toString()));
            return;
        }
        if (isInReach(who, root, at.at(), FOLLOW)) {
            final Orders orders = state.get(Parts.ORDERS, who);
            if (!orders.path().isEmpty()) {
                state.attach(Parts.ORDERS, who, orders.along(List.of(), 0));
            }
        } else {
            approach(who, root, time);
        }
    }

    /**
     * Go on leaving for another map.
     *
     * @param who The character.
     * @param step The way out.
     * @param time Which step of time it is.
     */
    private void leave(long who, @NonNull Step.Leave step, long time) {
        final Position from = state.whereIs(who);
        if (!from.map().equals(step.map())) {
            fail(who, MessageIds.WALK_OTHER_MAP);
            return;
        }
        final MapLink link = surroundings.map(from.map()).links().get(step.link());
        if (link == null || link.to() == null) {
            fail(who, MessageIds.LEAVE_NOWHERE);
            return;
        }
        final Shape area = surroundings.map(from.map()).areas().get(link.area());
        if (!area.contains(from.at()) && !walkInto(who, area, time)) {
            return;
        }
        if (!state.isOpen(from.map(), link)) {
            fail(who, MessageIds.LEAVE_CLOSED);
            return;
        }
        final Point arrival = arrival(who, link.to(), link.arrive());
        if (arrival == null) {
            fail(who, MessageIds.LEAVE_FULL);
            return;
        }
        final ThingId id = surroundings.id(who);
        state.move(who, new Position(link.to(), arrival, 0, from.turn()));
        finish(who);
        // Those who follow come along
        for (long other : surroundings.sorted(state.having(Parts.ORDERS))) {
            final List<Step> steps = state.get(Parts.ORDERS, other).steps();
            if (!steps.isEmpty()
                    && steps.getFirst() instanceof Step.Follow(ThingId whom)
                    && whom.equals(id)
                    && state.whereIs(other).map().equals(from.map())) {
                final List<Step> now = new ArrayList<>(steps);
                now.addFirst(step);
                state.attach(Parts.ORDERS, other, new Orders(now, List.of(), false, 0));
            }
        }
    }

    /**
     * Where in an area of another map a character can stand.
     *
     * @param who The character.
     * @param map The map's ID.
     * @param area The area's name there.
     * @return The place, or null if it is full.
     */
    private Point arrival(long who, @NonNull String map, @NonNull String area) {
        state.open(map);
        final Shape shape = surroundings.map(map).areas().get(area);
        return place(surroundings.space(state.blueprint(who), map, who, true), shape);
    }

    /**
     * The free place closest to the middle of an area.
     *
     * @param space Where the creature can stand.
     * @param area The area.
     * @return The place, or null if there is none.
     */
    static Point place(@NonNull Space space, @NonNull Shape area) {
        final Point least = area.least();
        final Point most = area.most();
        final Point middle =
                new Point(
                        (int) (((long) least.x() + most.x()) / 2),
                        (int) (((long) least.y() + most.y()) / 2));
        final List<Point> places = space.freeIn(area, middle, 1);
        return places.isEmpty() ? null : places.getFirst();
    }

    /**
     * Go on walking, after working out the way if need be.
     *
     * @param who The character.
     * @param time Which step of time it is.
     * @param goals Gives the places that would do.
     * @param isGood Whether the place the character is on its way to still does.
     * @return True once the character has arrived.
     */
    private boolean walk(
            long who,
            long time,
            @NonNull Function<Space, List<Point>> goals,
            @NonNull Predicate<Point> isGood) {
        final Position from = state.whereIs(who);
        final Space space = surroundings.space(state.blueprint(who), from.map(), who, true);
        Orders orders = state.get(Parts.ORDERS, who);
        if (orders.path().isEmpty() || !isGood.test(orders.path().getLast())) {
            if (orders.waited() % RETRY != 0) {
                waitLonger(who);
                return false;
            }
            final List<Point> path = PathFinder.find(space, from.at(), goals.apply(space));
            if (path.isEmpty()) {
                final Space empty =
                        surroundings.space(state.blueprint(who), from.map(), who, false);
                if (PathFinder.find(empty, from.at(), goals.apply(empty)).isEmpty()) {
                    fail(who, MessageIds.WALK_NO_WAY);
                } else {
                    waitLonger(who);
                }
                return false;
            }
            orders = orders.along(path, orders.waited());
            state.attach(Parts.ORDERS, who, orders);
        }
        return advance(who, time, space, orders);
    }

    /**
     * Walk along a character's path as far as it gets in one step of time.
     *
     * @param who The character.
     * @param time Which step of time it is.
     * @param space Where it can walk.
     * @param orders What it has to do, with the path.
     * @return True if it reached the end.
     */
    private boolean advance(long who, long time, @NonNull Space space, @NonNull Orders orders) {
        final InTurns turns = state.get(Parts.IN_TURNS, who);
        // Crawling a meter takes as much out of a round as walking two
        final long pace = surroundings.pace(who);
        final int may =
                turns == null
                        ? share(time, pace)
                        : (int)
                                Math.min(
                                        share(time, pace),
                                        Math.ceilDiv(turns.moveLeft() * pace, Units.THOUSAND));
        final LinkedList<Point> path = new LinkedList<>(orders.path());
        final Position from = state.whereIs(who);
        Point at = from.at();
        int left = may;
        boolean isBlocked = false;
        while (!path.isEmpty() && (left > 0 || at.equals(path.getFirst()))) {
            final Point next = path.getFirst();
            final double distance = at.distance(next);
            final double part = distance <= left ? 1 : left / distance;
            final Point to =
                    new Point(
                            (int) Math.rint(at.x() + part * ((double) next.x() - at.x())),
                            (int) Math.rint(at.y() + part * ((double) next.y() - at.y())));
            if (!to.equals(at) && !space.canStep(at, to)) {
                isBlocked = true;
                break;
            }
            left -= Math.min(left, (int) Math.ceil(distance));
            at = to;
            if (to.equals(next)) {
                path.removeFirst();
            }
        }
        final boolean isMoved = !at.equals(from.at());
        if (isMoved) {
            state.move(who, new Position(from.map(), at, 0, from.at().turnTo(at)));
            if (turns != null) {
                state.attach(
                        Parts.IN_TURNS,
                        who,
                        turns.walked(
                                Math.min(
                                        turns.moveLeft(),
                                        (int) ((may - left) * (long) Units.THOUSAND / pace))));
            }
        }
        if (path.isEmpty()) {
            state.attach(Parts.ORDERS, who, orders.along(List.of(), 0));
            return true;
        }
        if (isBlocked) {
            // Look for another way right after, unless that has just been tried
            state.attach(Parts.ORDERS, who, orders.along(List.of(), isMoved ? 0 : orders.waited()));
            if (!isMoved) {
                waitLonger(who);
            }
            return false;
        }
        state.attach(Parts.ORDERS, who, orders.along(path, 0));
        if (turns != null && state.get(Parts.IN_TURNS, who).moveLeft() == 0) {
            party.hold(who);
            party.tell(who, MessageIds.WALK_OUT_OF_MOVE);
        }
        return false;
    }

    /**
     * Wait for someone to get out of the way, but not forever.
     *
     * @param who The character.
     */
    private void waitLonger(long who) {
        final Orders orders = state.get(Parts.ORDERS, who);
        if (orders.waited() < PATIENCE) {
            state.attach(Parts.ORDERS, who, orders.along(List.of(), orders.waited() + 1));
        } else if (orders.steps().getFirst() instanceof Step.Follow) {
            state.attach(Parts.ORDERS, who, orders.along(List.of(), 0));
        } else {
            fail(who, MessageIds.WALK_BLOCKED);
        }
    }
}
