package com.ikalagaming.factory.registry;

import com.ikalagaming.content.ContentFolders;
import com.ikalagaming.content.ContentLoader;
import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.factory.FactoryStrings;
import com.ikalagaming.factory.item.ItemDefinition;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.world.BlockDefinition;
import com.ikalagaming.factory.world.BreakRule;
import com.ikalagaming.factory.world.CreatureKind;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.OrientKind;
import com.ikalagaming.factory.world.PlaceKind;
import com.ikalagaming.factory.world.RelativeFace;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.*;

/**
 * Loads the game's definitions from content folders ({@link ContentFolders}) into registries: tags
 * and materials, which {@link ContentLoader} reads, then one KVT file per definition for blocks and
 * items. They are rules, which the server, the client and the tools all read.
 *
 * <ul>
 *   <li>{@code blocks/<id>.kvt}: {@code {material:"wood", tags:[T;"solid"], item:true,
 *       collision:"full", medium:"air"}}, every key optional; {@code item} (default true) also
 *       registers the block's item. {@code collision} is {@code full} (the default), {@code none},
 *       or boxes on the 1/16 m grid as the block faces north, such as a slab's {@code
 *       [N;{from:[I;0,0,0], to:[I;16,8,16]}]}. {@code outline} gives other boxes to aim at, as a
 *       grass tuft without collision does. {@code climb} names the face of its cell a body inside
 *       climbs by, as the block faces north: {@code front} for a ladder. {@code support} names the
 *       face that must be against a solid face of the block beyond, the same way: {@code front} for
 *       a ladder's wall. {@code medium} is {@code air} (the default), {@code fluid} or {@code
 *       thick}. A block whose states take different shapes has {@code forms}, each with its own
 *       {@code collision}, and an {@code outline} and {@code support} when they differ from the
 *       block's, as a torch on a floor stands on the block below and one on a wall hangs on it.
 *   <li>{@code items/<id>.kvt}: {@code {material:"bronze", tags:[T;...]}}.
 * </ul>
 *
 * <p>Blocks and items are namespaced, {@code lotomation:stone}, unlike tags and materials.
 *
 * <p>Load order matters, since each kind refers to the ones before it: tags, then materials, then
 * blocks (which register their items), then items. {@link #loadAll} does that.
 */
@Slf4j
public class DefinitionLoader {

    /** Logs a problem as what, which file, and the problem. */
    private static final String PROBLEM_LOG = "{} {}: {}";

    /** Starts the message for a bad collision box. */
    private static final String COLLISION_BOX = "Collision box ";

    /** The folder of block definitions. */
    public static final String BLOCKS_FOLDER = "blocks";

    /** The folder of item definitions. */
    public static final String ITEMS_FOLDER = "items";

    /** The folder movement profiles are in. */
    public static final String MOVEMENT_FOLDER = "movement";

    /** A movement profile's size class. */
    public static final String KEY_SIZE = "size";

    /** A movement profile's walking speed. */
    public static final String KEY_WALK_SPEED = "walk_speed";

    /** A movement profile's sprinting speed. */
    public static final String KEY_SPRINT_SPEED = "sprint_speed";

    /** How high a movement profile jumps. */
    public static final String KEY_JUMP_HEIGHT = "jump_height";

    /** The widest gap a movement profile jumps. */
    public static final String KEY_GAP = "gap";

    /** The highest drop that doesn't hurt. */
    public static final String KEY_SAFE_DROP = "safe_drop";

    /** The highest drop taken at all. */
    public static final String KEY_MAX_DROP = "max_drop";

    /** What a meter of hurting drop costs. */
    public static final String KEY_HURT_COST = "hurt_cost";

    /** What a movement profile climbs. */
    public static final String KEY_CLIMBING = "climbing";

    /** How fast a movement profile climbs. */
    public static final String KEY_CLIMB_SPEED = "climb_speed";

    /** How fast a movement profile flies. */
    public static final String KEY_FLY_SPEED = "fly_speed";

    /** How fast a movement profile swims. */
    public static final String KEY_SWIM_SPEED = "swim_speed";

    /** Whether a movement profile leaves fluids. */
    public static final String KEY_LEAVES_FLUID = "leaves_fluid";

