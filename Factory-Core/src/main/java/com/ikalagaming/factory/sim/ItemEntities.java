package com.ikalagaming.factory.sim;

import com.ikalagaming.ecs.ComponentType;
import com.ikalagaming.ecs.Query;
import com.ikalagaming.ecs.World;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Items lying in the world: one item and a count each, falling, sliding to a stop, resting, merging
 * with others of the same item nearby, and despawning, all in the deterministic simulation, stepped
 * once a world frame. See the Item Entities design doc.
 *
 * <p>Positions are the middle of the bottom of the item's box, in fixed point, as a player's are.
 */
public final class ItemEntities {

    /** What an item entity holds. */
    public static final ComponentType<Item> ITEM =
            ComponentType.simulated("lotomation:item", Item.class);

    /** Where an item entity is and how it moves. */
    public static final ComponentType<Body> BODY =
            ComponentType.simulated("lotomation:item_body", Body.class);

    /** When an item entity despawns and can first be picked up. */
    public static final ComponentType<Times> TIMES =
            ComponentType.simulated("lotomation:item_times", Times.class);

    /** Half the box's width and its height: the box is 0.25 m across. */
    public static final long HALF_SIZE = Fixed.ONE / 8;

    /** The box's height. */
    public static final long SIZE = 2 * HALF_SIZE;

    /** Gravity: 16 m/s^2, softer than a player's. */
    static final long GRAVITY = Fixed.perFrameSquared(16, 1);

    /** The share of its speed an item loses to the air each frame, so it tops out near 40 m/s. */
    static final long DRAG = 422;

    /**
     * The share of its sideways speed an item on the ground keeps each frame: Minecraft's 0.588 a
     * tick, per 16 ms.
     */
    static final long GROUND_KEEP = 55_293;

    /** Below this sideways speed an item on the ground stops: 0.05 m/s. */
    static final long STOP_SPEED = Fixed.perFrame(5, 100);

    /** How fast an item inside a block is pushed out: 2 m/s. */
    static final long PUSH_SPEED = Fixed.perFrame(2, 1);

    /** How near items of the same kind must be to merge: 0.75 m. */
    public static final long MERGE_DISTANCE = Fixed.ofMeters(3, 4);

    /** Merging runs every this many world frames. */
    public static final int MERGE_EVERY = 4;

    /** How long an item lies before it despawns: 5 minutes. */
    public static final long DESPAWN_FRAMES = 5 * 60 * 1000 / Frames.FRAME_MILLIS;

    /** How long before a block's drop can be picked up: 0.5 s. */
    public static final long DROP_PICKUP_FRAMES = 500 / Frames.FRAME_MILLIS;

    /** How long before an item a player threw can be picked up: 2 s. */
    public static final long THROW_PICKUP_FRAMES = 2000 / Frames.FRAME_MILLIS;

    /** How far past a player's box sideways items are picked up: 1 m. */
    public static final long PICKUP_SIDEWAYS = Fixed.ONE;

    /** How far above and below a player's box items are picked up: 0.5 m. */
    public static final long PICKUP_VERTICAL = Fixed.ONE / 2;

    /** How fast a thrown item leaves along the look: 6 m/s. */
    static final long THROW_SPEED = Fixed.perFrame(6, 1);

    /** How much faster upward a thrown item starts: 2 m/s. */
    static final long THROW_LIFT = Fixed.perFrame(2, 1);

    /** How far below the eyes a thrown item starts: 0.3 m. */
    static final long THROW_DROP = Fixed.ofMeters(3, 10);

    /** The salt for a block's drop's toss. */
    public static final long DROP_SALT = 0x64726F70L;

    /** The salt for a thrown item's toss. */
    public static final long THROW_SALT = 0x7468726FL;

    /** Every item entity. */
    private static final Query ITEMS = Query.of(ITEM, BODY, TIMES);

    /**
     * An item and how many.
     *
     * @param item The item's full name.
     * @param count How many, at least 1.
     */
    public record Item(@NonNull String item, long count) {
        /**
         * An item and how many.
         *
         * @param item The item's full name.
         * @param count How many, at least 1.
         * @throws IllegalArgumentException If the count is below 1.
         */
        public Item {
            if (count < 1) {
                throw new IllegalArgumentException("An item entity holds at least one item");
            }
        }
    }

