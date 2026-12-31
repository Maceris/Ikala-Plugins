package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.space.Sight;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Keeps what characters know up to date. They see what nothing stands in front of, and remember the
 * rest where they last saw it.
 */
@RequiredArgsConstructor
final class Perception {

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /**
     * Have a character look around.
     *
     * @param who The character.
     * @param time What time it is.
     */
    void look(long who, long time) {
        final Position from = state.whereIs(who);
        final Sight sight = surroundings.sight(from.map());
        final Sight.Spot eye = surroundings.eye(who);
        final boolean isAware = !surroundings.isHelpless(who);

        final Set<Long> seen = new LinkedHashSet<>();
        for (long entity : surroundings.thingsOn(from.map())) {
            if (entity != who && !isAware
                    || surroundings.isInside(entity)
                            && entity != who
                            && !surroundings.canLookInto(who, entity)) {
                continue;
            }
            if (isCarried(entity, who)
                    || sight.seesAny(
                            eye,
                            surroundings.spots(
                                    sight,
                                    surroundings.id(entity),
                                    state.blueprint(entity),
                                    state.whereIs(entity)))) {
                seen.add(entity);
            }
        }
        final Map<ThingId, ThingView> views = new HashMap<>();
        seen.forEach(entity -> views.put(surroundings.id(entity), view(entity, seen)));

        final Knowledge before = state.get(Parts.KNOWLEDGE, who);
        final Map<ThingId, Knowledge.Known> now = new LinkedHashMap<>();
        for (Knowledge.Known known : (before == null ? Knowledge.NONE : before).things().values()) {
            final ThingView view = known.view();
            final ThingView current = views.remove(view.id());
            if (current != null) {
                now.put(view.id(), new Knowledge.Known(current, true));
                continue;
            }
            final boolean inSight =
                    isAware
                            && view.at().map().equals(from.map())
                            && sight.seesAny(
                                    eye,
                                    surroundings.spots(
                                            sight,
                                            view.id(),
                                            state.getPacks().blueprint(view.blueprint()),
                                            view.at()));
            if (inSight
                    && !isStillInside(who, view)
                    && (!known.watched() || isPutAway(view.id()))) {
                continue;
            }
            now.put(
                    view.id(),
                    new Knowledge.Known(view.inSight() ? view.lost(time) : view, inSight));
        }
        for (long entity : seen) {
            final ThingView view = views.get(surroundings.id(entity));
            if (view != null) {
                now.put(view.id(), new Knowledge.Known(view, true));
            }
        }
        final Knowledge after = new Knowledge(now);
        if (!after.equals(before)) {
            state.attach(Parts.KNOWLEDGE, who, after);
        }
    }

    /**
     * Have a character know of a thing without seeing it, and of whatever it is on or in.
     *
     * @param who The character.
     * @param thing The thing.
     * @param time What time it is.
     */
    void learn(long who, long thing, long time) {
        final Set<Long> all = new LinkedHashSet<>();
        long next = thing;
        while (all.add(next) && state.get(GameState.HELD, next) != null) {
            next = state.get(GameState.HELD, next).holder();
        }
        final Map<ThingId, Knowledge.Known> now =
                new LinkedHashMap<>(state.get(Parts.KNOWLEDGE, who).things());
        for (long one : all) {
            final ThingView view = view(one, all).lost(time);
            final Knowledge.Known known = now.get(view.id());
            if (known == null || !known.view().inSight()) {
                now.put(view.id(), new Knowledge.Known(view, false));
            }
        }
        state.attach(Parts.KNOWLEDGE, who, new Knowledge(now));
    }

    /**
     * Whether something is a character, or in its hands or on it.
     *
     * @param entity The thing.
     * @param who The character.
     * @return True if the character knows of it without looking.
     */
    private boolean isCarried(long entity, long who) {
        return entity == who || state.isOn(entity, who);
    }

    /**
     * Whether a character would think that a thing it saw in something is still in there, since it
     * can't look into it now.
     *
     * @param who The character.
     * @param view How the thing was when last seen.
     * @return True if so.
     */
    private boolean isStillInside(long who, @NonNull ThingView view) {
        if (view.relation() != Relation.IN) {
            return false;
        }
        final OptionalLong holder = state.find(view.holder());
        if (holder.isEmpty()) {
            return false;
        }
        final Position at = state.whereIs(holder.getAsLong());
        return at.map().equals(view.at().map())
                && at.at().equals(view.at().at())
                && !surroundings.canLookInHere(who, holder.getAsLong());
    }

    /**
     * Whether a thing is gone from where it was in a way that anyone watching would notice, rather
     * than having walked off.
     *
     * @param id What it is called.
     * @return True if it doesn't exist any more, or is inside something.
     */
    private boolean isPutAway(@NonNull ThingId id) {
        final var entity = state.find(id);
        return entity.isEmpty() || surroundings.isInside(entity.getAsLong());
    }

    /**
     * How a thing looks now.
     *
     * @param entity The thing.
     * @param seen Everything in sight. What a thing is on is only told if that is, too.
     * @return What there is to know.
     */
    private ThingView view(long entity, @NonNull Set<Long> seen) {
        final Blueprint blueprint = state.blueprint(entity);
        final Held held = state.get(GameState.HELD, entity);
        final boolean known = held != null && seen.contains(held.holder());
        final Relation relation = known ? held.relation() : null;
        return new ThingView(
                surroundings.id(entity),
                blueprint.id(),
                state.whereIs(entity),
                relation,
                known ? surroundings.id(held.holder()) : null,
                state.get(GameState.STATES, entity).values(),
                ThingView.IN_SIGHT,
                state.isUndisturbed(entity),
                missing(entity));
    }

    /**
     * What everyone can see is missing from a thing, such as hit points.
     *
     * @param entity The thing.
     * @return That pool, or nothing if it is full.
     */
    private List<ThingView.Missing> missing(long entity) {
        final Info.Health health = state.getPacks().rules().info().health();
        final int amount = health == null ? 0 : state.get(GameState.LOST, entity).of(health.pool());
        return amount == 0 ? List.of() : List.of(new ThingView.Missing(health.pool(), amount));
    }
}
