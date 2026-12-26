package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.Orientation;

import lombok.NonNull;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * How a block's state turns it: a short rule per kind, so content doesn't spell out 24 rotations,
 * as a block file's {@code orient} names it. See the Block States design doc, "Orientation".
 */
public enum OrientKind {
    /** Never turned. */
    NONE,
    /** {@code facing}: north, east, south or west, by quarter turns about up. */
    FACING,
    /** {@code facing}: any of the 6 faces; north turned to it. */
    FACING6,
    /** {@code axis}: x, y or z; the form, standing along y, laid along it. */
    AXIS,
    /**
     * Stairs: {@code facing} as {@link #FACING}, {@code half} turns the bottom form upside down
     * about its front-back line, and {@code shape} picks the straight, inner or outer form.
     */
    STAIRS,
    /** {@code half}: bottom, or top, the bottom form turned upside down. */
    SLAB,
    /**
     * Doors, two cells tall: {@code facing} as {@link #FACING}, {@code half} lower or upper, {@code
     * hinge} left or right and {@code open}. A closed door is its hinge's form; an open one is the
     * other hinge's form turned a quarter turn toward its hinge side, so its panel lies against
     * that side with the hinge where it was. The upper half is the {@code upper} form, drawn by the
     * lower half's model.
     */
    DOOR,
    /**
     * Fences: {@code north}, {@code east}, {@code south} and {@code west}, each {@code true} where
     * the fence joins what is on that side. Those four pick the form (a lone {@code post}, an
     * {@code end}, {@code straight}, a {@code corner}, a {@code tee} or a {@code cross}) and turn
     * it: each form's model has its arms on the north side first, going clockwise (an end to the
     * north, straight north and south, a corner north and east, a tee north, east and south).
     */
    FENCE,
    /**
     * Beds, two cells long: {@code facing} as {@link #FACING}, the way from the foot to the head,
     * and {@code part} {@code foot} or {@code head}, which is also the form. The head is the cell
     * ahead of the foot.
     */
    BED,
    /**
     * Gates, a door of one cell in a fence: {@code facing} as {@link #FACING}, with the gate across
     * it, and {@code open}, which picks the {@code closed} or {@code opened} form. Fences join its
     * two ends.
     */
    GATE;

    /** The state key of facing. */
    public static final String KEY_FACING = "facing";

    /** The state key of an axis. */
    public static final String KEY_AXIS = "axis";

    /** The state key of a stair's or slab's half. */
    public static final String KEY_HALF = "half";

    /** The state key of a stair's shape. */
    public static final String KEY_SHAPE = "shape";

    /** The bottom half. */
    public static final String BOTTOM = "bottom";

    /** The top half. */
    public static final String TOP = "top";

    /** The north side, as a {@code facing} value. */
    public static final String NORTH = "north";

    /** The east side, as a {@code facing} value. */
    public static final String EAST = "east";

    /** The south side, as a {@code facing} value. */
    public static final String SOUTH = "south";

    /** The west side, as a {@code facing} value. */
    public static final String WEST = "west";

    /** The top face, as a {@code facing6} value. */
    public static final String UP = "up";

    /** The bottom face, as a {@code facing6} value. */
    public static final String DOWN = "down";

    /** The four sides, as {@code facing} values, clockwise from north. */
    public static final List<String> SIDES = List.of(NORTH, EAST, SOUTH, WEST);

    /** The six faces, as {@code facing6} values. */
    public static final List<String> FACES = List.of(NORTH, EAST, SOUTH, WEST, UP, DOWN);

    /** The three axes. */
    public static final List<String> AXES = List.of("x", "y", "z");

    /** The two halves. */
    public static final List<String> HALVES = List.of(BOTTOM, TOP);

    /** A straight stair, and its form. */
    public static final String STRAIGHT = "straight";

    /** An inner corner on the left. */
    public static final String INNER_LEFT = "inner_left";

    /** An inner corner on the right. */
    public static final String INNER_RIGHT = "inner_right";

    /** An outer corner on the left. */
    public static final String OUTER_LEFT = "outer_left";

    /** An outer corner on the right. */
    public static final String OUTER_RIGHT = "outer_right";

    /** The five stair shapes. */
    public static final List<String> STAIR_SHAPES =
            List.of(STRAIGHT, INNER_LEFT, INNER_RIGHT, OUTER_LEFT, OUTER_RIGHT);

    /** The form of both inner corners. */
    public static final String INNER = "inner";

    /** The form of both outer corners. */
    public static final String OUTER = "outer";

    /** The state key of a door's hinge side. */
    public static final String KEY_HINGE = "hinge";

