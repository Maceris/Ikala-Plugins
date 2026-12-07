package com.ikalagaming.factory.save;

import com.ikalagaming.ecs.World;
import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.kvt.NodeType;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.ItemEntities;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Entity chunks in a world's {@code entities/} folder: {@code {version, entities:[N;...]}}, the
 * entities standing in one chunk. Item entities are the only entities saved so far. See the Save
 * File Format design doc.
 *
 * @author Ches Burks
 */
@Slf4j
public final class EntityChunks {
    /** The entity chunk format this writes. */
    public static final int FORMAT_VERSION = 1;

    /** The entity type of item entities. */
    public static final String ITEM_TYPE = "lotomation:item";

    /** Key: the format version. */
    public static final String KEY_VERSION = "version";

    /** Key: the entities. */
    public static final String KEY_ENTITIES = "entities";

    /** Key: an entity's type. */
    public static final String KEY_ID = "id";

    /** Key: an entity's UUID, two longs. */
    public static final String KEY_UUID = "uuid";

    /** Key: an entity's position in meters. */
    public static final String KEY_POS = "pos";

    /** Key: an entity's velocity in meters a second. */
    public static final String KEY_VEL = "vel";

    /** Key: an entity's yaw and pitch. */
    public static final String KEY_ROT = "rot";

    /** Key: the entity type's own data. */
    public static final String KEY_DATA = "data";

    /** Item data key: the item's full name. */
    public static final String KEY_ITEM = "item";

    /** Item data key: how many. */
    public static final String KEY_COUNT = "count";

    /** Item data key: world frames left before it despawns. */
    public static final String KEY_DESPAWN = "despawnIn";

    /** Item data key: world frames left before it can be picked up. */
    public static final String KEY_PICKUP = "pickupIn";

    /** Item data key: whether it is on something. */
    public static final String KEY_ON_GROUND = "onGround";

    /** Item data key: whether it is resting. */
    public static final String KEY_RESTING = "resting";

    /** World frames in a second, for velocities. */
    private static final double FRAMES_PER_SECOND = 1000.0 / Frames.FRAME_MILLIS;