    /** The longest leap a movement profile makes, in blocks. */
    public static final String KEY_LEAP = "leap";

    /** How high a movement profile's leap rises. */
    public static final String KEY_LEAP_HEIGHT = "leap_height";

    /** How fast a movement profile glides across. */
    public static final String KEY_GLIDE_SPEED = "glide_speed";

    /** How fast a movement profile sinks while gliding. */
    public static final String KEY_GLIDE_SINK = "glide_sink";

    /** How far a movement profile teleports. */
    public static final String KEY_TELEPORT = "teleport";

    /** How long a movement profile's teleport takes. */
    public static final String KEY_TELEPORT_TIME = "teleport_time";

    /** How long a movement profile waits between teleports. */
    public static final String KEY_TELEPORT_COOLDOWN = "teleport_cooldown";

    /** Whether a movement profile opens doors. */
    public static final String KEY_DOORS = "doors";

    /** What a movement profile does about harmful places. */
    public static final String KEY_HARMFUL = "harmful";

    /** What entering a harmful place costs a movement profile that avoids them. */
    public static final String KEY_HARMFUL_COST = "harmful_cost";

    /** The folder creature kinds are in. */
    public static final String CREATURES_FOLDER = "creatures";

    /** A creature kind's movement profile. */
    public static final String KEY_MOVEMENT = "movement";

    /** A creature kind's body width. */
    public static final String KEY_WIDTH = "width";

    /** A creature kind's body height. */
    public static final String KEY_HEIGHT = "height";

    /** A creature kind's eye height. */
    public static final String KEY_EYE_HEIGHT = "eye_height";

    /** The color a creature kind is drawn in. */
    public static final String KEY_COLOR = "color";

    /** The key of a block's or item's material. */
    public static final String KEY_MATERIAL = "material";

    /** The key of whether a block registers its item. */
    public static final String KEY_ITEM = "item";

    /** The key of what using an item does; within it, {@link #KEY_PLACE} names a block. */
    public static final String KEY_USE = "use";

    /** The key of what fills the open part of a block's cell. */
    public static final String KEY_MEDIUM = "medium";

    /** The key of a collision box's low corner. */
    public static final String KEY_FROM = "from";

    /** The key of a collision box's high corner. */
    public static final String KEY_TO = "to";

    /** The collision of a whole block. */
    public static final String COLLISION_FULL = "full";

    /** The collision of a block nothing stops at. */
    public static final String COLLISION_NONE = "none";

    /** The key of a block's collision. */
    public static final String KEY_COLLISION = "collision";

    /** The key of the face of a block's cell a body inside climbs by. */
    public static final String KEY_CLIMB = "climb";

    /** The climb of a block nothing climbs, and the support of a block that needs none. */
    public static final String CLIMB_NONE = "none";

    /** The key of the face of a block's cell that must be against a solid face. */
    public static final String KEY_SUPPORT = "support";

    /** The key of the boxes a block is aimed at by, when they aren't its collision. */
    public static final String KEY_OUTLINE = "outline";

    /** Milliseconds in a second, for hardness. */
    private static final double MILLIS_PER_SECOND = 1000;

    /** The key of how a block is broken. */
    public static final String KEY_BREAK = "break";

    /** The key of the action a tool needs to break a block well. */
    public static final String KEY_ACTION = "action";

    /** The key of the tier a tool needs to break a block at all. */
    public static final String KEY_TIER = "tier";

    /** The key of how many seconds a block takes to break with the right tool. */
    public static final String KEY_HARDNESS = "hardness";

    /** The key of a block's state keys and their values. */
    public static final String KEY_STATES = "states";

    /** The key of how a block's state turns it. */
    public static final String KEY_ORIENT = "orient";

    /** The key of a block's forms. */
    public static final String KEY_FORMS = "forms";

    /** The key of how placing sets a block's state. */
    public static final String KEY_PLACE = "place";

