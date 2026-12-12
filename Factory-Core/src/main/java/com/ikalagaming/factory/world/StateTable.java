package com.ikalagaming.factory.world;

import com.ikalagaming.factory.kvt.KVT;
import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.registry.BlockRegistry;
import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Orientation;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every state of every block, numbered densely when the registry loads, with what each state works
 * out to: its form and orientation, its turned collision, nav shape and solid faces. State ids are
 * for the running game only; chunks and the network carry names and state values. See the Block
 * States design doc, "States". Safe to share between threads once made.
 */
@Slf4j
public final class StateTable {
    /** A state id for a block this table doesn't know. */
    public static final int UNKNOWN = -1;

    /** The {@link #otherHalf} of a block of one cell, which has none. */
    public static final int ONE_CELL = -1;

    /** One block's place in the table. */
    private record Entry(@NonNull BlockDefinition definition, int first) {}

    /** Each block by its full name. */
    private final Map<String, Entry> byName;

    /** Each state's block name, by state id. */
    private final String[] names;

    /** Each state's number within its block, by state id. */
    private final int[] numbers;

    /** Each state's form, by state id; null for a block's one unnamed form. */
    private final String[] forms;

    /** Each state's orientation, by state id. */
    private final Orientation[] orientations;

    /** Each state's turned collision, by state id. */
    private final BlockShape[] shapes;

    /** Each state's outline, turned, by state id. */
    private final BlockShape[] outlines;

    /** How many faces a cell has. */
    private static final int FACE_COUNT = 6;

    /** Each state's climbable faces, turned, by state id. */
    private final int[] climbFaces;

    /** Each state's faces that need support, turned, by state id. */
    private final int[] supportFaces;

    /**
     * The face of each state's cell its other half is beyond, as in {@link Aim}, by state id: up
     * for a door's lower half, down for its upper half, ahead for a bed's foot and behind for its
     * head, {@link #ONE_CELL} for blocks of one cell.
     */
    private final int[] otherHalf;

    /** Each state's nav shape, by state id. */
    private final NavShape[] navShapes;

    /** Each state's solid faces, by state id. */
    private final int[] solidFaces;

    /** Block and value pairs already warned about, so each is logged once. */
    private final Set<String> warned = ConcurrentHashMap.newKeySet();

    /**
     * Number the states of some blocks.
     *
     * @param definitions The blocks by full name; numbered in name order, air added if missing.
     */
    private StateTable(@NonNull Map<String, BlockDefinition> definitions) {
        final Map<String, BlockDefinition> sorted = new TreeMap<>(definitions);
        sorted.putIfAbsent(
                World.AIR_NAME,
                new BlockDefinition(
                        "factory", "air", null, List.of(), BlockShape.EMPTY, Medium.AIR));
        int count = 0;
        for (BlockDefinition definition : sorted.values()) {
            count += definition.states().list().count();
        }
        byName = new HashMap<>();
        names = new String[count];
        numbers = new int[count];
        forms = new String[count];
        orientations = new Orientation[count];
        shapes = new BlockShape[count];
        outlines = new BlockShape[count];
        climbFaces = new int[count];
        supportFaces = new int[count];
        otherHalf = new int[count];
        Arrays.fill(otherHalf, ONE_CELL);
        navShapes = new NavShape[count];
        solidFaces = new int[count];
        final Map<BlockShape, NavShape> navs = new HashMap<>();
        int id = 0;
        for (Map.Entry<String, BlockDefinition> each : sorted.entrySet()) {
            final BlockDefinition definition = each.getValue();
            final BlockDefinition.States states = definition.states();
            byName.put(each.getKey(), new Entry(definition, id));
            for (int state = 0; state < states.list().count(); ++state, ++id) {
                names[id] = each.getKey();
                numbers[id] = state;
                forms[id] = states.form(state);
                orientations[id] = states.orient().orientation(states.list(), state);
                shapes[id] = definition.formShape(forms[id]).turned(orientations[id]);
                outlines[id] = definition.formOutline(forms[id]).turned(orientations[id]);
                climbFaces[id] = turnedFaces(definition.climb(), orientations[id]);
                supportFaces[id] = turnedFaces(definition.formSupport(forms[id]), orientations[id]);
                if (states.orient() == OrientKind.DOOR) {
                    final boolean upper =
                            OrientKind.UPPER.equals(
                                    states.list().value(state, OrientKind.KEY_HALF));
                    otherHalf[id] = upper ? Aim.DOWN : Aim.UP;
                    // The upper half stands on the lower, which holds it up
                    if (upper) {
                        supportFaces[id] = 0;
                    }
                } else if (states.orient() == OrientKind.BED) {
                    final int ahead =
                            OrientKind.faceOf(states.list().value(state, OrientKind.KEY_FACING));
                    final boolean head =
                            OrientKind.HEAD.equals(states.list().value(state, OrientKind.KEY_PART));
                    otherHalf[id] = head ? ahead ^ 1 : ahead;
                }
                navShapes[id] = navs.computeIfAbsent(shapes[id], NavShape::of);
                solidFaces[id] = shapes[id].solidFaces();
            }
        }
    }

