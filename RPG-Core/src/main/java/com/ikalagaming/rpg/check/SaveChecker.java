package com.ikalagaming.rpg.check;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.TreeBinarySerialization;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.StateGroup;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Ground;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.Problem;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.Stat;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.SaveFile;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

/**
 * Starts a campaign, changes everything in it, saves, loads and compares. This finds whatever in a
 * real campaign the game can't save, which its own small tests may not have thought of.
 */
final class SaveChecker {

    /** How far to move things, in thousandths of a meter. */
    private static final Point STEP = new Point(7, -3);

    /** How far to turn things, in thousandths of a degree. */
    private static final int TURN = 90_500;

    /** The campaign and what it needs. */
    private final LoadedPacks packs;

    SaveChecker(@NonNull LoadedPacks packs) {
        this.packs = packs;
    }

    /**
     * Check that a campaign can be saved at any time.
     *
     * @param campaign The campaign.
     * @param problems Told about whatever is different after loading.
     */
    void check(@NonNull PackManifest campaign, @NonNull Problems problems) {
        final GameState state = new GameState(packs);
        packs.maps().keySet().forEach(state::open);
        compare(campaign, state, problems);
        state.things().forEach(entity -> change(state, entity));
        makeEverything(state, campaign.start().map());
        changeGround(state);
        removeOne(state);
        compare(campaign, state, problems);
    }

    /**
     * Change everything about a thing that can be.
     *
     * @param state The playthrough.
     * @param entity The thing's entity.
     */
    private void change(@NonNull GameState state, long entity) {
        final Blueprint blueprint = state.blueprint(entity);
        for (StateGroup group : packs.definitions().statesOf(blueprint)) {
            final State now = state.get(GameState.STATES, entity).of(group.name());
            final int next = (group.states().indexOf(now.value()) + 1) % group.states().size();
            state.set(entity, new State(group.name(), group.states().get(next)));
        }
        for (Stat stat : packs.rules().stats().values()) {
            if (stat.isPool()) {
                state.lose(entity, stat.name(), 1);
            }
        }
        if (!blueprint.size().isOpening()) {
            final Position at = state.whereIs(entity);
            state.move(
                    entity, new Position(at.map(), at.at().plus(STEP), at.up(), at.turn() + TURN));
        }
    }

    /**
     * Make one of each kind of thing, and pile up those that can be.
     *
     * @param state The playthrough.
     * @param map The ID of the map to make them on.
     */
    private void makeEverything(@NonNull GameState state, @NonNull String map) {
        final List<Long> holders = new ArrayList<>();
        for (Blueprint blueprint : packs.definitions().blueprints().values()) {
            if (blueprint.isAbstract() || blueprint.size().isOpening()) {
                continue;
            }
            final long entity = state.make(blueprint.id(), new Position(map, STEP, 0, TURN));
            for (Relation relation : Relation.values()) {
                if (!holders.isEmpty() && state.canHold(relation, holders.getLast())) {
                    state.put(entity, new Held(relation, holders.getLast(), STEP, TURN));
                }
            }
            if (state.canHold(Relation.ON, entity)
                    || state.canHold(Relation.IN, entity)
                    || state.canHold(Relation.HELD_BY, entity)) {
                holders.add(entity);
            }
        }
    }

    /**
     * Change some ground on every map that has any.
     *
     * @param state The playthrough.
     */
    private void changeGround(@NonNull GameState state) {
        for (GameMap map : packs.maps().values()) {
            if (!map.ground().isEmpty()) {
                final Cell cell = map.ground().firstKey();
                final Ground ground = map.ground().get(cell);
                state.setGround(
                        map.id(),
                        cell,
                        new Ground(ground.terrain(), ground.height() + Ground.STEP));
            }
        }
    }

    /**
     * Take away the last thing with something on it, or else the last thing.
     *
     * @param state The playthrough.
     */
    private static void removeOne(@NonNull GameState state) {
        final List<Long> things = state.things();
        if (!things.isEmpty()) {
            state.remove(
                    things.reversed().stream()
                            .filter(entity -> !state.on(entity).isEmpty())
                            .findFirst()
                            .orElse(things.getLast()));
        }
    }

    /**
     * Save, load, and note what is different.
     *
     * @param campaign The campaign.
     * @param before The playthrough.
     * @param problems Told about what is different.
     */
    private void compare(
            @NonNull PackManifest campaign, @NonNull GameState before, @NonNull Problems problems) {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        TreeBinarySerialization.write(SaveFile.write(before), bytes);
        final Node read =
                TreeBinarySerialization.read(new ByteArrayInputStream(bytes.toByteArray()))
                        .orElse(null);
        if (read == null) {
            problems.add(campaign.file(), "", ProblemKind.SAVE_DIFFERS, campaign.id());
            return;
        }
        final SaveFile.Loaded loaded = SaveFile.read(read, packs);
        for (Problem note : loaded.notes()) {
            problems.add(campaign.file(), "", ProblemKind.SAVE_DIFFERS, note.message());
        }
        final GameState after = loaded.state();
        for (long entity : before.things()) {
            final ThingId id = before.get(GameState.KIND, entity).id();
            if (!isSame(before, entity, after, after.find(id))) {
                problems.add(campaign.file(), "", ProblemKind.SAVE_DIFFERS, id);
            }
        }
        for (String map : packs.maps().keySet()) {
            if (!before.changedGround(map).equals(after.changedGround(map))) {
                problems.add(campaign.file(), "", ProblemKind.SAVE_DIFFERS, map);
            }
        }
        if (before.things().size() != after.things().size()) {
            problems.add(campaign.file(), "", ProblemKind.SAVE_DIFFERS, campaign.id());
        }
    }

    /**
     * Whether a thing is the same in two playthroughs.
     *
     * @param before The one.
     * @param entity Its entity there.
     * @param after The other.
     * @param found Its entity there, if it is there.
     * @return True if it is.
     */
    private static boolean isSame(
            @NonNull GameState before,
            long entity,
            @NonNull GameState after,
            @NonNull OptionalLong found) {
        if (found.isEmpty()) {
            return false;
        }
        final long other = found.getAsLong();
        final Held held = before.get(GameState.HELD, entity);
        final Held otherHeld = after.get(GameState.HELD, other);
        if ((held == null) != (otherHeld == null)) {
            return false;
        }
        final boolean sameHolder =
                held == null
                        || held.relation() == otherHeld.relation()
                                && held.offset().equals(otherHeld.offset())
                                && held.turn() == otherHeld.turn()
                                && before.get(GameState.KIND, held.holder())
                                        .equals(after.get(GameState.KIND, otherHeld.holder()));
        return sameHolder
                && before.get(GameState.KIND, entity).equals(after.get(GameState.KIND, other))
                && before.get(GameState.STATES, entity).equals(after.get(GameState.STATES, other))
                && before.get(GameState.LOST, entity).equals(after.get(GameState.LOST, other))
                && before.whereIs(entity).equals(after.whereIs(other));
    }
}
