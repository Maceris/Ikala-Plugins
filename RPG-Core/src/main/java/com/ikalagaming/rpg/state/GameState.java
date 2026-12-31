package com.ikalagaming.rpg.state;

import com.ikalagaming.ecs.ComponentType;
import com.ikalagaming.ecs.Query;
import com.ikalagaming.ecs.Snapshot;
import com.ikalagaming.ecs.World;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.StateGroup;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.map.Cell;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Ground;
import com.ikalagaming.rpg.map.MapLink;
import com.ikalagaming.rpg.map.MapThing;
import com.ikalagaming.rpg.pack.PackIds;

import lombok.Getter;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Everything that is true in a playthrough right now.
 *
 * <p>Each thing is an entity in a {@link World}, so a {@link Snapshot} keeps all of it. A map's
 * things exist from when the map is opened, which happens the first time anything asks for it, and
 * start as its file describes them. The map itself never changes: {@link SaveFile} keeps only what
 * differs from it.
 *
 * <p>This is the state and what must always hold, such as that nothing is inside itself. What may
 * happen, and what follows from it, is up to the rules. Not safe to use from more than one thread
 * at a time.
 */
public final class GameState {

    /** What a thing is. Every thing has it. */
    public static final ComponentType<Kind> KIND = ComponentType.simulated("rpg:kind", Kind.class);

    /** Where a thing is, unless it is on another. */
    public static final ComponentType<Position> POSITION =
            ComponentType.simulated("rpg:position", Position.class);

    /** What a thing is on, unless it is on a map itself. */
    public static final ComponentType<Held> HELD = ComponentType.simulated("rpg:held", Held.class);

    /** The states a thing is in. Every thing has it, if only an empty one. */
    public static final ComponentType<States> STATES =
            ComponentType.simulated("rpg:states", States.class);

    /** What is missing from a thing's pools. Every thing has it, if only an empty one. */
    public static final ComponentType<Lost> LOST = ComponentType.simulated("rpg:lost", Lost.class);

    /** That a thing isn't as its map put it any more. */
    static final ComponentType<Moved> MOVED = ComponentType.simulated("rpg:moved", Moved.class);

    /** The group of states that says whether an opening can be gone through. */
    public static final String OPENNESS = "openness";

    /** The state of an opening that can be gone through. */
    public static final State OPEN = new State(OPENNESS, "open");

    /** The maps that are open. */
    private static final ComponentType<OpenMaps> OPEN_MAPS =
            ComponentType.simulated("rpg:open_maps", OpenMaps.class);

    /** The components only this class may change, since they have to fit together. */
    private static final Set<ComponentType<?>> OWN =
            Set.of(KIND, POSITION, HELD, STATES, LOST, MOVED, OPEN_MAPS);

    /** Everything that is a thing. */
    private static final Query THINGS = Query.of(KIND);

    /** Everything that is on another thing. */
    private static final Query HELD_THINGS = Query.of(HELD);

    /**
     * The packs being played.
     *
     * @return What they hold.
     */
    @Getter private final LoadedPacks packs;

    /** The things. */
    private final World world = new World();

    /** The entity of each thing there is. */
    private final Map<ThingId, Long> entities = new HashMap<>();

    /**
     * The state at the very start, with no map open yet.
     *
     * @param packs The packs to play.
     */
    public GameState(@NonNull LoadedPacks packs) {
        this.packs = packs;
        world.setResource(OPEN_MAPS, new OpenMaps(Collections.emptySortedMap(), 0));
    }

    /**
     * Everything as it is now, which stays the same whatever happens next.
     *
     * @return The snapshot.
     */
    public Snapshot snapshot() {
        return world.snapshot();
    }

    /**
     * Put everything back as it was.
     *
     * @param snapshot A snapshot of this playthrough.
     */
    public void restore(@NonNull Snapshot snapshot) {
        world.restore(snapshot);
        entities.clear();
        world.each(THINGS, entity -> entities.put(world.get(KIND, entity).id(), entity));
    }

    /**
     * A map as its file describes it.
     *
     * @param id The map's ID.
     * @return The map.
     * @throws IllegalArgumentException If there is none.
     */
    private GameMap map(@NonNull String id) {
        final GameMap out = packs.maps().get(id);
        if (out == null) {
            throw new IllegalArgumentException("There is no map " + id);
        }
        return out;
    }