    /**
     * Load every definition from some content folders, in order.
     *
     * @param folders The content folders, in load order.
     * @param registries Where to register them.
     */
    public static void loadAll(@NonNull List<Path> folders, @NonNull Registries registries) {
        ContentLoader.loadTags(folders, registries.getTagRegistry());
        ContentLoader.loadMaterials(folders, registries.getMaterialRegistry());
        loadBlocks(folders, registries.getBlockRegistry(), registries.getItemRegistry());
        loadItems(folders, registries.getItemRegistry());
        loadMovement(folders, registries.getMovementRegistry());
        loadCreatures(folders, registries.getCreatureRegistry(), registries.getMovementRegistry());
    }

    /**
     * Load and register creature kinds, after the movement profiles they name. A bad kind is
     * skipped with a warning.
     *
     * @param folders The content folders, in load order.
     * @param creatureRegistry Where to register them.
     * @param movementRegistry The movement profiles they name.
     */
    public static void loadCreatures(
            @NonNull List<Path> folders,
            @NonNull CreatureRegistry creatureRegistry,
            @NonNull MovementRegistry movementRegistry) {
        final ContentFolders.Listing listing =
                ContentFolders.files(folders, CREATURES_FOLDER, ContentLoader.EXTENSION);
        ContentLoader.warnSkipped(listing);
        for (Map.Entry<String, Path> entry : listing.files().entrySet()) {
            final String id = entry.getKey();
            final Optional<Node> root = ContentLoader.read(entry.getValue());
            if (root.isEmpty()) {
                continue;
            }
            try {
                final Schema.Values values =
                        ContentLoader.read(root.get(), ContentSchemas.CREATURE, id);
                final String movement = values.text(KEY_MOVEMENT);
                final MovementProfile profile =
                        movementRegistry
                                .find(movement == null ? "" : movement)
                                .orElseThrow(
                                        () ->
                                                new IllegalArgumentException(
                                                        "No movement profile " + movement));
                final String color = values.text(KEY_COLOR);
                creatureRegistry.register(
                        new CreatureKind(
                                id,
                                profile,
                                Meters.body(
                                        values.number(KEY_WIDTH),
                                        values.number(KEY_HEIGHT),
                                        values.number(KEY_EYE_HEIGHT)),
                                color == null
                                        ? CreatureKind.colorFor(id)
                                        : CreatureKind.parseColor(color)));
            } catch (IllegalArgumentException e) {
                log.warn("Creature kind {} is malformed: {}", entry.getValue(), e.getMessage());
            }
        }
    }

    /**
     * Load and register movement profiles. A bad profile is skipped with a warning.
     *
     * @param folders The content folders, in load order.
     * @param movementRegistry Where to register them.
     */
    public static void loadMovement(
            @NonNull List<Path> folders, @NonNull MovementRegistry movementRegistry) {
        final ContentFolders.Listing listing =
                ContentFolders.files(folders, MOVEMENT_FOLDER, ContentLoader.EXTENSION);
        ContentLoader.warnSkipped(listing);
        for (Map.Entry<String, Path> entry : listing.files().entrySet()) {
            final String id = entry.getKey();
            final Optional<Node> root = ContentLoader.read(entry.getValue());
            if (root.isEmpty()) {
                continue;
            }
            try {
                final Schema.Values values =
                        ContentLoader.read(root.get(), ContentSchemas.MOVEMENT, id);
                final SizeClass size =
                        SizeClass.named(values.text(KEY_SIZE))
                                .orElseThrow(
                                        () ->
                                                new IllegalArgumentException(
                                                        "No size " + values.text(KEY_SIZE)));
                movementRegistry.register(
                        new MovementProfile(
                                id,
                                size,
                                values.number(KEY_WALK_SPEED),
                                values.number(KEY_SPRINT_SPEED),
                                values.number(KEY_JUMP_HEIGHT),
                                (int) values.number(KEY_GAP),
                                values.number(KEY_SAFE_DROP),
                                values.number(KEY_MAX_DROP),
                                values.number(KEY_HURT_COST),
                                MovementProfile.Climbing.named(values.text(KEY_CLIMBING))
                                        .orElseThrow(
                                                () ->
                                                        new IllegalArgumentException(
                                                                "No climbing "
                                                                        + values.text(
                                                                                KEY_CLIMBING))),
                                values.number(KEY_CLIMB_SPEED),
                                values.flag(KEY_DOORS),
                                MovementProfile.Harmful.named(values.text(KEY_HARMFUL))
                                        .orElseThrow(
                                                () ->
                                                        new IllegalArgumentException(
                                                                "No harmful choice "
                                                                        + values.text(
                                                                                KEY_HARMFUL))),
                                values.number(KEY_HARMFUL_COST),
                                values.number(KEY_FLY_SPEED),
                                values.number(KEY_SWIM_SPEED),
                                values.flag(KEY_LEAVES_FLUID),
                                new MovementProfile.Specials(
                                        (int) values.number(KEY_LEAP),
                                        values.number(KEY_LEAP_HEIGHT),
                                        values.number(KEY_GLIDE_SPEED),
                                        values.number(KEY_GLIDE_SINK),
                                        values.number(KEY_TELEPORT),
                                        values.number(KEY_TELEPORT_TIME),
                                        values.number(KEY_TELEPORT_COOLDOWN))));
            } catch (IllegalArgumentException e) {
                log.warn("Movement profile {} is malformed: {}", entry.getValue(), e.getMessage());
            }
        }
    }

