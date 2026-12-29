package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.server.TeleportRequest;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Gait;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Meters;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Supplier;

/**
 * Tests for special moves: a frog leaps across a pit and up onto a ledge, under the arc's room; a
 * glider glides off a tower to far-off ground and never back; a blinker blinks into a sealed room
 * that nothing else gets into; and a creature with a cooldown teleport plans to walk round a chasm
 * but teleports across it. Each kind of move replays through the real movement code, and searches
 * over the levels agree with plain A* for each kind.
 */
class TestSpecialMoves {

    /** The most frames a trip may take. */
    private static final int FRAMES = 4000;

    /** The most frames one move may take, replayed. */
    private static final int MOVE_FRAMES = 600;

    /** Chunks along x and z in the generated worlds. */
    private static final int SIDE = 6;

    /** Long trips per profile on generated terrain. */
    private static final int TRIPS = 30;

    /** A tiny body, frog or glider sized. */
    private static final Body TINY = Meters.body(0.4, 0.3, 0.2);

    /** A small body. */
    private static final Body SMALL = Meters.body(0.8, 0.9, 0.7);

    /** A frog: barely jumps, but leaps four blocks out and three high. */
    private static final MovementProfile FROG =
            profile("t:frog", SizeClass.TINY, 1, 0.3, 1, 2)
                    .withSpecials(new MovementProfile.Specials(4, 3, 0, 0, 0, 0, 0));

    /** The frog without its leap. */
    private static final MovementProfile TOAD = profile("t:toad", SizeClass.TINY, 1, 0.3, 1, 2);

    /** A glider: drops at most three meters, glides four across for each one and a half down. */
    private static final MovementProfile GLIDER =
            profile("t:glider", SizeClass.TINY, 2, 0.5, 2, 3)
                    .withSpecials(new MovementProfile.Specials(0, 0, 4, 1.5, 0, 0, 0));

    /** A blinker: blinks four blocks, taking 0.4 s. */
    private static final MovementProfile BLINKER =
            profile("t:blinker", SizeClass.SMALL, 1.5, 0.6, 3, 6)
                    .withSpecials(new MovementProfile.Specials(0, 0, 0, 0, 4, 0.4, 0));

    /** A small walker. */
    private static final MovementProfile WALKER =
            profile("t:walker", SizeClass.SMALL, 1.5, 0.6, 3, 6);

    /** A caster: teleports eight blocks, then not again for five seconds. */
    private static final MovementProfile CASTER =
            profile("t:caster", SizeClass.SMALL, 1.5, 0.6, 3, 6)
                    .withSpecials(new MovementProfile.Specials(0, 0, 0, 0, 8, 0.5, 5));

    /**
     * A profile that doesn't climb, fly or swim, and jumps no gaps.
     *
     * @param name The name.
     * @param size The class.
     * @param walk Its walking speed, in m/s.
     * @param jump How high it jumps, in meters.
     * @param safeDrop The highest drop that doesn't hurt, in meters.
     * @param maxDrop The highest drop it takes, in meters.
     * @return The profile.
     */
    private static MovementProfile profile(
            String name,
            SizeClass size,
            double walk,
            double jump,
            double safeDrop,
            double maxDrop) {
        return new MovementProfile(name, size, walk, walk * 1.5, jump, 0, safeDrop, maxDrop, 500);
    }

    /**
     * The frog's world: a stone floor at y 0, x 0 to 15 and z 0 to 3, with a pit three wide through
     * it at x 4 to 6, and a ledge two blocks high from x 12 on.
     *
     * @return The world.
     */
    private static Map<ChunkPos, Chunk> pond() {
        final Map<ChunkPos, Chunk> world = NavFixtures.world("flat.txt");
        NavFixtures.fill(world, 0, 15, 0, 0, 0, 3, NavFixtures.STONE);
        NavFixtures.fill(world, 4, 6, 0, 0, 0, 3, World.AIR);
        NavFixtures.fill(world, 12, 15, 1, 2, 0, 3, NavFixtures.STONE);
        return world;
    }

    /**
     * The glider's world: a stone floor at y 0, x 0 to 15 and z 0 to 3, and a tower over its west
     * end at x 0 to 1, four blocks high.
     *
     * @return The world.
     */
    private static Map<ChunkPos, Chunk> tower() {
        final Map<ChunkPos, Chunk> world = NavFixtures.world("flat.txt");
        NavFixtures.fill(world, 0, 15, 0, 0, 0, 3, NavFixtures.STONE);
        NavFixtures.fill(world, 0, 1, 1, 4, 0, 3, NavFixtures.STONE);
        return world;
    }

