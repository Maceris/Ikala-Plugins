package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkBlockView;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/** Tests for pulling paths straight. */
@Slf4j
class TestSmoother {

    /** The profile searched with. */
    private static final MovementProfile PLAYER = MovementProfile.PLAYER;

    /** Chunks along x and z in the generated world. */
    private static final int SIDE = 4;

    /** The most frames a smoothed path may take to walk, per move, beyond a base. */
    private static final int FRAMES_PER_BLOCK = 30;

    /**
     * Walk a path with the real movement code.
     *
     * @param blocks The blocks.
     * @param path The path.
     * @return The follower's status at the end.
     */
    private static PathFollower.Status walk(BlockView blocks, NavPath path) {
        final Move start = path.moves().getFirst();
        final PathFollower follower = new PathFollower(path, PLAYER);
        Movement movement =
                new Movement(
                        MoveMode.WALKING,
                        Fixed.ONE * start.x() + Fixed.ONE / 2,
                        (long) start.feet() * Fixed.ONE / BlockShape.CELL,
                        Fixed.ONE * start.z() + Fixed.ONE / 2,
                        0,
                        0,
                        0,
                        0,
                        0,
                        true);
        final Move last = path.moves().getLast();
        final int frames =
                300
                        + FRAMES_PER_BLOCK
                                * (Math.abs(last.x() - start.x()) + Math.abs(last.z() - start.z()));
        for (int frame = 0; frame < frames; ++frame) {
            final var input = follower.input(movement);
            if (follower.status() != PathFollower.Status.FOLLOWING) {
                break;
            }
            movement = PlayerSimulation.step(movement, input, blocks, GameMode.SURVIVAL);
        }
        return follower.status();
    }

    /** On an open floor, a path across at an odd angle becomes one straight walk. */
    @Test
    void testOpenFloor() {
        final Map<ChunkPos, Chunk> world = new HashMap<>();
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
        final NavView view = NavFixtures.view(world);
        final NavPath path =
                PathSearch.search(
                        view, PLAYER, NavView.pack(1, 1, 2), NavView.pack(13, 1, 7), 10_000);
        assertTrue(path.moves().size() > 10);
        final NavPath smooth = PathSmoother.smooth(view, PLAYER, path);
        assertEquals(2, smooth.moves().size());
        assertTrue(smooth.cost() < path.cost());
        assertEquals(path.moves().getLast().place(), smooth.moves().getLast().place());
        assertTrue(smooth.reached());
        assertEquals(
                PathFollower.Status.ARRIVED,
                walk(new ChunkBlockView(world::get, NavFixtures.BLOCKS.shapes()), smooth));
    }

    /** Every class at least a block wide is smoothed; tiny isn't. */
    @Test
    void testWhichClasses() {
        for (SizeClass size : SizeClass.values()) {
            assertEquals(size != SizeClass.TINY, PathSmoother.smooths(size), size.name());
        }
    }

    /**
     * Wide bodies' smoothed paths cost no more, keep their ends and every move that isn't a walk,
     * and the body's box, all along each straight walk, overlaps no block.
     */
    @Test
    void testWideBodies() {
        final Map<ChunkPos, Chunk> world = TestHierarchy.generated(6, SIDE);
        final Navigation navigation = TestHierarchy.navigation(world);
        final NavView view = navigation.view();
        final List<ChunkPos> chunks = TestHierarchy.middle(SIDE);
        for (SizeClass size : List.of(SizeClass.LARGE, SizeClass.HUGE, SizeClass.GARGANTUAN)) {
            final MovementProfile profile =
                    new MovementProfile(
                            "t:" + size.name().toLowerCase(Locale.ROOT),
                            size,
                            PLAYER.walkSpeed(),
                            PLAYER.sprintSpeed(),
                            PLAYER.jumpHeight(),
                            PLAYER.gap(),
                            PLAYER.safeDrop(),
                            PLAYER.maxDrop(),
                            PLAYER.hurtCost());
            final List<Long> places = places(view, size, chunks);
            final Random random = new Random(size.ordinal());
            int smoothed = 0;
            for (int i = 0; i < 40 && !places.isEmpty(); ++i) {
                final long start = places.get(random.nextInt(places.size()));
                final long goal = places.get(random.nextInt(places.size()));
                final NavPath path =
                        PathSearch.search(view, profile, start, goal, PathSearch.DEFAULT_LIMIT);
                if (!path.reached() || path.isEmpty()) {
                    continue;
                }
                final NavPath smooth = PathSmoother.smooth(view, profile, path);
                assertTrue(smooth.cost() <= path.cost());
                assertEquals(path.moves().getLast().place(), smooth.moves().getLast().place());
                assertEquals(
                        path.moves().stream().filter(m -> m.kind() != Move.Kind.WALK).count(),
                        smooth.moves().stream().filter(m -> m.kind() != Move.Kind.WALK).count());
                for (int m = 1; m < smooth.moves().size(); ++m) {
                    final Move from = smooth.moves().get(m - 1);
                    final Move to = smooth.moves().get(m);
                    if (to.kind() == Move.Kind.WALK) {
                        assertTrue(
                                sweptClear(view, size, from, to), size + ": " + from + " to " + to);
                    }
                }
                if (smooth.moves().size() < path.moves().size()) {
                    ++smoothed;
                }
            }
            // The biggest bodies find few open stretches among the pillars
            assertTrue(smoothed > 0, size + ": none smoothed");
        }
    }