    /**
     * The block IDs some content folders define, for checking world generation data against.
     *
     * @param folders The content folders, in load order.
     * @return The block IDs, or empty if the folders define none.
     */
    public static Set<String> blockIds(@NonNull List<Path> folders) {
        return new TreeSet<>(
                ContentFolders.files(folders, BLOCKS_FOLDER, ContentLoader.EXTENSION)
                        .files()
                        .keySet());
    }

    /**
     * Load and register blocks, and the items of those that have one.
     *
     * @param folders The content folders, in load order.
     * @param blockRegistry Where we are registering the blocks.
     * @param itemRegistry Where we are registering the corresponding block items.
     */
    public static void loadBlocks(
            @NonNull List<Path> folders,
            @NonNull BlockRegistry blockRegistry,
            @NonNull ItemRegistry itemRegistry) {
        final ContentFolders.Listing listing =
                ContentFolders.files(folders, BLOCKS_FOLDER, ContentLoader.EXTENSION);
        ContentLoader.warnSkipped(listing);
        for (Map.Entry<String, Path> entry : listing.files().entrySet()) {
            final String id = entry.getKey();
            final Optional<Node> root = ContentLoader.read(entry.getValue());
            if (root.isEmpty()) {
                continue;
            }
            try {
                final String modName = id.substring(0, id.indexOf(':'));
                final String name = id.substring(id.indexOf(':') + 1);
                // An unknown collision or medium only warns, and the block is full or air
                final Schema.Values values =
                        ContentLoader.read(
                                root.get(), ContentSchemas.BLOCK, id, KEY_COLLISION, KEY_MEDIUM);
                final String material = values.text(KEY_MATERIAL);
                final List<String> tags = values.texts(ContentLoader.KEY_TAGS);
                final BlockDefinition.States states = statesOf(values);
                final String defaultForm = states.form(0);
                final BlockShape shape =
                        defaultForm == null
                                ? shapeOf(values.get(KEY_COLLISION))
                                : states.forms().get(defaultForm);
                final Medium medium = Medium.named(values.text(KEY_MEDIUM)).orElse(Medium.AIR);
                final BreakRule breaking = breakRuleOf(values.get(KEY_BREAK));
                // Left out, or empty, it is aimed at by its collision
                final BlockShape outline =
                        values.get(KEY_OUTLINE) instanceof List<?> boxes && !boxes.isEmpty()
                                ? shapeOf(boxes)
                                : null;
                final int climb = facesOf(values.text(KEY_CLIMB));
                final int support = facesOf(values.text(KEY_SUPPORT));
                blockRegistry.register(
                        id,
                        new BlockDefinition(
                                modName, name, material, tags, shape, medium, breaking, states,
                                outline, climb, support));
                if (values.flag(KEY_ITEM)) {
                    itemRegistry.register(
                            id, new ItemDefinition(modName, name, material, new ArrayList<>(tags)));
                }
            } catch (IllegalArgumentException e) {
                log.warn(
                        PROBLEM_LOG,
                        FactoryStrings.format("BLOCK_INVALID_STRUCTURE"),
                        entry.getValue(),
                        e.getMessage());
            }
        }
        log.debug(FactoryStrings.format("LOADED_BLOCKS"));
    }