    /**
     * The blinker's world: a stone floor at y 0, x and z 0 to 15, with a sealed room on it, walls x
     * and z 5 to 9 three high under a roof, its inside x and z 6 to 8.
     *
     * @return The world.
     */
    private static Map<ChunkPos, Chunk> vault() {
        final Map<ChunkPos, Chunk> world = NavFixtures.world("flat.txt");
        NavFixtures.fill(world, 0, 15, 0, 0, 0, 15, NavFixtures.STONE);
        NavFixtures.fill(world, 5, 9, 1, 4, 5, 9, NavFixtures.STONE);
        NavFixtures.fill(world, 6, 8, 1, 3, 6, 8, World.AIR);
        return world;
    }

    /**
     * The caster's world: a stone floor at y 0, x 0 to 15 and z 0 to 12, with a chasm through it at
     * x 6 to 9 from z 2 on, so the way across is a bridge at z 0 and 1.
     *
     * @return The world.
     */
    private static Map<ChunkPos, Chunk> chasm() {
        final Map<ChunkPos, Chunk> world = NavFixtures.world("flat.txt");
        NavFixtures.fill(world, 0, 15, 0, 0, 0, 12, NavFixtures.STONE);
        NavFixtures.fill(world, 6, 9, 0, 0, 2, 12, World.AIR);
        return world;
    }

    /**
     * Whether some moves end at a place.
     *
     * @param moves The moves.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return True if one does.
     */
    private static boolean endsAt(List<Move> moves, int x, int y, int z) {
        return moves.stream().anyMatch(m -> m.x() == x && m.y() == y && m.z() == z);
    }

    /**
     * A frog leaps across the three-wide pit and onto the ledge two blocks up, which its jump
     * doesn't reach; it doesn't leap further than four blocks; a ceiling over the pit takes away
     * the leaps under it but not those beside; and the frog without its leap has none.
     */
    @Test
    void testLeaps() {
        final Map<ChunkPos, Chunk> world = pond();
        final NavView view = NavFixtures.view(world);
        assertTrue(
                endsAt(NavFixtures.moves(view, FROG, 3, 1, 1, Move.Kind.LEAP), 7, 1, 1),
                "over the pit");
        assertFalse(
                endsAt(NavFixtures.moves(view, FROG, 2, 1, 1, Move.Kind.LEAP), 7, 1, 1),
                "five out");
        assertTrue(
                endsAt(NavFixtures.moves(view, FROG, 11, 1, 1, Move.Kind.LEAP), 12, 3, 1),
                "the ledge");
        assertTrue(NavFixtures.moves(view, FROG, 11, 1, 1, Move.Kind.JUMP_UP).isEmpty());
        assertTrue(NavFixtures.moves(view, TOAD, 3, 1, 1, Move.Kind.LEAP).isEmpty());
        final Move over =
                NavFixtures.moves(view, FROG, 3, 1, 1, Move.Kind.LEAP).stream()
                        .filter(m -> m.x() == 7)
                        .findFirst()
                        .orElseThrow();
        assertEquals(
                new Reach(0, 0, 0, 0, 0, false, false, false, false, 4, 3 * BlockShape.CELL, 0, 0),
                Reach.of(over, 3, 1, BlockShape.CELL));
        // A ceiling a block over the floor's top, over the pit, in the middle row
        NavFixtures.set(world, 5, 3, 1, NavFixtures.STONE);
        final NavView roofed = NavFixtures.view(world);
        assertFalse(
                endsAt(NavFixtures.moves(roofed, FROG, 3, 1, 1, Move.Kind.LEAP), 7, 1, 1),
                "under it");
        assertTrue(
                endsAt(NavFixtures.moves(roofed, FROG, 3, 1, 2, Move.Kind.LEAP), 7, 1, 2),
                "beside it");
    }

    /**
     * The frog crosses the pit and climbs the ledge to its far end, leaping; without its leap it
     * finds no way.
     */
    @Test
    void testFrogGoesOver() {
        final Map<ChunkPos, Chunk> world = pond();
        final Trip trip = follow(world, FROG, TINY, NavFixtures.standing(1, 1, 1), 14, 3, 1, true);
        assertTrue(trip.path().moves().stream().anyMatch(m -> m.kind() == Move.Kind.LEAP));
        follow(world, TOAD, TINY, NavFixtures.standing(1, 1, 1), 14, 3, 1, false);
    }

    /** Every leap in the frog's world, replayed through the real movement code, lands. */
    @Test
    void testEveryLeapWorks() {
        assertEveryMoveWorks(pond(), FROG, TINY, Move.Kind.LEAP);
    }