    /** The state key of whether a door is open. */
    public static final String KEY_OPEN = "open";

    /** A door's lower half, which draws the whole door. */
    public static final String LOWER = "lower";

    /** A door's upper half. */
    public static final String UPPER = "upper";

    /** A door's two halves. */
    public static final List<String> DOOR_HALVES = List.of(LOWER, UPPER);

    /** The hinge on the left of someone facing the door's way, and its form. */
    public static final String LEFT = "left";

    /** The hinge on the right, and its form. */
    public static final String RIGHT = "right";

    /** A door's hinge sides. */
    public static final List<String> HINGES = List.of(LEFT, RIGHT);

    /** Closed, the default. */
    public static final String CLOSED = "false";

    /** Open. */
    public static final String OPEN = "true";

    /** Whether a door is open. */
    public static final List<String> OPEN_VALUES = List.of(CLOSED, OPEN);

    /** The state key of what a torch is fixed to, which is also its form. */
    public static final String KEY_ATTACH = "attach";

    /** Standing on the block below, and its form. */
    public static final String FLOOR = "floor";

    /** Against the side it faces, and its form. */
    public static final String WALL = "wall";

    /** The state key of which half of a bed a cell is, which is also its form. */
    public static final String KEY_PART = "part";

    /** The half of a bed placed first, nearest whoever placed it, and its form. */
    public static final String FOOT = "foot";

    /** The half of a bed ahead of its foot, where the pillow is, and its form. */
    public static final String HEAD = "head";

    /** A bed's two halves. */
    public static final List<String> BED_PARTS = List.of(FOOT, HEAD);

    /** A fence standing alone, and its form. */
    public static final String POST = "post";

    /** A fence joined on one side, and its form. */
    public static final String END = "end";

    /** A fence joined on two sides next to each other, and its form. */
    public static final String CORNER = "corner";

    /** A fence joined on three sides, and its form. */
    public static final String TEE = "tee";

    /** A fence joined on all four sides, and its form. */
    public static final String CROSS = "cross";

    /** The forms fences need. */
    public static final Set<String> FENCE_FORMS = Set.of(POST, END, STRAIGHT, CORNER, TEE, CROSS);

    /**
     * Each fence form's sides as written, a mask of {@code 1 << side} by index in {@link #SIDES},
     * by how many sides it has: none, north, north and east, north east and south, all. Straight is
     * the one exception, {@link #FENCE_STRAIGHT}.
     */
    private static final int[] FENCE_WRITTEN = {0b0000, 0b0001, 0b0011, 0b0111, 0b1111};

    /** A straight fence's sides as written: north and south. */
    private static final int FENCE_STRAIGHT = 0b0101;

    /** A closed gate's form. */
    public static final String GATE_CLOSED = "closed";

    /** An open gate's form. */
    public static final String GATE_OPENED = "opened";

    /** The forms gates need. */
    public static final Set<String> GATE_FORMS = Set.of(GATE_CLOSED, GATE_OPENED);

    /** What a torch may be fixed to. */
    public static final List<String> ATTACHMENTS = List.of(FLOOR, WALL);

    /** The forms doors need: each hinge's lower half, and the upper half. */
    public static final Set<String> DOOR_FORMS = Set.of(LEFT, RIGHT, UPPER);

    /** The forms stairs need. */
    public static final Set<String> STAIR_FORMS = Set.of(STRAIGHT, INNER, OUTER);