    /**
     * Load and register items that aren't blocks.
     *
     * @param folders The content folders, in load order.
     * @param itemRegistry Where we are registering items.
     */
    public static void loadItems(@NonNull List<Path> folders, @NonNull ItemRegistry itemRegistry) {
        final ContentFolders.Listing listing =
                ContentFolders.files(folders, ITEMS_FOLDER, ContentLoader.EXTENSION);
        ContentLoader.warnSkipped(listing);
        for (Map.Entry<String, Path> entry : listing.files().entrySet()) {
            final String id = entry.getKey();
            final Optional<Node> root = ContentLoader.read(entry.getValue());
            if (root.isEmpty()) {
                continue;
            }
            try {
                final Schema.Values values =
                        ContentLoader.read(root.get(), ContentSchemas.ITEM, id);
                itemRegistry.register(
                        id,
                        new ItemDefinition(
                                id.substring(0, id.indexOf(':')),
                                id.substring(id.indexOf(':') + 1),
                                values.text(KEY_MATERIAL),
                                values.texts(ContentLoader.KEY_TAGS),
                                new ArrayList<>(),
                                placesOf(values.get(KEY_USE))));
            } catch (IllegalArgumentException e) {
                log.warn(
                        PROBLEM_LOG,
                        FactoryStrings.format("ITEM_INVALID_STRUCTURE"),
                        entry.getValue(),
                        e.getMessage());
            }
        }
        log.debug(FactoryStrings.format("LOADED_ITEMS"));
    }

    /**
     * The block an item's use places.
     *
     * @param use The item's {@value #KEY_USE} object, or null if it has none.
     * @return The block's full name, or null if using it places nothing.
     */
    static String placesOf(Object use) {
        return use instanceof Map<?, ?> fields && fields.get(KEY_PLACE) instanceof String block
                ? block
                : null;
    }

    /**
     * How a block is broken, from its break value.
     *
     * @param rule The value as read: an object with {@value #KEY_ACTION}, {@value #KEY_TIER} and
     *     {@value #KEY_HARDNESS} in seconds, any of them left out, or null.
     * @return The rule; {@link BreakRule#DEFAULT} when there is no value.
     * @throws IllegalArgumentException If the tier or hardness is negative.
     */
    static BreakRule breakRuleOf(Object rule) {
        if (!(rule instanceof Map<?, ?> fields)) {
            return BreakRule.DEFAULT;
        }
        final String action =
                fields.get(KEY_ACTION) instanceof String text ? text : BreakRule.DEFAULT.action();
        final int tier = fields.get(KEY_TIER) instanceof Number number ? number.intValue() : 0;
        final long millis =
                fields.get(KEY_HARDNESS) instanceof Number number
                        ? Math.round(number.doubleValue() * MILLIS_PER_SECOND)
                        : BreakRule.DEFAULT.hardnessMillis();
        return new BreakRule(action, tier, millis);
    }