    /**
     * Off the tower a glider has glides to the ground eight or more blocks out, where it can't drop
     * that far; a wall in the way takes those beyond it away; and nothing glides without a glide.
     */
    @Test
    void testGlides() {
        final Map<ChunkPos, Chunk> world = tower();
        final NavView view = NavFixtures.view(world);
        final List<Move> glides = NavFixtures.moves(view, GLIDER, 1, 5, 1, Move.Kind.GLIDE);
        assertFalse(glides.isEmpty());
        for (Move glide : glides) {
            assertEquals(1, glide.y(), glide.toString());
            assertTrue(glide.x() >= 8 && glide.x() <= 13, glide.toString());
        }
        assertTrue(
                NavFixtures.moves(view, GLIDER, 1, 5, 1, Move.Kind.DROP).isEmpty(),
                "four is too far");
        assertTrue(NavFixtures.moves(view, TOAD, 1, 5, 1, Move.Kind.GLIDE).isEmpty());
        NavFixtures.fill(world, 5, 5, 1, 3, 0, 3, NavFixtures.STONE);
        assertTrue(
                NavFixtures.moves(NavFixtures.view(world), GLIDER, 1, 5, 1, Move.Kind.GLIDE)
                        .isEmpty(),
                "the wall is in the way");
    }

    /** The glider glides off the tower to the far side of the ground, and finds no way back up. */
    @Test
    void testGlidesDown() {
        final Map<ChunkPos, Chunk> world = tower();
        final Trip trip =
                follow(world, GLIDER, TINY, NavFixtures.standing(0, 5, 1), 15, 1, 1, true);
        assertTrue(trip.path().moves().stream().anyMatch(m -> m.kind() == Move.Kind.GLIDE));
        follow(world, GLIDER, TINY, NavFixtures.standing(15, 1, 1), 0, 5, 1, false);
    }

    /** Every glide in the glider's world, replayed through the real movement code, lands. */
    @Test
    void testEveryGlideWorks() {
        assertEveryMoveWorks(tower(), GLIDER, TINY, Move.Kind.GLIDE);
    }

    /**
     * A blinker blinks through the vault's wall into it, and up through its roof onto it; the vault
     * is reachable for it and not for a walker; it blinks in and arrives, while the walker gives
     * up.
     */
    @Test
    void testBlinksIn() {
        final Map<ChunkPos, Chunk> world = vault();
        final NavView view = NavFixtures.view(world);
        assertTrue(
                endsAt(NavFixtures.moves(view, BLINKER, 4, 1, 7, Move.Kind.BLINK), 6, 1, 7),
                "the wall");
        assertTrue(
                endsAt(NavFixtures.moves(view, BLINKER, 7, 1, 7, Move.Kind.BLINK), 7, 5, 7),
                "the roof");
        assertFalse(
                endsAt(NavFixtures.moves(view, BLINKER, 1, 1, 7, Move.Kind.BLINK), 6, 1, 7),
                "too far");
        assertTrue(NavFixtures.moves(view, WALKER, 4, 1, 7, Move.Kind.BLINK).isEmpty());
        final Navigation navigation = TestHierarchy.navigation(world);
        final long start = NavView.pack(1, 1, 1);
        final long inside = NavView.pack(7, 1, 7);
        assertEquals(Hierarchy.Answer.YES, navigation.reachable(BLINKER, start, inside));
        assertEquals(Hierarchy.Answer.NO, navigation.reachable(WALKER, start, inside));
        final Trip trip =
                follow(world, BLINKER, SMALL, NavFixtures.standing(1, 1, 1), 7, 1, 7, true);
        assertTrue(trip.teleports() > 0);
        follow(world, WALKER, SMALL, NavFixtures.standing(1, 1, 1), 7, 1, 7, false);
    }

    /**
     * A caster plans no teleports: its path goes round the chasm by the bridge. Following it, it
     * teleports across, and gets there much sooner than the same body without a teleport.
     */
    @Test
    void testTeleportsAcross() {
        final Map<ChunkPos, Chunk> world = chasm();
        final Trip cast =
                follow(world, CASTER, SMALL, NavFixtures.standing(4, 1, 9), 11, 1, 9, true);
        final Trip walked =
                follow(world, WALKER, SMALL, NavFixtures.standing(4, 1, 9), 11, 1, 9, true);
        assertTrue(cast.teleports() > 0);
        assertTrue(
                cast.path().moves().stream().noneMatch(m -> m.kind().special()),
                "planned without teleports");
        assertTrue(cast.frames() * 2 < walked.frames(), cast.frames() + " vs " + walked.frames());
    }