    /** Not made. */
    private EntityChunks() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * An entity chunk.
     *
     * @param entities The entities, from {@link #item(World, long, long)}.
     * @return The chunk's node.
     */
    public static Node chunk(@NonNull List<Node> entities) {
        final Node node = new Node();
        node.add(KEY_VERSION, NodeType.INTEGER, FORMAT_VERSION);
        node.add(KEY_ENTITIES, NodeType.NODE_ARRAY, entities);
        return node;
    }

    /**
     * Save an item entity.
     *
     * @param world The simulation.
     * @param entity The item entity.
     * @param worldFrame The current world frame, which its times are kept relative to.
     * @return Its node.
     */
    public static Node item(@NonNull World world, long entity, long worldFrame) {
        final ItemEntities.Item item = world.get(ItemEntities.ITEM, entity);
        final ItemEntities.Body body = world.get(ItemEntities.BODY, entity);
        final ItemEntities.Times times = world.get(ItemEntities.TIMES, entity);
        final UUID uuid = UUID.randomUUID();
        final Node node = new Node();
        node.add(KEY_ID, NodeType.STRING, ITEM_TYPE);
        node.add(
                KEY_UUID,
                NodeType.LONG_ARRAY,
                List.of(uuid.getMostSignificantBits(), uuid.getLeastSignificantBits()));
        node.add(
                KEY_POS,
                NodeType.DOUBLE_ARRAY,
                List.of(meters(body.x()), meters(body.y()), meters(body.z())));
        node.add(
                KEY_VEL,
                NodeType.DOUBLE_ARRAY,
                List.of(
                        meters(body.vx()) * FRAMES_PER_SECOND,
                        meters(body.vy()) * FRAMES_PER_SECOND,
                        meters(body.vz()) * FRAMES_PER_SECOND));
        node.add(KEY_ROT, NodeType.FLOAT_ARRAY, List.of(0f, 0f));
        final Node data = new Node();
        data.add(KEY_ITEM, NodeType.STRING, item.item());
        data.add(KEY_COUNT, NodeType.LONG, item.count());
        data.add(KEY_DESPAWN, NodeType.LONG, Math.max(0, times.despawnFrame() - worldFrame));
        data.add(KEY_PICKUP, NodeType.LONG, Math.max(0, times.pickupFrame() - worldFrame));
        data.add(KEY_ON_GROUND, NodeType.BOOLEAN, body.onGround());
        data.add(KEY_RESTING, NodeType.BOOLEAN, body.resting());
        node.add(KEY_DATA, NodeType.NODE, data);
        return node;
    }

    /**
     * Make the entities an entity chunk holds. Entities of types not known, or broken ones, are
     * skipped with a warning.
     *
     * @param world The simulation.
     * @param chunk The chunk's node.
     * @param worldFrame The current world frame.
     * @return The entities made.
     * @throws IllegalArgumentException If the chunk's format is newer than this reads.
     */
    public static List<Long> load(@NonNull World world, @NonNull Node chunk, long worldFrame) {
        final Object version = chunk.hasChild(KEY_VERSION) ? chunk.get(KEY_VERSION) : null;
        if (!(version instanceof Number number) || number.intValue() > FORMAT_VERSION) {
            throw new IllegalArgumentException("Not an entity chunk this can read: " + version);
        }
        final List<Long> made = new ArrayList<>();
        if (!(chunk.hasChild(KEY_ENTITIES) && chunk.get(KEY_ENTITIES) instanceof List<?> list)) {
            return made;
        }
        for (Object entry : list) {
            if (!(entry instanceof Node node)) {
                continue;
            }
            final Object type = node.hasChild(KEY_ID) ? node.get(KEY_ID) : null;
            if (!ITEM_TYPE.equals(type)) {
                log.warn("Skipped a saved entity of unknown type {}", type);
                continue;
            }
            try {
                made.add(loadItem(world, node, worldFrame));
            } catch (RuntimeException e) {
                log.warn("Skipped a broken saved item entity", e);
            }
        }
        return made;
    }

    /**
     * Make a saved item entity.
     *
     * @param world The simulation.
     * @param node Its node.
     * @param worldFrame The current world frame.
     * @return The entity.
     */
    private static long loadItem(World world, Node node, long worldFrame) {
        final List<?> pos = node.get(KEY_POS);
        final List<?> vel = node.hasChild(KEY_VEL) ? node.get(KEY_VEL) : List.of(0.0, 0.0, 0.0);
        final Node data = node.get(KEY_DATA);
        final ItemEntities.Item item =
                new ItemEntities.Item(
                        data.get(KEY_ITEM), ((Number) data.get(KEY_COUNT)).longValue());
        final ItemEntities.Body body =
                new ItemEntities.Body(
                        fixed(pos.get(0)),
                        fixed(pos.get(1)),
                        fixed(pos.get(2)),
                        perFrame(vel.get(0)),
                        perFrame(vel.get(1)),
                        perFrame(vel.get(2)),
                        Boolean.TRUE.equals(data.get(KEY_ON_GROUND)),
                        Boolean.TRUE.equals(data.get(KEY_RESTING)));
        final ItemEntities.Times times =
                new ItemEntities.Times(
                        worldFrame + ((Number) data.get(KEY_DESPAWN)).longValue(),
                        worldFrame + ((Number) data.get(KEY_PICKUP)).longValue());
        final long entity = world.create();
        world.set(ItemEntities.ITEM, entity, item);
        world.set(ItemEntities.BODY, entity, body);
        world.set(ItemEntities.TIMES, entity, times);
        return entity;
    }

    /**
     * Meters a second to fixed point a frame.
     *
     * @param metersPerSecond A speed.
     * @return The nearest fixed point speed a frame.
     */
    private static long perFrame(Object metersPerSecond) {
        return Math.round(((Number) metersPerSecond).doubleValue() * Fixed.ONE / FRAMES_PER_SECOND);
    }

    /**
     * Fixed point to meters.
     *
     * @param value The value in fixed point.
     * @return Meters, exact for any position in the world.
     */
    private static double meters(long value) {
        return (double) value / Fixed.ONE;
    }

    /**
     * Meters to fixed point.
     *
     * @param meters A number of meters.
     * @return The nearest fixed point value.
     */
    private static long fixed(Object meters) {
        return Math.round(((Number) meters).doubleValue() * Fixed.ONE);
    }
}