    /**
     * A block's states from its file's values.
     *
     * @param values The block's values.
     * @return The states; none when the file lists none.
     * @throws IllegalArgumentException If the states, orient kind and forms don't fit together.
     */
    static BlockDefinition.States statesOf(@NonNull Schema.Values values) {
        final Map<String, List<String>> keys = new LinkedHashMap<>();
        if (values.get(KEY_STATES) instanceof Map<?, ?> states) {
            for (Map.Entry<?, ?> entry : states.entrySet()) {
                if (!(entry.getValue() instanceof List<?> list)) {
                    throw new IllegalArgumentException(
                            "State " + entry.getKey() + " needs a list of values");
                }
                keys.put(
                        String.valueOf(entry.getKey()),
                        list.stream().map(String::valueOf).toList());
            }
        }
        final Map<String, BlockShape> forms = new LinkedHashMap<>();
        final Map<String, BlockShape> outlines = new LinkedHashMap<>();
        final Map<String, Integer> supports = new LinkedHashMap<>();
        if (values.get(KEY_FORMS) instanceof Map<?, ?> found) {
            for (Map.Entry<?, ?> entry : found.entrySet()) {
                final String name = String.valueOf(entry.getKey());
                final Map<?, ?> form =
                        entry.getValue() instanceof Map<?, ?> given ? given : Map.of();
                forms.put(name, shapeOf(form.get(KEY_COLLISION)));
                if (form.get(KEY_OUTLINE) instanceof List<?> boxes && !boxes.isEmpty()) {
                    outlines.put(name, shapeOf(boxes));
                }
                if (form.get(KEY_SUPPORT) instanceof String support) {
                    supports.put(name, facesOf(support));
                }
            }
        }
        final String orientName = values.text(KEY_ORIENT);
        final OrientKind orient =
                OrientKind.named(orientName == null ? OrientKind.NONE.fileName() : orientName)
                        .orElseThrow(
                                () -> new IllegalArgumentException("No orient kind " + orientName));
        final String placeName = values.text(KEY_PLACE);
        final PlaceKind place =
                PlaceKind.named(placeName == null ? PlaceKind.PLAIN.fileName() : placeName)
                        .orElseThrow(
                                () -> new IllegalArgumentException("No place kind " + placeName));
        if (keys.isEmpty() && forms.isEmpty() && orient == OrientKind.NONE) {
            return place == PlaceKind.PLAIN
                    ? BlockDefinition.States.NONE
                    : new BlockDefinition.States(StateList.NONE, orient, place);
        }
        return new BlockDefinition.States(
                StateList.of(keys), orient, forms, place, outlines, supports);
    }

    /**
     * The face mask a climb or support names.
     *
     * @param name A face's name relative to the block, like {@code front}, or {@value #CLIMB_NONE}.
     * @return The mask, {@code 1 << face}; 0 for none or a name that isn't a face.
     */
    static int facesOf(String name) {
        return RelativeFace.named(name).map(face -> 1 << face.face()).orElse(0);
    }

    /**
     * A block's shape from its collision value.
     *
     * @param collision The value as read: {@value #COLLISION_FULL} or {@value #COLLISION_NONE}, a
     *     list of boxes each with a {@value #KEY_FROM} and a {@value #KEY_TO} corner, or null when
     *     the file leaves it out or it is wrong.
     * @return The shape; full when there is no value.
     * @throws IllegalArgumentException If a box isn't whole grid steps within the block's cell.
     */
    static BlockShape shapeOf(Object collision) {
        if (collision instanceof String name) {
            return COLLISION_NONE.equals(name) ? BlockShape.EMPTY : BlockShape.FULL;
        }
        if (!(collision instanceof List<?> boxes)) {
            return BlockShape.FULL;
        }
        final int[] numbers = new int[boxes.size() * BlockShape.BOX_SIZE];
        for (int box = 0; box < boxes.size(); ++box) {
            if (!(boxes.get(box) instanceof Map<?, ?> corners)) {
                throw new IllegalArgumentException(COLLISION_BOX + box + " isn't an object");
            }
            final int at = box * BlockShape.BOX_SIZE;
            corner(corners.get(KEY_FROM), numbers, at, box);
            corner(corners.get(KEY_TO), numbers, at + BlockShape.MAX_X, box);
        }
        return BlockShape.of(numbers);
    }

    /**
     * Read one corner of a collision box as whole grid steps.
     *
     * @param corner The corner as read: three numbers.
     * @param into Where its x, y and z go.
     * @param at Where in {@code into} the x goes.
     * @param box Which box it is, for the message.
     * @throws IllegalArgumentException If it isn't three whole numbers.
     */
    private static void corner(Object corner, int[] into, int at, int box) {
        if (!(corner instanceof List<?> xyz) || xyz.size() != 3) {
            throw new IllegalArgumentException(
                    COLLISION_BOX + box + " needs " + KEY_FROM + " and " + KEY_TO + " corners");
        }
        for (int axis = 0; axis < 3; ++axis) {
            if (!(xyz.get(axis) instanceof Number number)
                    || number.doubleValue() != number.intValue()) {
                throw new IllegalArgumentException(
                        COLLISION_BOX + box + " must be in whole 1/16 m steps");
            }
            into[at + axis] = number.intValue();
        }
    }

    /** Private constructor so that this class is not instantiated. */
    private DefinitionLoader() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