    /**
     * Long trips over generated terrain for each kind of special move, searched over the levels:
     * each finds the goal exactly when plain A* does, never cheaper, and the plain paths use the
     * special moves.
     */
    @Test
    void testMatchesPlainSearch() {
        for (MovementProfile profile : List.of(FROG, GLIDER, BLINKER)) {
            final Navigation over = TestHierarchy.navigation(TestHierarchy.generated(3, SIDE));
            final List<Long> places =
                    TestHierarchy.places(over, profile.size(), TestHierarchy.middle(SIDE));
            final LevelTrips trips = new LevelTrips();
            trips.check(over, profile, new Random(7), TRIPS, places, places);
            assertTrue(trips.found() > 0, profile.name());
            assertTrue(trips.moves(Move.Kind::special) > 0, profile.name());
        }
    }

    /**
     * A block set at every distance from each face of a chunk where a frog leaps eight blocks over
     * a flat floor, at each height its arcs pass: the hierarchy built again matches a fresh one.
     */
    @Test
    void testLeapEditsMatchFreshBuilds() {
        final MovementProfile far =
                FROG.withSpecials(new MovementProfile.Specials(8, 3, 0, 0, 0, 0, 0));
        assertEditsMatchFresh(
                () -> {
                    final Map<ChunkPos, Chunk> world = NavFixtures.world("flat.txt");
                    NavFixtures.fill(world, 0, last(), 0, 0, 0, last(), NavFixtures.STONE);
                    return world;
                },
                far,
                new int[] {1, 2, 3, 4});
    }

    /**
     * A block set at every distance from each face of a chunk where a glider glides off a plateau
     * over lower ground, at each height its lines pass: the hierarchy built again matches a fresh
     * one.
     */
    @Test
    void testGlideEditsMatchFreshBuilds() {
        assertEditsMatchFresh(
                () -> {
                    final Map<ChunkPos, Chunk> world = NavFixtures.world("flat.txt");
                    NavFixtures.fill(world, 0, last(), 7, 7, 0, last(), NavFixtures.STONE);
                    NavFixtures.fill(world, 0, 2, 8, 11, 0, last(), NavFixtures.STONE);
                    return world;
                },
                GLIDER,
                new int[] {8, 9, 10, 11});
    }

    /**
     * A block set at every distance from each face of a chunk where a blinker blinks eight blocks
     * over a flat floor, on the floor and above it: the hierarchy built again matches a fresh one.
     */
    @Test
    void testBlinkEditsMatchFreshBuilds() {
        final MovementProfile far =
                BLINKER.withSpecials(new MovementProfile.Specials(0, 0, 0, 0, 8, 0.4, 0));
        assertEditsMatchFresh(
                () -> {
                    final Map<ChunkPos, Chunk> world = NavFixtures.world("flat.txt");
                    NavFixtures.fill(world, 0, last(), 0, 0, 0, last(), NavFixtures.STONE);
                    return world;
                },
                far,
                new int[] {1, 2, 5});
    }

    /**
     * The last block along a chunk.
     *
     * @return Its coordinate in the chunk at the origin.
     */
    private static int last() {
        return World.CHUNK_SIZE - 1;
    }

    /**
     * For a block set at every distance from each side face of the chunk at the origin, in its
     * middle row, at some heights: build a profile's hierarchy for a world, set the block, and
     * check the hierarchy built again matches a fresh one.
     *
     * @param worlds Makes the world afresh.
     * @param profile The profile.
     * @param heights The heights to set the block at.
     */
    private static void assertEditsMatchFresh(
            Supplier<Map<ChunkPos, Chunk>> worlds, MovementProfile profile, int[] heights) {
        final int mid = World.CHUNK_SIZE / 2;
        for (int in = 0; in < World.CHUNK_SIZE; ++in) {
            for (int y : heights) {
                for (int[] block : new int[][] {{in, y, mid}, {mid, y, in}}) {
                    TestEdits.assertStoneMatchesFresh(worlds.get(), profile, block);
                }
            }
        }
    }

