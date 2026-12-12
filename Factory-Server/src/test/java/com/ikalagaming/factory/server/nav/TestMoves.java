package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Tests for the moves the generator makes, and that the movement code can make each of them. */
class TestMoves {

    /** The most frames one move may take. */
    private static final int FRAMES = 300;

    /**
     * The moves out of a place.
     *
     * @param view The world.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return The moves.
     */
    private static List<Move> movesFrom(NavView view, int x, int y, int z) {
        final List<Move> moves = new ArrayList<>();
        new MoveGenerator(view, MovementProfile.PLAYER).moves(x, y, z, moves::add);
        return moves;
    }

    /**
     * The move to a place, if there is one.
     *
     * @param moves The moves.
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @return The move, or null.
     */
    private static Move to(List<Move> moves, int x, int y, int z) {
        for (Move move : moves) {
            if (move.x() == x && move.y() == y && move.z() == z) {
                return move;
            }
        }
        return null;
    }

    /** Each kind of move shows up where the world calls for it, and not where it doesn't. */
    @Test
    void testKinds() {
        final NavView view = NavFixtures.view(NavFixtures.world("moves.txt"));
        // Onto the platform: a jump up a whole block, and a drop back down
        assertEquals(Move.Kind.JUMP_UP, to(movesFrom(view, 6, 1, 8), 5, 2, 8).kind());
        assertEquals(Move.Kind.DROP, to(movesFrom(view, 5, 2, 8), 6, 1, 8).kind());
        // Up the stairs from the front, a walk; from the platform onto their top, a walk too
        assertEquals(Move.Kind.WALK, to(movesFrom(view, 7, 1, 2), 6, 2, 2).kind());
        // Onto a slab, a step
        assertEquals(Move.Kind.WALK, to(movesFrom(view, 7, 1, 4), 8, 1, 4).kind());
        // Across pits one and two wide
        assertEquals(Move.Kind.GAP, to(movesFrom(view, 9, 1, 7), 11, 1, 7).kind());
        assertEquals(Move.Kind.GAP, to(movesFrom(view, 9, 1, 11), 12, 1, 11).kind());
        // Off the tower onto the platform, three blocks down
        assertEquals(Move.Kind.DROP, to(movesFrom(view, 2, 5, 13), 3, 2, 13).kind());
        // Nothing walks or jumps up the tower's side, three blocks high
        assertNull(to(movesFrom(view, 3, 2, 13), 2, 5, 13));
        // Diagonals don't cut the platform's corner
        assertNull(to(movesFrom(view, 6, 1, 1), 5, 2, 0));
    }

    /** Stairs are walked up from the front, but not from behind, where they are a block high. */
    @Test
    void testStairsFromBehind() {
        final Map<ChunkPos, Chunk> world = NavFixtures.world("flat.txt");
        NavFixtures.set(world, 2, 1, 2, NavFixtures.stairs("north"));
        final NavView view = NavFixtures.view(world);
        // The front faces south: walked up from there
        assertEquals(Move.Kind.WALK, to(movesFrom(view, 2, 1, 3), 2, 2, 2).kind());
        // From behind, to the north, it takes a jump
        assertEquals(Move.Kind.JUMP_UP, to(movesFrom(view, 2, 1, 1), 2, 2, 2).kind());
    }

    /** A gap one longer than the profile jumps isn't a move. */
    @Test
    void testGapTooWide() {
        final Map<ChunkPos, Chunk> world = NavFixtures.world("moves.txt");
        // Widen the second pit to three
        for (int z = 10; z <= 12; ++z) {
            NavFixtures.set(world, 12, 0, z, World.AIR);
        }
        final NavView view = NavFixtures.view(world);
        for (Move move : movesFrom(view, 9, 1, 11)) {
            assertFalse(move.x() > 10, move.toString());
        }
    }

    /**
     * Every move the generator makes in the moves world, replayed through the real movement code
     * from its start place by the path follower, ends at its end place.
     */
    @Test
    void testEveryMoveWorks() {
        final Map<ChunkPos, Chunk> world = NavFixtures.world("moves.txt");
        final NavView view = NavFixtures.view(world);
        final BlockView blocks = new ChunkBlockView(world::get, NavFixtures.BLOCKS.shapes());
        final Map<Move.Kind, Integer> counts = new EnumMap<>(Move.Kind.class);
        final List<String> failed = new ArrayList<>();
        for (int y = 0; y < World.CHUNK_SIZE; ++y) {
            for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                    if (!view.fits(MovementProfile.PLAYER.size(), x, y, z)) {
                        continue;
                    }
                    final Move start = new Move(Move.Kind.START, x, y, z, view.feet(x, y, z), 0);
                    for (Move move : movesFrom(view, x, y, z)) {
                        counts.merge(move.kind(), 1, Integer::sum);
                        final String result = replay(blocks, start, move);
                        if (result != null) {
                            failed.add(start + " -> " + move + ": " + result);
                        }
                    }
                }
            }
        }
        for (Move.Kind kind : List.of(Move.Kind.WALK, Move.Kind.JUMP_UP, Move.Kind.GAP)) {
            assertTrue(counts.getOrDefault(kind, 0) > 0, kind.toString());
        }
        assertTrue(counts.getOrDefault(Move.Kind.DROP, 0) > 0);
        assertTrue(
                failed.isEmpty(),
                failed.size() + " of " + counts + " failed:\n" + String.join("\n", failed));
    }

    /** The replay fails a move the body can't make: a jump up the tower, three blocks high. */
    @Test
    void testReplayCatchesBadMoves() {
        final Map<ChunkPos, Chunk> world = NavFixtures.world("moves.txt");
        final NavView view = NavFixtures.view(world);
        final BlockView blocks = new ChunkBlockView(world::get, NavFixtures.BLOCKS.shapes());
        final Move start = new Move(Move.Kind.START, 3, 2, 13, view.feet(3, 2, 13), 0);
        final Move tooHigh = new Move(Move.Kind.JUMP_UP, 2, 5, 13, view.feet(2, 5, 13), 1);
        assertNotNull(replay(blocks, start, tooHigh));
    }

    /**
     * Make one move with the real movement code.
     *
     * @param blocks The blocks.
     * @param start Where it starts.
     * @param move The move.
     * @return Null if it ended at the move's place, else where it ended up.
     */
    static String replay(BlockView blocks, Move start, Move move) {
        final PathFollower follower =
                new PathFollower(
                        new NavPath(List.of(start, move), true, move.cost(), 0),
                        MovementProfile.PLAYER);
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
        for (int frame = 0; frame < FRAMES; ++frame) {
            final PlayerInput input = follower.input(movement);
            if (follower.status() == PathFollower.Status.ARRIVED) {
                return null;
            }
            if (follower.status() == PathFollower.Status.STUCK) {
                break;
            }
            movement = PlayerSimulation.step(movement, input, blocks, GameMode.SURVIVAL);
        }
        return String.format(
                "%s at %.2f %.2f %.2f",
                follower.status(),
                (double) movement.x() / Fixed.ONE,
                (double) movement.y() / Fixed.ONE,
                (double) movement.z() / Fixed.ONE);
    }
}