    /**
     * The table of a registry's blocks.
     *
     * @param blocks The blocks.
     * @return The table.
     */
    public static StateTable of(@NonNull BlockRegistry blocks) {
        final Map<String, BlockDefinition> definitions = new HashMap<>();
        for (String name : blocks.getNames()) {
            blocks.find(name).ifPresent(definition -> definitions.put(name, definition));
        }
        return new StateTable(definitions);
    }

    /**
     * The table of some blocks.
     *
     * @param definitions The blocks by full name.
     * @return The table.
     */
    public static StateTable of(@NonNull Map<String, BlockDefinition> definitions) {
        return new StateTable(definitions);
    }

    /**
     * How many states there are.
     *
     * @return The count; ids run from 0 to one less.
     */
    public int size() {
        return names.length;
    }

    /**
     * Whether a block is known.
     *
     * @param name The block's full name.
     * @return True if it has states here.
     */
    public boolean contains(@NonNull String name) {
        return byName.containsKey(name);
    }

    /**
     * The blocks known.
     *
     * @return Their full names.
     */
    public Set<String> names() {
        return Set.copyOf(byName.keySet());
    }

    /**
     * A block's definition.
     *
     * @param name The block's full name.
     * @return The definition, or empty if the block isn't known.
     */
    public Optional<BlockDefinition> definition(@NonNull String name) {
        final Entry entry = byName.get(name);
        return entry == null ? Optional.empty() : Optional.of(entry.definition());
    }

    /**
     * A block's states.
     *
     * @param name The block's full name.
     * @return Its states; none for a block that isn't known.
     */
    public StateList states(@NonNull String name) {
        final Entry entry = byName.get(name);
        return entry == null ? StateList.NONE : entry.definition().states().list();
    }

    /**
     * The state id of a block. A state value the block doesn't have takes its key's default, and is
     * logged once.
     *
     * @param block The block, with its state data.
     * @return The id, or {@link #UNKNOWN} for a block this table doesn't know.
     */
    public int id(@NonNull Block block) {
        final Entry entry = byName.get(block.getName());
        if (entry == null) {
            return UNKNOWN;
        }
        final StateList states = entry.definition().states().list();
        final List<String> keys = states.keys();
        if (keys.isEmpty()) {
            return entry.first();
        }
        // Read straight from the data, since movement asks for every block it passes
        final Node node = block.getData() instanceof Node data ? data : null;
        boolean odd = node != null && node.values.size() > keys.size();
        int state = 0;
        for (int key = 0; key < keys.size(); ++key) {
            final List<String> values = states.values().get(key);
            int value = 0;
            if (node != null && node.hasChild(keys.get(key))) {
                value = values.indexOf(String.valueOf((Object) node.get(keys.get(key))));
                if (value < 0) {
                    value = 0;
                    odd = true;
                }
            }
            state = state * values.size() + value;
        }
        if (odd) {
            final Map<String, String> values = StateList.valuesIn(node);
            if (warned.add(block.getName() + values)) {
                log.warn(
                        "Block {} has state values it doesn't list, {}; using the defaults for"
                                + " those",
                        block.getName(),
                        values);
            }
        }
        return entry.first() + state;
    }