    /**
     * The maps whose things exist.
     *
     * @return Their IDs, sorted.
     */
    public Collection<String> openMaps() {
        return world.getResource(OPEN_MAPS).ground().keySet();
    }

    /**
     * Make a map's things exist, as its file describes them. Does nothing if they already do.
     *
     * @param id The map's ID.
     * @throws IllegalArgumentException If there is no such map.
     */
    public void open(@NonNull String id) {
        final GameMap map = map(id);
        final OpenMaps open = world.getResource(OPEN_MAPS);
        if (open.ground().containsKey(id)) {
            return;
        }
        world.setResource(OPEN_MAPS, open.with(id, Collections.emptySortedMap()));
        for (MapThing thing : map.things().values()) {
            create(new ThingId(id, thing.id()), thing.blueprint(), startStates(thing));
        }
        for (MapThing thing : map.things().values()) {
            putAtStart(map, thing);
        }
    }

    /**
     * Put a thing where its map says it starts.
     *
     * @param map The map.
     * @param thing The thing, which exists, as does what it is on.
     */
    private void putAtStart(@NonNull GameMap map, @NonNull MapThing thing) {
        final long entity = entities.get(new ThingId(map.id(), thing.id()));
        if (thing.place().relation() == null) {
            world.set(POSITION, entity, startPosition(map, thing));
        } else {
            world.set(
                    HELD,
                    entity,
                    new Held(
                            thing.place().relation(),
                            entities.get(new ThingId(map.id(), thing.place().holder())),
                            thing.place().at(),
                            thing.place().turn()));
        }
    }

    /**
     * Where a map says a thing starts, if that is on the map itself.
     *
     * @param map The map.
     * @param thing The thing.
     * @return The position.
     */
    static Position startPosition(@NonNull GameMap map, @NonNull MapThing thing) {
        return new Position(map.id(), thing.place().at(), thing.place().up(), thing.place().turn());
    }

    /**
     * Turn something on the spot.
     *
     * @param entity The thing, which is on a map itself.
     * @param turn How far it is turned then, in thousandths of a degree.
     */
    public void turn(long entity, int turn) {
        final Position at = whereIs(entity);
        if (at.turn() != Units.withinTurn(turn)) {
            move(entity, new Position(at.map(), at.at(), at.up(), turn));
        }
    }

    /**
     * The states a thing on a map starts in.
     *
     * @param thing The thing.
     * @return A state for each group it has.
     */
    States startStates(@NonNull MapThing thing) {
        States out = startStates(packs.blueprint(thing.blueprint()));
        for (State state : thing.states()) {
            out = out.with(state);
        }
        return out;
    }

    /**
     * The states a kind of thing starts in.
     *
     * @param blueprint The kind of thing.
     * @return A state for each group it has.
     */
    States startStates(@NonNull Blueprint blueprint) {
        States out =
                new States(
                        packs.definitions().statesOf(blueprint).stream()
                                .map(StateGroup::first)
                                .toList());
        for (State state : blueprint.states()) {
            out = out.with(state);
        }
        return out;
    }

    /**
     * Make an entity for a thing, without a place.
     *
     * @param id What it is called.
     * @param blueprint What kind of thing it is.
     * @param states The states it is in.
     * @return The entity.
     */
    private long create(@NonNull ThingId id, @NonNull String blueprint, @NonNull States states) {
        final long entity = world.create();
        world.set(KIND, entity, new Kind(id, blueprint));
        world.set(STATES, entity, states);
        world.set(LOST, entity, Lost.NOTHING);
        entities.put(id, entity);
        return entity;
    }

    /**
     * Find a thing, opening the map it started on if need be.
     *
     * @param id What it is called.
     * @return Its entity, or empty if there never was such a thing, or it is gone.
     */
    public OptionalLong find(@NonNull ThingId id) {
        if (packs.maps().containsKey(id.map())) {
            open(id.map());
        }
        final Long entity = entities.get(id);
        return entity == null ? OptionalLong.empty() : OptionalLong.of(entity);
    }

    /**
     * Every thing there is on the open maps.
     *
     * @return The entities, in the order they were made.
     */
    public List<Long> things() {
        final List<Long> out = new ArrayList<>();
        world.each(THINGS, out::add);
        return out;
    }

