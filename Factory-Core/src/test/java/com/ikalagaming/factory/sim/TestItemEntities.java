package com.ikalagaming.factory.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.ecs.World;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests for {@link ItemEntities}. */
class TestItemEntities {

    /** Ground below y 0, nothing above. */
    private static final BlockView GROUND = BlockView.where((x, y, z) -> y < 0);

    /** Everywhere is simulated. */
    private static final ItemEntities.Simulated EVERYWHERE = (x, y, z) -> true;

    /** An item dropped from 2 m falls, lands on the ground and comes to rest. */
    @Test
    void testFallsAndRests() {
        ItemEntities.Body body = ItemEntities.Body.at(Fixed.ONE / 2, 2 * Fixed.ONE, Fixed.ONE / 2);
        int frames = 0;
        while (!body.resting() && frames < 200) {
            body = ItemEntities.move(body, GROUND);
            ++frames;
        }
        assertTrue(body.resting());
        assertEquals(0, body.y());
        assertTrue(frames > 20 && frames < 60, "frames " + frames);
    }

    /** An item thrown along the ground slides to a stop. */
    @Test
    void testSlidesToAStop() {
        ItemEntities.Body body =
                new ItemEntities.Body(0, 0, 0, Fixed.perFrame(4, 1), 0, 0, true, false);
        for (int i = 0; i < 200 && !body.resting(); ++i) {
            body = ItemEntities.move(body, GROUND);
        }
        assertTrue(body.resting());
        assertTrue(body.x() > Fixed.ONE / 10 && body.x() < Fixed.ONE, "x " + body.x());
    }

    /** An item inside a block is pushed toward the nearest open neighbor, here up. */
    @Test
    void testPushedOut() {
        ItemEntities.Body body = ItemEntities.Body.at(Fixed.ONE / 2, -Fixed.ONE / 4, Fixed.ONE / 2);
        body = ItemEntities.move(body, GROUND);
        assertEquals(-Fixed.ONE / 4 + ItemEntities.PUSH_SPEED, body.y());
        assertEquals(Fixed.ONE / 2, body.x());
    }

    /** A change wakes the items any part of whose box is in or on the block, and no others. */
    @Test
    void testWakes() {
        final long half = Fixed.ONE / 2;
        // Mostly over block 0, with its edge over block 1
        assertTrue(woken(Fixed.ONE - ItemEntities.HALF_SIZE / 2, Fixed.ONE, 1, 0));
        assertTrue(woken(half, Fixed.ONE, 0, 0));
        assertTrue(woken(half, Fixed.ONE - ItemEntities.HALF_SIZE, 0, 1), "Its top is in it");
        assertFalse(woken(half, Fixed.ONE, 1, 0));
        // Its side is flush with the next block, which holds up none of it
        assertFalse(woken(Fixed.ONE - ItemEntities.HALF_SIZE, Fixed.ONE, 1, 0));
    }

    /**
     * Whether a resting item wakes when a block at z 0 changes.
     *
     * @param x Where the item is.
     * @param y Where the item's bottom is.
     * @param blockX The block's x.
     * @param blockY The block's y.
     * @return True if it woke.
     */
    private static boolean woken(long x, long y, int blockX, int blockY) {
        final World world = new World();
        final long item = world.create();
        world.set(ItemEntities.ITEM, item, new ItemEntities.Item("t:apple", 1));
        world.set(ItemEntities.TIMES, item, new ItemEntities.Times(1000, 0));
        world.set(
                ItemEntities.BODY,
                item,
                new ItemEntities.Body(x, y, Fixed.ONE / 2, 0, 0, 0, true, true));
        ItemEntities.wake(world, blockX, blockY, 0);
        return !world.get(ItemEntities.BODY, item).resting();
    }

    /** Items of the same kind near each other merge into the older; other kinds don't. */
    @Test
    void testMerging() {
        final World world = new World();
        final long first =
                ItemEntities.spawn(
                        world, new ItemEntities.Item("t:dirt", 3), 0, 0, 0, 0, 0, 0, 0, 0, 1);
        final long second =
                ItemEntities.spawn(
                        world,
                        new ItemEntities.Item("t:dirt", 1),
                        Fixed.ONE / 2,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        2);
        final long stone =
                ItemEntities.spawn(
                        world, new ItemEntities.Item("t:stone", 1), 0, 0, 0, 0, 0, 0, 0, 0, 3);
        final List<Long> gone = ItemEntities.merge(world);
        assertEquals(List.of(second), gone);
        assertEquals(4, world.get(ItemEntities.ITEM, first).count());
        assertTrue(world.isAlive(stone));
        assertFalse(world.isAlive(second));
        // A quarter of the way to the second
        assertEquals(Fixed.ONE / 8, world.get(ItemEntities.BODY, first).x());
    }

