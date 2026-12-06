package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkBlockView;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tests for paths in a world that changes under them: stamps on what an edit changed, checking and
 * mending paths, the crowd's penalties, and a bot walking while walls go up.
 */
class TestRepair {

    /** The profile walked with. */
    private static final MovementProfile PLAYER = MovementProfile.PLAYER;

    /** The most frames a walk may take. */
    private static final int FRAMES = 4000;

    /** The row the walks go along. */
    private static final int ROW = 8;

    /** Where the walks start along x. */
    private static final int FROM = 1;

    /** Where they end along x. */
    private static final int TO = 14;

    /** Where walls go up along x. */
    private static final int WALL = 9;

    /** The chunk at the origin and its neighbors, with a stone floor at y 0 in the origin chunk. */
    private final Map<ChunkPos, Chunk> world = new HashMap<>();

    /** Navigation over it, its builds and searches run at once on this thread. */
    private final Navigation navigation;

    /** The blocks, for movement: the same chunks, changed in place. */
    private final BlockView blocks;

    /** Make the world and load it. */
    TestRepair() {
        for (int dy = -1; dy <= 1; ++dy) {
            for (int dz = -1; dz <= 1; ++dz) {
                for (int dx = -1; dx <= 1; ++dx) {
                    world.put(new ChunkPos(dx, dy, dz), NavFixtures.air());
                }
            }
        }
        for (int z = 0; z < World.CHUNK_SIZE; ++z) {
            for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                NavFixtures.set(world, x, 0, z, NavFixtures.STONE);
            }
        }
        navigation = new Navigation(NavFixtures.BLOCKS, Runnable::run, Runnable::run);
        world.forEach((pos, chunk) -> navigation.chunkLoaded(pos, chunk.copy()));
        blocks = new ChunkBlockView(world::get, NavFixtures.BLOCKS.shapes());
        // The class's groups exist before any edit, as they would once anything searched
        navigation.hierarchy(PLAYER);
    }

    /**
     * Put stone in a wall across the row, two high, and tell navigation, as a frame's edits.
     *
     * @param minZ The wall's first z.
     * @param maxZ Its last z, included.
     */
    private void wall(int minZ, int maxZ) {
        final List<int[]> cells = new ArrayList<>();
        for (int z = minZ; z <= maxZ; ++z) {
            for (int y = 1; y <= 2; ++y) {
                NavFixtures.set(world, WALL, y, z, NavFixtures.STONE);
                cells.add(new int[] {WALL, y, z});
            }
        }
        final Map<ChunkPos, Chunk> copies = new HashMap<>();
        copies.put(new ChunkPos(0, 0, 0), world.get(new ChunkPos(0, 0, 0)).copy());
        navigation.blocksChanged(copies, cells);
    }

    /**
     * A body standing in the middle of a place on the floor.
     *
     * @param x The place's x.
     * @param z The place's z.
     * @return Its movement.
     */
    private Movement standingAt(int x, int z) {
        final int feet = navigation.view().feet(x, 1, z);
        return new Movement(
                MoveMode.WALKING,
                Fixed.ONE * x + Fixed.ONE / 2,
                (long) feet * Fixed.ONE / BlockShape.CELL,
                Fixed.ONE * z + Fixed.ONE / 2,
                0,
                0,
                0,
                0,
                0,
                true);
    }

    /**
     * The path along the row, found now.
     *
     * @return The path.
     */
    private NavPath rowPath() {
        final Movement start = standingAt(FROM, ROW);
        return navigation.search(
                PLAYER, start.x(), start.y(), start.z(), TO, 1, ROW, PathSearch.DEFAULT_LIMIT);
    }

    /** An edit on a path's way stamps it as changed; one far off doesn't. */
    @Test
    void testStamps() {
        final NavPath path = rowPath();
        assertTrue(path.reached());
        final long version = navigation.version();
        assertFalse(navigation.changedAhead(version, path.moves(), 1));
        // Far enough from the row that no move along it could change
        final List<int[]> far = List.of(new int[] {TO, 1, 0});
        NavFixtures.set(world, TO, 1, 0, NavFixtures.STONE);
        navigation.blocksChanged(
                Map.of(new ChunkPos(0, 0, 0), world.get(new ChunkPos(0, 0, 0)).copy()), far);
        assertTrue(navigation.version() > version);
        assertFalse(navigation.changedAhead(version, path.moves(), 1));
        wall(ROW, ROW);
        assertTrue(navigation.changedAhead(version, path.moves(), 1));
        // Seen since: nothing new
        assertFalse(navigation.changedAhead(navigation.version(), path.moves(), 1));
    }

    /** A wall across the path breaks a move, and mending goes around it back to the path. */
    @Test
    void testMends() {
        final NavPath path = rowPath();
        assertEquals(-1, PathRepair.firstBroken(navigation.view(), PLAYER, path.moves(), 1));
        wall(ROW - 3, ROW + 3);
        final int broken = PathRepair.firstBroken(navigation.view(), PLAYER, path.moves(), 1);
        assertTrue(broken > 0);
        final long at = path.moves().getFirst().place();
        final NavPath mended =
                PathRepair.mend(
                        navigation.view(), PLAYER, at, path, broken, PathSearch.Penalty.NONE);
        assertTrue(mended.reached());
        assertEquals(path.moves().getLast().place(), mended.moves().getLast().place());
        assertEquals(-1, PathRepair.firstBroken(navigation.view(), PLAYER, mended.moves(), 1));
        assertTrue(mended.moves().stream().noneMatch(move -> inWall(move, ROW - 3, ROW + 3)));
    }

    /**
     * Whether a move ends in a wall's cells.
     *
     * @param move The move.
     * @param minZ The wall's first z.
     * @param maxZ Its last z.
     * @return True if it does.
     */
    private static boolean inWall(Move move, int minZ, int maxZ) {
        return move.x() == WALL && move.z() >= minZ && move.z() <= maxZ;
    }

    /** A wall from side to side can't be mended around. */
    @Test
    void testNoMendAcross() {
        final NavPath path = rowPath();
        wall(0, World.CHUNK_SIZE - 1);
        final int broken = PathRepair.firstBroken(navigation.view(), PLAYER, path.moves(), 1);
        final NavPath mended =
                PathRepair.mend(
                        navigation.view(),
                        PLAYER,
                        path.moves().getFirst().place(),
                        path,
                        broken,
                        PathSearch.Penalty.NONE);
        assertTrue(mended.isEmpty());
    }

    /** Places another creature claimed are steered around; the claimer's own aren't. */
    @Test
    void testCrowd() {
        final Crowd crowd = navigation.crowd();
        final int other = Crowd.newOwner();
        final int me = Crowd.newOwner();
        final List<Long> claimed = new ArrayList<>();
        for (int x = 5; x <= 10; ++x) {
            claimed.add(NavView.pack(x, 1, ROW));
        }
        crowd.claim(
                other, claimed.stream().mapToLong(Long::longValue).toArray(), System.nanoTime());
        final Movement start = standingAt(FROM, ROW);
        final long[] goal = {NavView.pack(TO, 1, ROW)};
        final NavPath mine =
                navigation.search(
                        PLAYER,
                        start.x(),
                        start.y(),
                        start.z(),
                        goal,
                        PathSearch.DEFAULT_LIMIT,
                        crowd.penaltyFor(me));
        assertTrue(mine.reached());
        assertTrue(mine.moves().stream().noneMatch(move -> claimed.contains(move.place())));
        final NavPath theirs =
                navigation.search(
                        PLAYER,
                        start.x(),
                        start.y(),
                        start.z(),
                        goal,
                        PathSearch.DEFAULT_LIMIT,
                        crowd.penaltyFor(other));
        assertTrue(theirs.cost() <= mine.cost());
        crowd.clear(other);
        assertEquals(0, crowd.owner(claimed.getFirst(), System.nanoTime()));
    }

    /**
     * Run a bot to the end of the row, putting up a wall once it is a few blocks along.
     *
     * @param goTo The bot.
     * @param minZ The wall's first z.
     * @param maxZ Its last z.
     * @return The body's furthest x.
     */
    private double walkWithWall(GoTo goTo, int minZ, int maxZ) {
        Movement movement = standingAt(FROM, ROW);
        boolean built = false;
        double furthest = 0;
        for (int frame = 0; frame < FRAMES; ++frame) {
            final PlayerInput input = goTo.input(frame, movement, name -> null);
            if (goTo.status() == GoTo.Status.ARRIVED || goTo.status() == GoTo.Status.GAVE_UP) {
                break;
            }
            movement = PlayerSimulation.step(movement, input, blocks, GameMode.SURVIVAL);
            final double x = (double) movement.x() / Fixed.ONE;
            furthest = Math.max(furthest, x);
            if (!built && x > FROM + 3) {
                wall(minZ, maxZ);
                built = true;
            }
        }
        assertTrue(built);
        return furthest;
    }

    /** A wall put up across a bot's way mid-walk: it mends its path, walks around and arrives. */
    @Test
    void testBotWalksAround() {
        final GoTo goTo = new GoTo(navigation, PLAYER, TO, 1, ROW);
        walkWithWall(goTo, ROW - 4, ROW + 4);
        assertEquals(GoTo.Status.ARRIVED, goTo.status());
        assertTrue(goTo.mends() > 0);
        assertTrue(goTo.path().moves().stream().noneMatch(move -> inWall(move, ROW - 4, ROW + 4)));
    }

    /** A wall from side to side: the bot can't mend or find a way, and gives up short of it. */
    @Test
    void testBotBlocked() {
        final GoTo goTo = new GoTo(navigation, PLAYER, TO, 1, ROW);
        final double furthest = walkWithWall(goTo, 0, World.CHUNK_SIZE - 1);
        assertEquals(GoTo.Status.GAVE_UP, goTo.status());
        assertTrue(furthest < WALL, String.valueOf(furthest));
    }
}