    /**
     * What is on a thing, or in it, held or worn by it.
     *
     * @param holder The thing's entity.
     * @return The entities directly on it.
     */
    public List<Long> on(long holder) {
        final List<Long> out = new ArrayList<>();
        world.each(
                HELD_THINGS,
                entity -> {
                    if (world.get(HELD, entity).holder() == holder) {
                        out.add(entity);
                    }
                });
        return out;
    }

    /**
     * What a thing is on, what that is on, and so on, up to what is on the map itself.
     *
     * @param entity The thing's entity.
     * @return How each is on the next, the thing itself first. None if it is on the map itself.
     */
    public List<Held> holding(long entity) {
        final List<Held> out = new ArrayList<>();
        Held held = world.get(HELD, entity);
        while (held != null) {
            out.add(held);
            held = world.get(HELD, held.holder());
        }
        return out;
    }

    /**
     * Whether a thing is on another, in it, or held or worn by it, directly or not.
     *
     * @param entity The thing's entity.
     * @param holder The other's entity.
     * @return True if it is. A thing isn't on itself.
     */
    public boolean isOn(long entity, long holder) {
        return holding(entity).stream().anyMatch(held -> held.holder() == holder);
    }

    /**
     * What a thing has of some kind.
     *
     * @param type The kind of component, such as {@link #STATES}.
     * @param entity The thing's entity.
     * @return The value, or null if it has none.
     * @param <T> The type of the value.
     */
    public <T> T get(@NonNull ComponentType<T> type, long entity) {
        return world.get(type, entity);
    }

    /**
     * What kind of thing something is.
     *
     * @param entity The thing's entity.
     * @return The blueprint.
     */
    public Blueprint blueprint(long entity) {
        return packs.blueprint(world.get(KIND, entity).blueprint());
    }

    /**
     * Where a thing is on a map, even if it is on another thing.
     *
     * @param entity The thing's entity.
     * @return Its position. On top of something, that is as high as its top.
     */
    public Position whereIs(long entity) {
        final Held held = world.get(HELD, entity);
        if (held == null) {
            return world.get(POSITION, entity);
        }
        final Position holder = whereIs(held.holder());
        final int height =
                held.relation() == Relation.ON ? blueprint(held.holder()).size().height() : 0;
        return new Position(
                holder.map(),
                holder.at().plus(held.offset().turned(holder.turn())),
                holder.up() + height,
                Units.withinTurn(holder.turn() + held.turn()));
    }

    /**
     * Put a thing somewhere on a map. What is on it comes along.
     *
     * @param entity The thing's entity.
     * @param position Where to put it.
     * @throws IllegalArgumentException If there is no such map, or it is an opening, which stays in
     *     its wall.
     */
    public void move(long entity, @NonNull Position position) {
        checkMovable(entity);
        open(position.map());
        setMoved(entity);
        world.remove(HELD, entity);
        world.set(
                POSITION,
                entity,
                new Position(
                        position.map(),
                        position.at(),
                        position.up(),
                        Units.withinTurn(position.turn())));
    }

    /**
     * Put a thing on another. What is on it comes along.
     *
     * @param entity The thing's entity.
     * @param held What to put it on, and how.
     * @throws IllegalArgumentException If that can't hold things this way, is the thing itself or
     *     is on it, or if the thing is an opening, which stays in its wall.
     */
    public void put(long entity, @NonNull Held held) {
        checkMovable(entity);
        checkExists(held.holder());
        if (!canHold(held.relation(), held.holder())) {
            throw new IllegalArgumentException(
                    "Nothing can be "
                            + held.relation().getKey()
                            + " "
                            + world.get(KIND, held.holder()).id());
        }
        if (held.holder() == entity || isOn(held.holder(), entity)) {
            throw new IllegalArgumentException(
                    world.get(KIND, entity).id() + " can't be on itself");
        }
        setMoved(entity);
        world.remove(POSITION, entity);
        world.set(
                HELD,
                entity,
                new Held(
                        held.relation(),
                        held.holder(),
                        held.offset(),
                        Units.withinTurn(held.turn())));
    }

    /**
     * Note that a thing was moved.
     *
     * @param entity The thing's entity.
     */
    void setMoved(long entity) {
        world.set(MOVED, entity, new Moved());
    }

    /**
     * Whether a thing is still as its map put it: neither it nor what it is on was ever moved. Its
     * states may have changed.
     *
     * @param entity The thing's entity.
     * @return False once it was moved, even if it is back in its place, and for things made in
     *     play.
     */
    public boolean isUndisturbed(long entity) {
        return !world.has(MOVED, entity)
                && holding(entity).stream().noneMatch(held -> world.has(MOVED, held.holder()));
    }