    /** Counts past the largest long leave the rest behind. */
    @Test
    void testMergeOverflow() {
        final World world = new World();
        final long first =
                ItemEntities.spawn(
                        world,
                        new ItemEntities.Item("t:dirt", Long.MAX_VALUE - 1),
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        1);
        final long second =
                ItemEntities.spawn(
                        world, new ItemEntities.Item("t:dirt", 5), 0, 0, 0, 0, 0, 0, 0, 0, 2);
        assertTrue(ItemEntities.merge(world).isEmpty());
        assertEquals(Long.MAX_VALUE, world.get(ItemEntities.ITEM, first).count());
        assertEquals(4, world.get(ItemEntities.ITEM, second).count());
    }

    /** Items despawn on time where simulated, and wait elsewhere. */
    @Test
    void testDespawning() {
        final World world = new World();
        final long here =
                ItemEntities.spawn(
                        world, new ItemEntities.Item("t:dirt", 1), 0, 0, 0, 0, 0, 0, 0, 0, 1);
        final long away =
                ItemEntities.spawn(
                        world,
                        new ItemEntities.Item("t:stone", 1),
                        100 * Fixed.ONE,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        0,
                        1);
        final ItemEntities.Simulated nearOrigin = (x, y, z) -> x < 50;
        final long last = ItemEntities.DESPAWN_FRAMES;
        assertTrue(ItemEntities.step(world, GROUND, nearOrigin, last - 1).isEmpty());
        assertEquals(List.of(here), ItemEntities.step(world, GROUND, nearOrigin, last));
        assertTrue(world.isAlive(away));
        assertEquals(last + 2, world.get(ItemEntities.TIMES, away).despawnFrame());
        assertTrue(ItemEntities.step(world, GROUND, EVERYWHERE, last + 1).isEmpty());
        assertEquals(List.of(away), ItemEntities.step(world, GROUND, EVERYWHERE, last + 2));
    }

    /** The same entity, frame and salt toss the same way; another salt differently. */
    @Test
    void testToss() {
        final World one = new World();
        final World two = new World();
        final ItemEntities.Item dirt = new ItemEntities.Item("t:dirt", 1);
        final long a = ItemEntities.spawn(one, dirt, 0, 0, 0, 0, 0, 0, 7, 0, 1);
        final long b = ItemEntities.spawn(two, dirt, 0, 0, 0, 0, 0, 0, 7, 0, 1);
        assertEquals(one.get(ItemEntities.BODY, a), two.get(ItemEntities.BODY, b));
        final long c = ItemEntities.spawn(two, dirt, 0, 0, 0, 0, 0, 0, 7, 0, 2);
        assertNotEquals(one.get(ItemEntities.BODY, a), two.get(ItemEntities.BODY, c));
        final ItemEntities.Body body = one.get(ItemEntities.BODY, a);
        assertTrue(Math.abs(body.vx()) <= Fixed.perFrame(2, 1));
        assertTrue(body.vy() >= 0 && body.vy() <= Fixed.perFrame(1, 1));
    }

    /** Players reach items a metre past their sides and half a metre above and below. */
    @Test
    void testPickupReach() {
        final Movement player = Movement.at(MoveMode.WALKING, 0, 0, 0);
        assertTrue(ItemEntities.inPickupReach(player, ItemEntities.Body.at(Fixed.ONE, 0, 0)));
        assertFalse(ItemEntities.inPickupReach(player, ItemEntities.Body.at(2 * Fixed.ONE, 0, 0)));
        assertTrue(ItemEntities.inPickupReach(player, ItemEntities.Body.at(0, 2 * Fixed.ONE, 0)));
        assertFalse(ItemEntities.inPickupReach(player, ItemEntities.Body.at(0, 3 * Fixed.ONE, 0)));
        assertFalse(ItemEntities.inPickupReach(player, ItemEntities.Body.at(0, -Fixed.ONE, 0)));
    }
}