    /**
     * Where an item is and how it moves, in fixed point.
     *
     * @param x The middle of its bottom's x.
     * @param y Its bottom.
     * @param z The middle of its bottom's z.
     * @param vx Its speed along x, per frame.
     * @param vy Its speed along y, per frame.
     * @param vz Its speed along z, per frame.
     * @param onGround Whether it is on something.
     * @param resting Whether it is on the ground and still, and so not stepped.
     */
    public record Body(
            long x, long y, long z, long vx, long vy, long vz, boolean onGround, boolean resting) {

        /**
         * Lying still at a place, not yet resting, so the first step settles it.
         *
         * @param x Its x.
         * @param y Its y.
         * @param z Its z.
         * @return The body.
         */
        public static Body at(long x, long y, long z) {
            return new Body(x, y, z, 0, 0, 0, false, false);
        }

        /**
         * The same body, woken to be stepped again.
         *
         * @return The body.
         */
        public Body woken() {
            return resting ? new Body(x, y, z, vx, vy, vz, onGround, false) : this;
        }
    }

    /**
     * When things happen to an item, in world frames.
     *
     * @param despawnFrame The world frame it despawns in.
     * @param pickupFrame The first world frame it can be picked up in.
     */
    public record Times(long despawnFrame, long pickupFrame) {}

    /** Whether the world around a place is being simulated, so items there move and age. */
    @FunctionalInterface
    public interface Simulated {
        /**
         * Whether the chunk holding a block is being simulated.
         *
         * @param x The block's x.
         * @param y The block's y.
         * @param z The block's z.
         * @return True if items there step.
         */
        boolean at(long x, long y, long z);
    }