    /**
     * Replay every move of a kind out of every place in a world's middle chunk through the real
     * movement code, each with the path follower from its start place, and check each lands at its
     * end place.
     *
     * @param world The world.
     * @param profile Who moves.
     * @param body Its body.
     * @param kind The kind of move.
     */
    private static void assertEveryMoveWorks(
            Map<ChunkPos, Chunk> world, MovementProfile profile, Body body, Move.Kind kind) {
        final NavView view = NavFixtures.view(world);
        final BlockView blocks = NavFixtures.blocks(world);
        final List<String> failed = new ArrayList<>();
        int count = 0;
        for (int y = 0; y < World.CHUNK_SIZE; ++y) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                for (int x = 0; x < 2 * World.CHUNK_SIZE; ++x) {
                    if (!view.fits(profile.size(), x, y, z)) {
                        continue;
                    }
                    final Move start = new Move(Move.Kind.START, x, y, z, view.feet(x, y, z), 0);
                    for (Move move : NavFixtures.moves(view, profile, x, y, z, kind)) {
                        ++count;
                        final String result = replay(blocks, view, profile, body, start, move);
                        if (result != null) {
                            failed.add(start + " -> " + move + ": " + result);
                        }
                    }
                }
            }
        }
        assertTrue(count > 0, kind.toString());
        assertTrue(
                failed.isEmpty(),
                failed.size() + " of " + count + " failed:\n" + String.join("\n", failed));
    }

    /**
     * Make one move with the real movement code.
     *
     * @param blocks The blocks.
     * @param view The nav data.
     * @param profile Who moves.
     * @param body Its body.
     * @param start Where it starts.
     * @param move The move.
     * @return Null if it ended at the move's place, else where it ended up.
     */
    private static String replay(
            BlockView blocks,
            NavView view,
            MovementProfile profile,
            Body body,
            Move start,
            Move move) {
        final PathFollower follower =
                new PathFollower(
                        new NavPath(List.of(start, move), true, move.cost(), 0),
                        profile,
                        body,
                        view);
        final Gait gait = profile.gait();
        Movement movement = NavFixtures.standingAt(start.x(), start.feet(), start.z());
        for (int frame = 0; frame < MOVE_FRAMES; ++frame) {
            final PlayerInput input = follower.input(movement);
            if (follower.status() == PathFollower.Status.ARRIVED) {
                return null;
            }
            if (follower.status() == PathFollower.Status.STUCK) {
                break;
            }
            movement = PlayerSimulation.move(movement, input, blocks, body, gait);
        }
        return String.format(
                "%s at %.2f %.2f %.2f",
                follower.status(),
                (double) movement.x() / Fixed.ONE,
                (double) movement.y() / Fixed.ONE,
                (double) movement.z() / Fixed.ONE);
    }

    /**
     * How a trip went.
     *
     * @param end Where it ended.
     * @param path The last path it followed.
     * @param frames How many frames it took.
     * @param teleports How many times it teleported.
     */
    private record Trip(Movement end, NavPath path, int frames, int teleports) {}

    /**
     * Send a body to a goal and move it until it arrives or gives up, teleporting it where it asks
     * as the world does: if its last teleport is long enough ago and its body fits there.
     *
     * @param world The world.
     * @param profile How it moves.
     * @param body Its body.
     * @param start Where it starts.
     * @param x The goal's x.
     * @param y The goal's y.
     * @param z The goal's z.
     * @param arrives Whether it should arrive, else give up.
     * @return How it went.
     */
    @SuppressWarnings("java:S107") // Who goes, from where, to where, and how it should end
    private static Trip follow(
            Map<ChunkPos, Chunk> world,
            MovementProfile profile,
            Body body,
            Movement start,
            int x,
            int y,
            int z,
            boolean arrives) {
        final Navigation navigation = TestHierarchy.navigation(world);
        final BlockView blocks = NavFixtures.blocks(world);
        final GoTo goTo = new GoTo(navigation, profile, body, x, y, z);
        final Gait gait = profile.gait();
        Movement movement = start;
        long ready = 0;
        int teleports = 0;
        int frame = 0;
        for (; frame < FRAMES; ++frame) {
            final PlayerInput input = goTo.input(frame, movement, name -> null);
            if (goTo.status() == GoTo.Status.ARRIVED || goTo.status() == GoTo.Status.GAVE_UP) {
                break;
            }
            final TeleportRequest teleport = goTo.teleport();
            if (teleport != null && frame >= ready) {
                final Movement moved =
                        PlayerSimulation.teleport(
                                movement,
                                teleport.x(),
                                teleport.y(),
                                teleport.z(),
                                blocks,
                                body,
                                gait);
                if (moved != null) {
                    movement = moved;
                    ready = frame + profile.teleportFrames();
                    ++teleports;
                }
            }
            movement = PlayerSimulation.move(movement, input, blocks, body, gait);
        }
        assertEquals(
                arrives ? GoTo.Status.ARRIVED : GoTo.Status.GAVE_UP,
                goTo.status(),
                profile.name() + " at " + movement + " on " + goTo.path());
        return new Trip(movement, goTo.path(), frame, teleports);
    }
}