    /**
     * Whether things can be on another in some way.
     *
     * @param relation The way.
     * @param holder The other thing's entity.
     * @return True if they can.
     */
    public boolean canHold(@NonNull Relation relation, long holder) {
        return blueprint(holder).has(relation.getHolderTag());
    }

    /**
     * Change one state of a thing.
     *
     * @param entity The thing's entity.
     * @param state The new state.
     * @throws IllegalArgumentException If the thing can't be in it.
     */
    public void set(long entity, @NonNull State state) {
        checkExists(entity);
        final States states = world.get(STATES, entity);
        if (states.of(state.group()) == null || !packs.definitions().has(state)) {
            throw new IllegalArgumentException(world.get(KIND, entity).id() + " can't be " + state);
        }
        world.set(STATES, entity, states.with(state));
    }

    /**
     * Take something off a pool of a thing, such as its hit points. It can go below zero.
     *
     * @param entity The thing's entity.
     * @param pool The pool.
     * @param amount How much, in thousandths. Less than nothing puts some back, but not more than
     *     was missing.
     * @throws IllegalArgumentException If there is no such pool.
     */
    public void lose(long entity, @NonNull String pool, int amount) {
        checkExists(entity);
        if (!packs.rules().isPool(pool)) {
            throw new IllegalArgumentException("There is no pool " + pool);
        }
        final Lost lost = world.get(LOST, entity);
        final long now = Math.clamp((long) lost.of(pool) + amount, 0, Integer.MAX_VALUE);
        world.set(LOST, entity, lost.with(pool, (int) now));
    }

    /**
     * Make a new thing.
     *
     * @param blueprint The ID of the kind of thing.
     * @param position Where to put it.
     * @return Its entity.
     * @throws IllegalArgumentException If there is no such kind or map, or it is an opening, which
     *     only maps can have.
     */
    public long make(@NonNull String blueprint, @NonNull Position position) {
        final OpenMaps open = world.getResource(OPEN_MAPS);
        final long number = open.made() + 1;
        final String name = blueprint.substring(blueprint.lastIndexOf('/') + 1);
        final long entity =
                remake(
                        new ThingId(position.map(), PackIds.nameOf(name) + ThingId.MADE + number),
                        blueprint,
                        position);
        setMade(number);
        return entity;
    }

    /**
     * Make a thing that was made before, for loading a save.
     *
     * @param id What it is called.
     * @param blueprint The ID of the kind of thing.
     * @param position Where to put it.
     * @return Its entity.
     * @throws IllegalArgumentException If there is no such kind or map, or it is an opening.
     */
    long remake(@NonNull ThingId id, @NonNull String blueprint, @NonNull Position position) {
        final Blueprint kind = packs.blueprint(blueprint);
        if (!kind.canBeMade()) {
            throw new IllegalArgumentException(blueprint + " can't be made");
        }
        open(position.map());
        final long entity = create(id, blueprint, startStates(kind));
        move(entity, position);
        return entity;
    }

    /**
     * How many things have been made in play.
     *
     * @return The number, gone ones included.
     */
    long made() {
        return world.getResource(OPEN_MAPS).made();
    }

    /**
     * Set how many things have been made in play.
     *
     * @param made The number.
     */
    void setMade(long made) {
        world.setResource(OPEN_MAPS, new OpenMaps(world.getResource(OPEN_MAPS).ground(), made));
    }

    /**
     * Take a thing out of the world for good. What was on it drops to the floor where it is.
     *
     * @param entity The thing's entity.
     */
    public void remove(long entity) {
        checkExists(entity);
        for (long other : on(entity)) {
            final Position position = whereIs(other);
            move(other, new Position(position.map(), position.at(), 0, position.turn()));
        }
        entities.remove(world.get(KIND, entity).id());
        world.destroy(entity);
    }

    /**
     * The ground of a map as it is now.
     *
     * @param map The map's ID.
     * @param cell Which part of it.
     * @return The ground, or null if there is none.
     */
    public Ground ground(@NonNull String map, @NonNull Cell cell) {
        final Ground changed = changedGround(map).get(cell);
        return changed != null ? changed : map(map).ground().get(cell);
    }

