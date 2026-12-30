package com.ikalagaming.rpg.client.play;

import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.language.Choice;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns moving things between windows into what characters do. Whoever has a thing hands it over,
 * so that nothing gets anywhere by itself. For one thread.
 */
@RequiredArgsConstructor
public final class Handling {

    private final TextPlayer player;

    /**
     * What moving a thing takes.
     *
     * @param who Who does it.
     * @param action The ID of the action.
     * @param involved Who and what it involves, by role.
     * @param reason Why it can't be done now, or null if it can.
     */
    public record Task(
            @NonNull ThingId who,
            @NonNull String action,
            @NonNull Map<String, ThingId> involved,
            Choice.Reason reason) {}

    /**
     * What it takes to move a thing.
     *
     * @param now What the player knows.
     * @param thing The thing.
     * @param goal Where it should go.
     * @return It, or null if it is there already or nobody could.
     */
    public static Task task(@NonNull Moment now, @NonNull ThingId thing, @NonNull Goal goal) {
        final KnownWorld world = now.world();
        final ThingView view = world.view(thing);
        if (view == null
                || world.view(goal.of()) == null
                || thing.equals(goal.of())
                || world.isFrom(goal.of(), thing)
                || isThere(world, view, goal)) {
            return null;
        }
        final ThingId owner = world.carrier(thing).orElse(null);
        if (owner != null && !now.own().contains(owner)) {
            return null;
        }
        if (goal.where() == Goal.Where.INSIDE) {
            final ThingId holder = world.carrier(goal.of()).orElse(null);
            if (holder != null && owner != null && !holder.equals(owner)) {
                // One can't reach into someone else's pack, only hand them something
                return onto(world, owner, thing, holder);
            }
            final ThingId who = holder != null ? holder : owner != null ? owner : now.self();
            return now.own().contains(who) ? onto(world, who, thing, goal.of()) : null;
        }
        if (owner == null && !now.own().contains(goal.of())) {
            return onto(world, now.self(), thing, goal.of());
        }
        if (owner != null && !owner.equals(goal.of())) {
            return onto(world, owner, thing, goal.of());
        }
        final KnownWorld acting = world.actingAs(goal.of());
        return (goal.where() == Goal.Where.HANDS ? acting.toHand(thing) : acting.toPack(thing))
                .map(
                        choice ->
                                new Task(
                                        goal.of(),
                                        choice.action(),
                                        Map.of(Rules.PATIENT, thing),
                                        choice.reason()))
                .orElse(null);
    }

    private static boolean isThere(
            @NonNull KnownWorld world, @NonNull ThingView view, @NonNull Goal goal) {
        final boolean isOn = goal.of().equals(view.holder());
        return switch (goal.where()) {
            case HANDS -> isOn && view.relation() == Relation.HELD_BY;
            case PACK -> isOn && view.relation() == Relation.CARRIED_BY;
            case INSIDE -> isOn && view.relation() == Relation.IN;
            case CREATURE -> world.isFrom(view.id(), goal.of());
        };
    }

    private static Task onto(
            @NonNull KnownWorld world,
            @NonNull ThingId who,
            @NonNull ThingId thing,
            @NonNull ThingId onto) {
        return world.actingAs(who)
                .dragged(thing, onto)
                .map(
                        choice ->
                                new Task(
                                        who,
                                        choice.action(),
                                        Map.of(Rules.PATIENT, onto, Rules.INSTRUMENT, thing),
                                        choice.reason()))
                .orElse(null);
    }

    /**
     * Move things. What can't be moved stays where it is.
     *
     * @param now What the player knows.
     * @param things The things, in order.
     * @param goal Where they should go.
     * @param then Whether to do it after what characters do already.
     * @return How many are on their way.
     */
    public int move(
            @NonNull Moment now,
            @NonNull Collection<ThingId> things,
            @NonNull Goal goal,
            boolean then) {
        final Set<ThingId> busy = new HashSet<>();
        int count = 0;
        for (ThingId thing : things) {
            final Task task = task(now, thing, goal);
            if (task != null && task.reason() == null) {
                // One after another, if the same one does it
                player.act(
                        task.who(),
                        task.action(),
                        task.involved(),
                        then || busy.contains(task.who()));
                busy.add(task.who());
                ++count;
            }
        }
        return count;
    }

    /**
     * What someone could take out of something at once without carrying too much.
     *
     * @param now What the player knows.
     * @param who Who takes it.
     * @param from What it is in.
     * @return The things, in the order they are shown.
     */
    public static List<ThingId> fitting(
            @NonNull Moment now, @NonNull ThingId who, @NonNull ThingId from) {
        final KnownWorld world = now.world();
        final KnownWorld.Load load = world.load(who);
        final boolean isOnThem = world.isFrom(from, who);
        final List<ThingId> out = new ArrayList<>();
        long total = load.now();
        for (ThingView view : now.known().on(from, Relation.IN)) {
            final long more = isOnThem ? 0 : world.weight(view.id());
            if (load.most() == 0 || total + more <= load.most()) {
                total += more;
                out.add(view.id());
            }
        }
        return out;
    }
}