    /**
     * The state id of a block in a state.
     *
     * @param name The block's full name.
     * @param state The state's number within the block.
     * @return The id, or {@link #UNKNOWN} for a block this table doesn't know.
     */
    public int id(@NonNull String name, int state) {
        final Entry entry = byName.get(name);
        return entry == null ? UNKNOWN : entry.first() + state;
    }

    /**
     * The block a state id is.
     *
     * @param id The id.
     * @return The block's full name.
     */
    public String name(int id) {
        return names[id];
    }

    /**
     * A state's number within its block.
     *
     * @param id The id.
     * @return The number, 0 for the default state.
     */
    public int state(int id) {
        return numbers[id];
    }

    /**
     * A state as a block, with its values as state data.
     *
     * @param id The id.
     * @return A new block.
     */
    public Block block(int id) {
        return new Block(names[id], states(names[id]).node(numbers[id]));
    }

    /**
     * A block as this table writes it: every state value set, or no data for a block without
     * states, so equal states make equal blocks.
     *
     * @param block The block.
     * @return The same state, written out; the block itself when it isn't known.
     */
    public Block canonical(@NonNull Block block) {
        final int id = id(block);
        return id == UNKNOWN ? block : block(id);
    }

    /**
     * A block in a state given as text, as commands write it.
     *
     * @param name The block's full name.
     * @param values The values, like {@code facing=east,half=top}; keys left out take defaults.
     * @return The block.
     * @throws IllegalArgumentException If the block isn't known, or has no such key or value.
     */
    public Block block(@NonNull String name, @NonNull String values) {
        final Entry entry = byName.get(name);
        if (entry == null) {
            throw new IllegalArgumentException("There's no block named " + name);
        }
        final StateList states = entry.definition().states().list();
        final Map<String, String> chosen = StateList.parse(values);
        for (Map.Entry<String, String> value : chosen.entrySet()) {
            if (!states.keys().contains(value.getKey())) {
                throw new IllegalArgumentException(name + " has no state " + value.getKey());
            }
            if (!states.valuesOf(value.getKey()).contains(value.getValue())) {
                throw new IllegalArgumentException(
                        value.getKey()
                                + " can't be "
                                + value.getValue()
                                + "; it is one of "
                                + String.join(", ", states.valuesOf(value.getKey())));
            }
        }
        return block(entry.first() + states.state(chosen));
    }

    /**
     * A state's values as text, as {@link StateList#text(int)}.
     *
     * @param id The id.
     * @return The text; empty for a block without states.
     */
    public String text(int id) {
        return states(names[id]).text(numbers[id]);
    }

    /**
     * A state's form.
     *
     * @param id The id.
     * @return The form's name, or null for a block's one unnamed form.
     */
    public String form(int id) {
        return forms[id];
    }

    /**
     * How a state is turned.
     *
     * @param id The id.
     * @return The orientation.
     */
    public Orientation orientation(int id) {
        return orientations[id];
    }

    /**
     * A state's collision, turned.
     *
     * @param id The id.
     * @return The shape.
     */
    public BlockShape shape(int id) {
        return shapes[id];
    }

    /**
     * What of a state is aimed at and outlined, turned: its block's outline, or its collision.
     *
     * @param id The id.
     * @return The shape.
     */
    public BlockShape outline(int id) {
        return outlines[id];
    }

    /**
     * The faces of a state's cell a body inside climbs by, turned: a ladder's board.
     *
     * @param id The id.
     * @return A mask of {@code 1 << face}, faces as {@link com.ikalagaming.factory.sim.Aim#WEST} to
     *     {@link com.ikalagaming.factory.sim.Aim#SOUTH}; 0 if nothing climbs it.
     */
    public int climbFaces(int id) {
        return climbFaces[id];
    }

    /**
     * The faces of a state's cell that must be against a solid face of the block beyond, turned: a
     * ladder's wall.
     *
     * @param id The id.
     * @return A mask of {@code 1 << face}, faces as in {@link #climbFaces}; 0 for a block that
     *     stands anywhere.
     */
    public int supportFaces(int id) {
        return supportFaces[id];
    }