    /**
     * The ground of a map that isn't as its file says.
     *
     * @param map The map's ID.
     * @return The ground by cell.
     */
    public SortedMap<Cell, Ground> changedGround(@NonNull String map) {
        return world.getResource(OPEN_MAPS)
                .ground()
                .getOrDefault(map, Collections.emptySortedMap());
    }

    /**
     * Change the ground of a map.
     *
     * @param map The map's ID.
     * @param cell Which part of it. There has to be ground already.
     * @param ground What it is like now.
     * @throws IllegalArgumentException If there is no ground there, or no such terrain.
     */
    public void setGround(@NonNull String map, @NonNull Cell cell, @NonNull Ground ground) {
        final Ground original = map(map).ground().get(cell);
        if (original == null || !packs.definitions().terrain().containsKey(ground.terrain())) {
            throw new IllegalArgumentException(
                    "The ground of " + map + " at " + cell + " can't be " + ground);
        }
        open(map);
        final SortedMap<Cell, Ground> cells = new TreeMap<>(changedGround(map));
        if (ground.equals(original)) {
            cells.remove(cell);
        } else {
            cells.put(cell, ground);
        }
        world.setResource(OPEN_MAPS, world.getResource(OPEN_MAPS).with(map, cells));
    }

    /**
     * Whether a link can be used right now: what it goes through is open, can't be closed, or is
     * gone.
     *
     * @param map The ID of the map it is on.
     * @param link The link.
     * @return True if it can.
     */
    public boolean isOpen(@NonNull String map, @NonNull MapLink link) {
        if (link.to() == null) {
            return false;
        }
        if (link.through() == null) {
            return true;
        }
        final OptionalLong opening = find(new ThingId(map, link.through()));
        if (opening.isEmpty()) {
            return true;
        }
        final State openness = world.get(STATES, opening.getAsLong()).of(OPENNESS);
        return openness == null || OPEN.equals(openness);
    }

    /**
     * Keep something about a thing that isn't part of the state itself, such as what a character is
     * doing. Snapshots keep it too, and it goes when the thing does.
     *
     * @param type The kind of component, which isn't one of this class's.
     * @param entity The thing's entity.
     * @param value The value.
     * @param <T> The type of the value.
     */
    public <T> void attach(@NonNull ComponentType<T> type, long entity, @NonNull T value) {
        checkOutside(type);
        checkExists(entity);
        world.set(type, entity, value);
    }

    /**
     * Drop something kept with {@link #attach}.
     *
     * @param type The kind of component.
     * @param entity The thing's entity.
     */
    public void detach(@NonNull ComponentType<?> type, long entity) {
        checkOutside(type);
        world.remove(type, entity);
    }

    /**
     * Every thing that has some kind of component.
     *
     * @param type The kind of component.
     * @return The entities, in the order they were made.
     */
    public List<Long> having(@NonNull ComponentType<?> type) {
        final List<Long> out = new ArrayList<>();
        world.each(Query.of(KIND, type), out::add);
        out.sort(null);
        return out;
    }

    /**
     * Something about the whole playthrough kept with {@link #share}.
     *
     * @param type What it is.
     * @return The value, or null if there is none.
     * @param <T> The type of the value.
     */
    public <T> T shared(@NonNull ComponentType<T> type) {
        return world.getResource(type);
    }

    /**
     * Keep something about the whole playthrough, such as what time it is. Snapshots keep it too.
     *
     * @param type What it is, which isn't one of this class's.
     * @param value The value.
     * @param <T> The type of the value.
     */
    public <T> void share(@NonNull ComponentType<T> type, @NonNull T value) {
        checkOutside(type);
        world.setResource(type, value);
    }

    /**
     * Make sure a component isn't one only this class may change.
     *
     * @param type The kind of component.
     */
    private static void checkOutside(@NonNull ComponentType<?> type) {
        if (OWN.contains(type)) {
            throw new IllegalArgumentException(type + " is part of the state itself");
        }
    }

    /**
     * Make sure a thing exists.
     *
     * @param entity Its entity.
     */
    private void checkExists(long entity) {
        if (!world.has(KIND, entity)) {
            throw new IllegalArgumentException("There is no thing " + entity);
        }
    }

    /**
     * Make sure a thing exists and can be somewhere else.
     *
     * @param entity Its entity.
     */
    private void checkMovable(long entity) {
        checkExists(entity);
        if (blueprint(entity).size().isOpening()) {
            throw new IllegalArgumentException(world.get(KIND, entity).id() + " stays in its wall");
        }
    }
}