    /** Not made. */
    private ItemEntities() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * Make an item entity, tossed a little, the same way for the same entity, frame and salt.
     *
     * @param world The world.
     * @param item What it holds.
     * @param x Where, in fixed point.
     * @param y Where, in fixed point.
     * @param z Where, in fixed point.
     * @param vx Its speed along x before the toss, per frame.
     * @param vy Its speed along y before the toss.
     * @param vz Its speed along z before the toss.
     * @param worldFrame The world frame it appears in.
     * @param pickupDelay How many world frames before it can be picked up.
     * @param salt What it is, such as {@link #DROP_SALT}.
     * @return The entity.
     */
    public static long spawn(
            @NonNull World world,
            @NonNull Item item,
            long x,
            long y,
            long z,
            long vx,
            long vy,
            long vz,
            long worldFrame,
            long pickupDelay,
            long salt) {
        final long entity = world.create();
        final long random = mix(entity, worldFrame, salt);
        // Up to 2 m/s either way sideways, and up to 1 m/s more upward
        final long spread = Fixed.perFrame(2, 1);
        final long tossX = Math.floorMod(random, 2 * spread + 1) - spread;
        final long tossZ = Math.floorMod(random >>> 21, 2 * spread + 1) - spread;
        final long tossY = Math.floorMod(random >>> 42, Fixed.perFrame(1, 1) + 1);
        world.set(ITEM, entity, item);
        world.set(
                BODY, entity, new Body(x, y, z, vx + tossX, vy + tossY, vz + tossZ, false, false));
        world.set(TIMES, entity, new Times(worldFrame + DESPAWN_FRAMES, worldFrame + pickupDelay));
        return entity;
    }

    /**
     * Step every item entity one world frame: those in simulated chunks move unless resting and
     * age; those elsewhere wait, their times pushed back a frame. Items past their despawn frame
     * are destroyed. Every {@value #MERGE_EVERY} world frames, items of the same kind near each
     * other merge.
     *
     * @param world The world.
     * @param blocks The blocks items move through.
     * @param simulated Which places are simulated.
     * @param worldFrame The world frame being run.
     * @return The entities destroyed, by despawning or merging into another.
     */
    public static List<Long> step(
            @NonNull World world,
            @NonNull BlockView blocks,
            @NonNull Simulated simulated,
            long worldFrame) {
        final List<Long> gone = new ArrayList<>();
        world.each(
                ITEMS,
                entity -> {
                    final Body body = world.get(BODY, entity);
                    final Times times = world.get(TIMES, entity);
                    if (!simulated.at(
                            Fixed.block(body.x()), Fixed.block(body.y()), Fixed.block(body.z()))) {
                        world.set(
                                TIMES,
                                entity,
                                new Times(times.despawnFrame() + 1, times.pickupFrame() + 1));
                        return;
                    }
                    if (worldFrame >= times.despawnFrame()) {
                        world.destroy(entity);
                        gone.add(entity);
                        return;
                    }
                    if (!body.resting()) {
                        world.set(BODY, entity, move(body, blocks));
                    }
                });
        if (Math.floorMod(worldFrame, MERGE_EVERY) == 0) {
            gone.addAll(merge(world));
        }
        return gone;
    }

    /**
     * Wake the items touching a block, as when it changes: any part of their boxes in it or on it.
     *
     * @param world The world.
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     */
    public static void wake(@NonNull World world, int x, int y, int z) {
        world.each(
                ITEMS,
                entity -> {
                    final Body body = world.get(BODY, entity);
                    if (body.resting()
                            && spans(body.x() - HALF_SIZE, x)
                            && spans(body.z() - HALF_SIZE, z)
                            && (spans(body.y(), y) || Fixed.block(body.y()) == y + 1)) {
                        world.set(BODY, entity, body.woken());
                    }
                });
    }

    /**
     * Whether an item's box reaches into a block along an axis.
     *
     * @param low The box's low side.
     * @param block The block's position.
     * @return True if some of the box is in it.
     */
    private static boolean spans(long low, int block) {
        return Fixed.block(low) <= block && Fixed.block(low + SIZE - 1) >= block;
    }

    /**
     * One world frame of an item's movement.
     *
     * @param before Its body after the frame before.
     * @param blocks The blocks it moves through.
     * @return Its body after this frame.
     */
    public static Body move(@NonNull Body before, @NonNull BlockView blocks) {
        final long[] min = {before.x() - HALF_SIZE, before.y(), before.z() - HALF_SIZE};
        final long[] max = {before.x() + HALF_SIZE, before.y() + SIZE, before.z() + HALF_SIZE};
        final int[] out = inside(blocks, min, max) ? wayOut(blocks, before) : null;
        if (out != null) {
            // Pushed straight out through the block, like Minecraft, ignoring what is in the way
            return new Body(
                    before.x() + out[0] * PUSH_SPEED,
                    before.y() + out[1] * PUSH_SPEED,
                    before.z() + out[2] * PUSH_SPEED,
                    0,
                    0,
                    0,
                    false,
                    false);
        }
        long vy = before.vy() - GRAVITY;
        vy -= Fixed.mul(vy, DRAG);
        long vx = before.vx() - Fixed.mul(before.vx(), DRAG);
        long vz = before.vz() - Fixed.mul(before.vz(), DRAG);
        final long dy = slide(blocks, min, max, BoxSweep.Y, vy);
        final boolean onGround = vy < 0 && dy != vy;
        if (dy != vy) {
            vy = 0;
        }
        if (slide(blocks, min, max, BoxSweep.X, vx) != vx) {
            vx = 0;
        }
        if (slide(blocks, min, max, BoxSweep.Z, vz) != vz) {
            vz = 0;
        }
        if (onGround) {
            vx = Fixed.mul(vx, GROUND_KEEP);
            vz = Fixed.mul(vz, GROUND_KEEP);
            if (Math.abs(vx) < STOP_SPEED && Math.abs(vz) < STOP_SPEED) {
                vx = 0;
                vz = 0;
            }
        }
        final boolean resting = onGround && vx == 0 && vz == 0;
        return new Body(
                min[BoxSweep.X] + HALF_SIZE,
                min[BoxSweep.Y],
                min[BoxSweep.Z] + HALF_SIZE,
                vx,
                vy,
                vz,
                onGround,
                resting);
    }

    /**
     * Whether a player can reach an item to pick it up: the item's box touches the player's grown
     * by {@link #PICKUP_SIDEWAYS} sideways and {@link #PICKUP_VERTICAL} up and down.
     *
     * @param player The player's movement.
     * @param item The item's body.
     * @return True if in reach.
     */
    public static boolean inPickupReach(@NonNull Movement player, @NonNull Body item) {
        final long side = PlayerSimulation.HALF_WIDTH + PICKUP_SIDEWAYS + HALF_SIZE;
        return Math.abs(item.x() - player.x()) < side
                && Math.abs(item.z() - player.z()) < side
                && item.y() + SIZE > player.y() - PICKUP_VERTICAL
                && item.y() < player.y() + PlayerSimulation.HEIGHT + PICKUP_VERTICAL;
    }

    /**
     * Where an item a player throws starts and how fast it goes: from just below their eyes, along
     * their look at {@link #THROW_SPEED}, a little upward.
     *
     * @param player The player's movement.
     * @return Its x, y, z, vx, vy and vz, in fixed point and per frame.
     */
    public static long[] thrown(@NonNull Movement player) {
        final long cosPitch = Angle.cos(player.pitch());
        final long dirX = Fixed.mul(cosPitch, Angle.sin(player.yaw()));
        final long dirY = -Angle.sin(player.pitch());
        final long dirZ = -Fixed.mul(cosPitch, Angle.cos(player.yaw()));
        return new long[] {
            player.x(),
            player.y() + Aim.EYE_HEIGHT - THROW_DROP,
            player.z(),
            Fixed.mul(THROW_SPEED, dirX),
            Fixed.mul(THROW_SPEED, dirY) + THROW_LIFT,
            Fixed.mul(THROW_SPEED, dirZ)
        };
    }

    /**
     * Merge items of the same kind within {@link #MERGE_DISTANCE}. Items that moved look for
     * others; the older entity takes the other's count, at the position weighted by count, and the
     * later despawn frame. Counts past {@link Long#MAX_VALUE} leave the rest where it was.
     *
     * @param world The world.
     * @return The entities merged away.
     */
    static List<Long> merge(@NonNull World world) {
        final Map<Long, List<Long>> cells = new TreeMap<>();
        final List<Long> all = new ArrayList<>();
        world.each(
                ITEMS,
                entity -> {
                    final Body body = world.get(BODY, entity);
                    cells.computeIfAbsent(
                                    cell(body.x(), body.y(), body.z()), k -> new ArrayList<>())
                            .add(entity);
                    all.add(entity);
                });
        all.sort(Long::compare);
        final List<Long> gone = new ArrayList<>();
        for (long entity : all) {
            if (!world.isAlive(entity) || !world.has(BODY, entity)) {
                continue;
            }
            final Body body = world.get(BODY, entity);
            if (body.resting()) {
                continue;
            }
            final long cx = Fixed.block(body.x());
            final long cy = Fixed.block(body.y());
            final long cz = Fixed.block(body.z());
            final List<Long> near = new ArrayList<>();
            for (long dx = -1; dx <= 1; ++dx) {
                for (long dy = -1; dy <= 1; ++dy) {
                    for (long dz = -1; dz <= 1; ++dz) {
                        final List<Long> found = cells.get(key(cx + dx, cy + dy, cz + dz));
                        if (found != null) {
                            near.addAll(found);
                        }
                    }
                }
            }
            near.sort(Long::compare);
            for (long other : near) {
                if (other == entity || !world.isAlive(entity) || !world.isAlive(other)) {
                    continue;
                }
                if (!world.has(ITEM, other) || !world.has(ITEM, entity)) {
                    continue;
                }
                final Item mine = world.get(ITEM, entity);
                final Item theirs = world.get(ITEM, other);
                if (!mine.item().equals(theirs.item())) {
                    continue;
                }
                final Body a = world.get(BODY, entity);
                final Body b = world.get(BODY, other);
                if (Fixed.length(a.x() - b.x(), a.y() - b.y(), a.z() - b.z()) > MERGE_DISTANCE) {
                    continue;
                }
                final long keep = Math.min(entity, other);
                final long lose = Math.max(entity, other);
                if (combine(world, keep, lose)) {
                    gone.add(lose);
                }
            }
        }
        return gone;
    }

    /**
     * Move one entity's items into another's.
     *
     * @param world The world.
     * @param keep The entity that stays.
     * @param lose The entity that empties into it.
     * @return True if the second was emptied and destroyed.
     */
    private static boolean combine(World world, long keep, long lose) {
        final Item kept = world.get(ITEM, keep);
        final Item lost = world.get(ITEM, lose);
        final long room = Long.MAX_VALUE - kept.count();
        if (room <= 0) {
            return false;
        }
        final long moved = Math.min(room, lost.count());
        final Body a = world.get(BODY, keep);
        final Body b = world.get(BODY, lose);
        // The share of the merged count that came over, in fixed point, from counts made small
        // enough not to overflow
        long weight = moved;
        long total = kept.count() + moved;
        while (total > (1L << 46)) {
            weight >>= 1;
            total >>= 1;
        }
        final long share = (weight << Fixed.SHIFT) / Math.max(1, total);
        world.set(ITEM, keep, new Item(kept.item(), kept.count() + moved));
        world.set(
                BODY,
                keep,
                new Body(
                        a.x() + Fixed.mul(b.x() - a.x(), share),
                        a.y() + Fixed.mul(b.y() - a.y(), share),
                        a.z() + Fixed.mul(b.z() - a.z(), share),
                        a.vx(),
                        a.vy(),
                        a.vz(),
                        false,
                        false));
        final Times ta = world.get(TIMES, keep);
        final Times tb = world.get(TIMES, lose);
        world.set(
                TIMES,
                keep,
                new Times(
                        Math.max(ta.despawnFrame(), tb.despawnFrame()),
                        Math.max(ta.pickupFrame(), tb.pickupFrame())));
        if (moved == lost.count()) {
            world.destroy(lose);
            return true;
        }
        world.set(ITEM, lose, new Item(lost.item(), lost.count() - moved));
        return false;
    }

    /**
     * Whether a box overlaps a block's shape.
     *
     * @param blocks The blocks.
     * @param min The box's low corner.
     * @param max The box's high corner.
     * @return True if it is inside something.
     */
    static boolean inside(BlockView blocks, long[] min, long[] max) {
        for (long bx = Fixed.block(min[0]); bx <= Fixed.block(max[0] - 1); ++bx) {
            for (long by = Fixed.block(min[1]); by <= Fixed.block(max[1] - 1); ++by) {
                for (long bz = Fixed.block(min[2]); bz <= Fixed.block(max[2] - 1); ++bz) {
                    final BlockShape shape = blocks.shape((int) bx, (int) by, (int) bz);
                    for (int box = 0; box < shape.boxCount(); ++box) {
                        if (overlaps(shape, box, 0, bx, min, max)
                                && overlaps(shape, box, 1, by, min, max)
                                && overlaps(shape, box, 2, bz, min, max)) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * Whether a shape's box overlaps a box along one axis.
     *
     * @param shape The shape.
     * @param box Which of its boxes.
     * @param axis The axis.
     * @param cell The shape's block coordinate on that axis.
     * @param min The other box's low corner.
     * @param max Its high corner.
     * @return True if they overlap on that axis.
     */
    private static boolean overlaps(
            BlockShape shape, int box, int axis, long cell, long[] min, long[] max) {
        final long low = (cell << Fixed.SHIFT) + shape.get(box, axis) * Fixed.GRID;
        final long high = (cell << Fixed.SHIFT) + shape.get(box, axis + 3) * Fixed.GRID;
        return low < max[axis] && high > min[axis];
    }

    /**
     * Which way an item inside a block goes to get out: toward the nearest open neighbor of the
     * cell holding its middle, up when none is open.
     *
     * @param blocks The blocks.
     * @param body The item.
     * @return A unit step on one axis.
     */
    private static int[] wayOut(BlockView blocks, Body body) {
        final long middleY = body.y() + HALF_SIZE;
        final int cx = (int) Fixed.block(body.x());
        final int cy = (int) Fixed.block(middleY);
        final int cz = (int) Fixed.block(body.z());
        final long fx = body.x() - ((long) cx << Fixed.SHIFT);
        final long fy = middleY - ((long) cy << Fixed.SHIFT);
        final long fz = body.z() - ((long) cz << Fixed.SHIFT);
        // Distances to each face: west, east, down, up, north, south
        final long[] distance = {fx, Fixed.ONE - fx, fy, Fixed.ONE - fy, fz, Fixed.ONE - fz};
        final int[][] steps = {{-1, 0, 0}, {1, 0, 0}, {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}};
        int best = -1;
        for (int face = 0; face < steps.length; ++face) {
            final int[] step = steps[face];
            if (blocks.shape(cx + step[0], cy + step[1], cz + step[2]).boxCount() != 0) {
                continue;
            }
            if (best < 0 || distance[face] < distance[best]) {
                best = face;
            }
        }
        return steps[best < 0 ? 3 : best];
    }

    /**
     * Move a box along an axis as far as the blocks let it.
     *
     * @param blocks The blocks.
     * @param min The box's low corner, moved.
     * @param max The box's high corner, moved.
     * @param axis The axis.
     * @param distance How far to try.
     * @return How far it went.
     */
    private static long slide(BlockView blocks, long[] min, long[] max, int axis, long distance) {
        final long moved = BoxSweep.move(blocks, min, max, axis, distance);
        min[axis] += moved;
        max[axis] += moved;
        return moved;
    }

    /**
     * The merge grid's cell key for a place.
     *
     * @param x The x, in fixed point.
     * @param y The y.
     * @param z The z.
     * @return The key.
     */
    private static long cell(long x, long y, long z) {
        return key(Fixed.block(x), Fixed.block(y), Fixed.block(z));
    }

    /**
     * A key for a block position.
     *
     * @param x The block x.
     * @param y The block y.
     * @param z The block z.
     * @return The key.
     */
    private static long key(long x, long y, long z) {
        return ((x & 0x1FFFFF) << 42) | ((y & 0x1FFFFF) << 21) | (z & 0x1FFFFF);
    }

    /**
     * A well mixed number from an entity, a frame and a salt.
     *
     * @param entity The entity.
     * @param frame The frame.
     * @param salt The salt.
     * @return The number.
     */
    static long mix(long entity, long frame, long salt) {
        long z = entity * 0x9E3779B97F4A7C15L + frame * 0xC2B2AE3D27D4EB4FL + salt;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