    /**
     * Whether a block in a state has the support it needs: each of its support faces against a
     * solid face of the block beyond. Blocks the table doesn't know count as whole, as they do for
     * collision, and so do unknown places, so nothing falls at the edge of what is loaded.
     *
     * @param id The block's state id.
     * @param x The block's x.
     * @param y Its y.
     * @param z Its z.
     * @param blocks The blocks around it.
     * @return True if it is supported or needs no support.
     */
    public boolean supported(int id, int x, int y, int z, @NonNull Placing.BlockAt blocks) {
        final int faces = supportFaces[id];
        if (faces == 0) {
            return true;
        }
        for (int face = 0; face < FACE_COUNT; ++face) {
            if ((faces & 1 << face) == 0) {
                continue;
            }
            final Block beyond =
                    blocks.block(x + Aim.stepX(face), y + Aim.stepY(face), z + Aim.stepZ(face));
            if (beyond == null) {
                continue;
            }
            final int beyondId = id(beyond);
            // The face of the block beyond that touches this one is the opposite face
            if (beyondId != UNKNOWN && (solidFaces[beyondId] & 1 << (face ^ 1)) == 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Where a state's other half is, for blocks of two cells: doors and beds.
     *
     * @param id The state id.
     * @return The face of its cell the other half is beyond, as in {@link Aim}: up for a door's
     *     lower half, down for its upper half, the way a bed faces for its foot and the other way
     *     for its head; {@link #ONE_CELL} for a block of one cell.
     */
    public int otherHalf(int id) {
        return otherHalf[id];
    }

    /**
     * Whether a block two cells tall has its other half: the same block, in the other half, where
     * {@link #otherHalf} says. Blocks of one cell always do, and so does a block whose other half
     * is in a place that isn't known, so nothing falls at the edge of what is loaded.
     *
     * @param id The block's state id.
     * @param x The block's x.
     * @param y Its y.
     * @param z Its z.
     * @param blocks The blocks around it.
     * @return True if it is whole.
     */
    public boolean whole(int id, int x, int y, int z, @NonNull Placing.BlockAt blocks) {
        final int face = otherHalf[id];
        if (face == ONE_CELL) {
            return true;
        }
        final Block other =
                blocks.block(x + Aim.stepX(face), y + Aim.stepY(face), z + Aim.stepZ(face));
        if (other == null) {
            return true;
        }
        final int otherId = id(other);
        // The other half's other half is back through the opposite face
        return otherId != UNKNOWN
                && names[otherId].equals(names[id])
                && otherHalf[otherId] == (face ^ 1);
    }

    /**
     * Turn a mask of faces.
     *
     * @param faces The faces as written, a mask of {@code 1 << face}.
     * @param orientation The turn.
     * @return The turned mask.
     */
    private static int turnedFaces(int faces, Orientation orientation) {
        int out = 0;
        for (int face = 0; face < FACE_COUNT; ++face) {
            if ((faces & 1 << face) != 0) {
                out |= 1 << orientation.face(face);
            }
        }
        return out;
    }

    /**
     * A state's shape for navigation.
     *
     * @param id The id.
     * @return The nav shape.
     */
    public NavShape navShape(int id) {
        return navShapes[id];
    }

    /**
     * The faces of the cell a state's collision covers entirely.
     *
     * @param id The id.
     * @return The mask, as {@link BlockShape#solidFaces()}.
     */
    public int solidFaces(int id) {
        return solidFaces[id];
    }

    /**
     * The value of a key in a state.
     *
     * @param id The id.
     * @param key The key.
     * @return The value, or null if the block has no such key.
     */
    public String value(int id, @NonNull String key) {
        return states(names[id]).value(numbers[id], key);
    }

    /**
     * Every state of a block, as ids.
     *
     * @param name The block's full name.
     * @return The ids, the default first; empty when the block isn't known.
     */
    public List<Integer> ids(@NonNull String name) {
        final Entry entry = byName.get(name);
        final List<Integer> ids = new ArrayList<>();
        if (entry != null) {
            for (int state = 0; state < entry.definition().states().list().count(); ++state) {
                ids.add(entry.first() + state);
            }
        }
        return ids;
    }

    /**
     * The state data written for a block in its default state.
     *
     * @param name The block's full name.
     * @return The data, or null for a block without states or one this table doesn't know.
     */
    public KVT defaultData(@NonNull String name) {
        return states(name).node(0);
    }
}