    /**
     * Every place a class fits in some chunks.
     *
     * @param view The world.
     * @param size The class.
     * @param chunks The chunks.
     * @return The packed places.
     */
    private static List<Long> places(NavView view, SizeClass size, List<ChunkPos> chunks) {
        final List<Long> places = new java.util.ArrayList<>();
        for (ChunkPos pos : chunks) {
            for (int i = 0; i < World.CHUNK_SIZE * World.CHUNK_SIZE * World.CHUNK_SIZE; ++i) {
                final int x = (int) pos.blockX() + ChunkGroups.indexX(i);
                final int y = (int) pos.blockY() + ChunkGroups.indexY(i);
                final int z = (int) pos.blockZ() + ChunkGroups.indexZ(i);
                if (view.fits(size, x, y, z)) {
                    places.add(NavView.pack(x, y, z));
                }
            }
        }
        return places;
    }

    /**
     * Whether a body's box, sampled every 1/16 block along a straight walk on one floor, overlaps
     * no block: checked against the blocks themselves, not places.
     *
     * @param view The world.
     * @param size The body's class.
     * @param from Where the walk starts.
     * @param to Where it ends.
     * @return True if nothing is in the way.
     */
    private static boolean sweptClear(NavView view, SizeClass size, Move from, Move to) {
        final int feet = from.feet();
        if (to.feet() != feet) {
            return false;
        }
        final int steps =
                BlockShape.CELL
                        * Math.max(Math.abs(to.x() - from.x()), Math.abs(to.z() - from.z()));
        for (int i = 0; i <= steps; ++i) {
            final double t = steps == 0 ? 0 : (double) i / steps;
            final double gx = (from.x() + (to.x() - from.x()) * t) * BlockShape.CELL;
            final double gz = (from.z() + (to.z() - from.z()) * t) * BlockShape.CELL;
            // Round the box outward to whole grid steps
            final int minX = (int) Math.floor(gx + size.low());
            final int maxX = (int) Math.ceil(gx + size.high());
            final int minZ = (int) Math.floor(gz + size.low());
            final int maxZ = (int) Math.ceil(gz + size.high());
            final int top = feet + size.height();
            for (int cy = Math.floorDiv(feet, BlockShape.CELL);
                    cy <= Math.floorDiv(top - 1, BlockShape.CELL);
                    ++cy) {
                for (int cz = Math.floorDiv(minZ, BlockShape.CELL);
                        cz <= Math.floorDiv(maxZ - 1, BlockShape.CELL);
                        ++cz) {
                    for (int cx = Math.floorDiv(minX, BlockShape.CELL);
                            cx <= Math.floorDiv(maxX - 1, BlockShape.CELL);
                            ++cx) {
                        final NavCell cell = view.cell(cx, cy, cz);
                        if (cell.kind() == BlockShape.Kind.FULL
                                || cell.kind() == BlockShape.Kind.SHAPED
                                        && NavBuilder.overlaps(
                                                cell.shape(),
                                                cx * BlockShape.CELL,
                                                cy * BlockShape.CELL,
                                                cz * BlockShape.CELL,
                                                minX,
                                                feet,
                                                minZ,
                                                maxX,
                                                top,
                                                maxZ)) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    /**
     * Over seeded rough ground, smoothed paths cost no more, keep their ends and every move that
     * isn't a walk, and the real movement code walks them to the end.
     */
    @Test
    void testRoughGround() {
        final Map<ChunkPos, Chunk> world = TestHierarchy.generated(5, SIDE);
        final Navigation navigation = TestHierarchy.navigation(world);
        final NavView view = navigation.view();
        final BlockView blocks = new ChunkBlockView(world::get, NavFixtures.BLOCKS.shapes());
        final List<Long> places = TestHierarchy.places(navigation, TestHierarchy.middle(SIDE));
        final Random random = new Random(9);
        double saved = 0;
        int walked = 0;
        for (int i = 0; i < 80; ++i) {
            final long start = places.get(random.nextInt(places.size()));
            final long goal = places.get(random.nextInt(places.size()));
            final NavPath path =
                    PathSearch.search(view, PLAYER, start, goal, PathSearch.DEFAULT_LIMIT);
            if (!path.reached() || path.isEmpty()) {
                continue;
            }
            final NavPath smooth = PathSmoother.smooth(view, PLAYER, path);
            assertTrue(smooth.cost() <= path.cost());
            assertEquals(path.moves().getLast().place(), smooth.moves().getLast().place());
            assertEquals(
                    path.moves().stream().filter(m -> m.kind() != Move.Kind.WALK).count(),
                    smooth.moves().stream().filter(m -> m.kind() != Move.Kind.WALK).count());
            assertEquals(
                    PathFollower.Status.ARRIVED, walk(blocks, smooth), i + ": " + smooth.moves());
            saved += 1 - (double) smooth.cost() / path.cost();
            ++walked;
        }
        assertTrue(walked > 20, String.valueOf(walked));
        log.debug(
                String.format(
                        Locale.ROOT, "smoothing saved %.1f%% on average", 100 * saved / walked));
    }
}