    /**
     * The kind a block file names.
     *
     * @param name The name, like {@code facing} or {@code stairs}.
     * @return The kind, or empty if there is none by that name.
     */
    public static Optional<OrientKind> named(@NonNull String name) {
        for (OrientKind kind : values()) {
            if (kind.fileName().equals(name)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }

    /**
     * Its name in block files.
     *
     * @return The name, like {@code facing6}.
     */
    public String fileName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * What is wrong with a block's states and forms for this kind.
     *
     * @param states The block's states.
     * @param forms The names of the block's forms; empty for one unnamed form.
     * @return A message, or empty if they suit it.
     */
    public Optional<String> problem(@NonNull StateList states, @NonNull Set<String> forms) {
        return switch (this) {
            case NONE -> Optional.empty();
            case FACING -> needs(states, KEY_FACING, SIDES);
            case FACING6 -> needs(states, KEY_FACING, FACES);
            case AXIS -> needs(states, KEY_AXIS, AXES);
            case SLAB -> needs(states, KEY_HALF, HALVES);
            case STAIRS -> {
                final Optional<String> problem =
                        needs(states, KEY_FACING, SIDES)
                                .or(() -> needs(states, KEY_HALF, HALVES))
                                .or(() -> needs(states, KEY_SHAPE, STAIR_SHAPES));
                yield problem.isPresent() || forms.containsAll(STAIR_FORMS)
                        ? problem
                        : Optional.of("Stairs need the forms straight, inner and outer");
            }
            case DOOR -> {
                final Optional<String> problem =
                        needs(states, KEY_FACING, SIDES)
                                .or(() -> needs(states, KEY_HALF, DOOR_HALVES))
                                .or(() -> needs(states, KEY_HINGE, HINGES))
                                .or(() -> needs(states, KEY_OPEN, OPEN_VALUES));
                yield problem.isPresent() || forms.containsAll(DOOR_FORMS)
                        ? problem
                        : Optional.of("Doors need the forms left, right and upper");
            }
            case FENCE -> {
                Optional<String> problem = Optional.empty();
                for (String side : SIDES) {
                    problem = problem.or(() -> needs(states, side, OPEN_VALUES));
                }
                yield problem.isPresent() || forms.containsAll(FENCE_FORMS)
                        ? problem
                        : Optional.of(
                                "Fences need the forms post, end, straight, corner, tee and cross");
            }
            case BED -> {
                final Optional<String> problem =
                        needs(states, KEY_FACING, SIDES)
                                .or(() -> needs(states, KEY_PART, BED_PARTS));
                yield problem.isPresent() || forms.containsAll(BED_PARTS)
                        ? problem
                        : Optional.of("Beds need the forms foot and head");
            }
            case GATE -> {
                final Optional<String> problem =
                        needs(states, KEY_FACING, SIDES)
                                .or(() -> needs(states, KEY_OPEN, OPEN_VALUES));
                yield problem.isPresent() || forms.containsAll(GATE_FORMS)
                        ? problem
                        : Optional.of("Gates need the forms closed and opened");
            }
        };
    }

    /**
     * What is wrong with a key's values.
     *
     * @param states The block's states.
     * @param key The key the kind reads.
     * @param allowed The values it may take.
     * @return A message, or empty if it has the key with only allowed values.
     */
    private static Optional<String> needs(StateList states, String key, List<String> allowed) {
        final List<String> values = states.valuesOf(key);
        if (values.isEmpty()) {
            return Optional.of("Needs the state " + key);
        }
        return allowed.containsAll(values)
                ? Optional.empty()
                : Optional.of("State " + key + " may only be " + String.join(", ", allowed));
    }

    /**
     * How a state is turned.
     *
     * @param states The block's states.
     * @param state The state's number.
     * @return The orientation.
     */
    public Orientation orientation(@NonNull StateList states, int state) {
        return switch (this) {
            case NONE -> Orientation.IDENTITY;
            case FACING -> facing(states, state);
            case FACING6 -> Orientation.northTo(faceOf(states.value(state, KEY_FACING)));
            case AXIS ->
                    Orientation.upAlong(Math.max(AXES.indexOf(states.value(state, KEY_AXIS)), 0));
            case SLAB -> top(states, state) ? Orientation.upsideDown() : Orientation.IDENTITY;
            case STAIRS -> {
                final String shape = states.value(state, KEY_SHAPE);
                final boolean right = INNER_RIGHT.equals(shape) || OUTER_RIGHT.equals(shape);
                final boolean corner = !STRAIGHT.equals(shape);
                Orientation turn = Orientation.IDENTITY;
                if (top(states, state)) {
                    // Upside down about the front-back line swaps left and right, so the other
                    // hand's corner is turned over
                    if (corner && !right) {
                        turn = Orientation.aboutUp(1);
                    }
                    turn = turn.then(Orientation.upsideDown());
                } else if (right) {
                    turn = Orientation.aboutUp(1);
                }
                yield turn.then(facing(states, state));
            }
            case DOOR -> {
                final Orientation facing = facing(states, state);
                if (!OPEN.equals(states.value(state, KEY_OPEN))) {
                    yield facing;
                }
                // Swung toward the hinge side: a quarter turn clockwise for a left hinge
                final boolean left = !RIGHT.equals(states.value(state, KEY_HINGE));
                yield Orientation.aboutUp(left ? 1 : 3).then(facing);
            }
            case FENCE -> Orientation.aboutUp(fenceTurn(fenceSides(states, state)));
            case BED, GATE -> facing(states, state);
        };
    }

    /**
     * The form a state draws and collides with, for kinds that pick it.
     *
     * @param states The block's states.
     * @param state The state's number.
     * @return The form's name, or null when the kind doesn't pick one.
     */
    public String form(@NonNull StateList states, int state) {
        if (this == DOOR) {
            if (UPPER.equals(states.value(state, KEY_HALF))) {
                return UPPER;
            }
            final boolean left = !RIGHT.equals(states.value(state, KEY_HINGE));
            final boolean open = OPEN.equals(states.value(state, KEY_OPEN));
            // Open, the other hinge's panel turned toward this one's side
            return left != open ? LEFT : RIGHT;
        }
        if (this == BED) {
            return HEAD.equals(states.value(state, KEY_PART)) ? HEAD : FOOT;
        }
        if (this == GATE) {
            return OPEN.equals(states.value(state, KEY_OPEN)) ? GATE_OPENED : GATE_CLOSED;
        }
        if (this == FENCE) {
            final int sides = fenceSides(states, state);
            return switch (Integer.bitCount(sides)) {
                case 0 -> POST;
                case 1 -> END;
                case 2 -> straight(sides) ? STRAIGHT : CORNER;
                case 3 -> TEE;
                default -> CROSS;
            };
        }
        if (this != STAIRS) {
            return null;
        }
        final String shape = states.value(state, KEY_SHAPE);
        if (shape == null || STRAIGHT.equals(shape)) {
            return STRAIGHT;
        }
        return shape.startsWith(INNER) ? INNER : OUTER;
    }

    /**
     * The sides a fence is joined on.
     *
     * @param states The block's states.
     * @param state The state's number.
     * @return A mask of {@code 1 << side}, by index in {@link #SIDES}.
     */
    public static int fenceSides(@NonNull StateList states, int state) {
        int sides = 0;
        for (int side = 0; side < SIDES.size(); ++side) {
            if (OPEN.equals(states.value(state, SIDES.get(side)))) {
                sides |= 1 << side;
            }
        }
        return sides;
    }

    /**
     * Whether a fence's sides are two opposite ones.
     *
     * @param sides A mask of {@code 1 << side}.
     * @return True for north and south, or east and west.
     */
    private static boolean straight(int sides) {
        return sides == FENCE_STRAIGHT || sides == FENCE_STRAIGHT << 1;
    }

    /**
     * The quarter turns clockwise that bring a fence form, as written, to a set of sides.
     *
     * @param sides The sides it is joined on, a mask of {@code 1 << side}.
     * @return The turns, 0 to 3.
     */
    static int fenceTurn(int sides) {
        final int count = Integer.bitCount(sides);
        final int written = count == 2 && straight(sides) ? FENCE_STRAIGHT : FENCE_WRITTEN[count];
        for (int turn = 0; turn < SIDES.size(); ++turn) {
            if (turned(written, turn) == sides) {
                return turn;
            }
        }
        return 0;
    }

    /**
     * Turn a mask of sides clockwise.
     *
     * @param sides A mask of {@code 1 << side}.
     * @param turns Quarter turns clockwise.
     * @return The turned mask.
     */
    private static int turned(int sides, int turns) {
        final int all = (1 << SIDES.size()) - 1;
        return (sides << turns | sides >>> (SIDES.size() - turns)) & all;
    }

    /**
     * The quarter turns of a state's {@code facing}.
     *
     * @param states The block's states.
     * @param state The state's number.
     * @return The orientation about up.
     */
    private static Orientation facing(StateList states, int state) {
        return Orientation.aboutUp(Math.max(SIDES.indexOf(states.value(state, KEY_FACING)), 0));
    }

    /**
     * Whether a state is the top half.
     *
     * @param states The block's states.
     * @param state The state's number.
     * @return True for {@code half:"top"}.
     */
    private static boolean top(StateList states, int state) {
        return TOP.equals(states.value(state, KEY_HALF));
    }

    /**
     * The face a facing value names.
     *
     * @param facing The value, from {@link #FACES}.
     * @return The face, as in {@link Aim}.
     */
    public static int faceOf(String facing) {
        return switch (facing == null ? NORTH : facing) {
            case EAST -> Aim.EAST;
            case SOUTH -> Aim.SOUTH;
            case WEST -> Aim.WEST;
            case UP -> Aim.UP;
            case DOWN -> Aim.DOWN;
            default -> Aim.NORTH;
        };
    }

    /**
     * The side value for a face.
     *
     * @param face A face, as in {@link Aim}.
     * @return Its name, from {@link #FACES}.
     */
    public static String facingOf(int face) {
        return switch (face) {
            case Aim.EAST -> EAST;
            case Aim.SOUTH -> SOUTH;
            case Aim.WEST -> WEST;
            case Aim.UP -> UP;
            case Aim.DOWN -> DOWN;
            default -> NORTH;
        };
    }
}
