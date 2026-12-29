package com.ikalagaming.factory.server.nav;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.SizeClass;
import com.ikalagaming.factory.world.World;

import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

/** Tests for edits in a running world: what an edit rebuilds equals a fresh build. */
@Slf4j
class TestEdits {

    /** Chunks along x and z in the generated world. */
    private static final int SIDE = TestHierarchy.SIDE;

    /** How many frames of edits a run makes. */
    private static final int FRAMES = 60;

    /** The most blocks a frame changes. */
    private static final int MOST_PER_FRAME = 3;

    /** The lowest y edits reach, under the generated floor. */
    private static final int LOW = 17;

    /** How many blocks tall the band edits fall in is: up to the top of the nav chunks. */
    private static final int BAND = 14;

    /** The lowest y of the floating blocks scattered for drops, over the generated floor. */
    private static final int LEDGES = 23;

    /** How many blocks tall the band of floating blocks is. */
    private static final int LEDGE_BAND = 8;

    /** How likely a cell in that band is to hold a floating block. */
    private static final double LEDGE_CHANCE = 0.04;

    /** How long to wait for another thread. */
    private static final Duration WAIT = Duration.ofSeconds(30);

    /**
     * A profile of a size class with the player's numbers.
     *
     * @param size The class.
     * @return The profile.
     */
    private static MovementProfile sized(SizeClass size) {
        final MovementProfile player = MovementProfile.PLAYER;
        if (size == player.size()) {
            return player;
        }
        return new MovementProfile(
                "t:" + size.name().toLowerCase(Locale.ROOT),
                size,
                player.walkSpeed(),
                player.sprintSpeed(),
                player.jumpHeight(),
                player.gap(),
                player.safeDrop(),
                player.maxDrop(),
                player.hurtCost(),
                player.climbing(),
                player.climbSpeed());
    }

    /**
     * After every frame of a seeded random run of edits, each class's groups and the boxes over
     * them equal a fresh build of the same world.
     */
    @Test
    void testEditsMatchFreshBuilds() {
        runEdits(
                List.of(
                        sized(SizeClass.MEDIUM),
                        sized(SizeClass.LARGE),
                        sized(SizeClass.GARGANTUAN)));
    }

    /**
     * The same for a small class whose profile climbs any wall, so wall climbs up to {@link
     * MoveGenerator#WALL_BLOCKS} high are links that edits up the wall must reach.
     */
    @Test
    void testClimberEditsMatchFreshBuilds() {
        final MovementProfile small = sized(SizeClass.SMALL);
        runEdits(
                List.of(
                        new MovementProfile(
                                "t:climber",
                                SizeClass.SMALL,
                                small.walkSpeed(),
                                small.sprintSpeed(),
                                small.jumpHeight(),
                                small.gap(),
                                small.safeDrop(),
                                small.maxDrop(),
                                small.hurtCost(),
                                MovementProfile.Climbing.ANY,
                                small.climbSpeed())));
    }

    /**
     * The same for a small class whose profile flies, so air leaves and the flights, take-offs and
     * landings between them are built again as edits change the air.
     */
    @Test
    void testFlierEditsMatchFreshBuilds() {
        final MovementProfile small = sized(SizeClass.SMALL);
        runEdits(
                List.of(
                        new MovementProfile(
                                "t:flier",
                                SizeClass.SMALL,
                                small.walkSpeed(),
                                small.sprintSpeed(),
                                small.jumpHeight(),
                                small.gap(),
                                small.safeDrop(),
                                small.maxDrop(),
                                small.hurtCost(),
                                small.climbing(),
                                small.climbSpeed(),
                                small.opensDoors(),
                                small.harmful(),
                                small.harmfulCost(),
                                6)));
    }

    /**
     * The same for a small class whose profile swims, in a world with lakes, so water leaves and
     * the swims between them are built again as edits in and around the lakes change them.
     */
    @Test
    void testSwimmerEditsMatchFreshBuilds() {
        final MovementProfile small = sized(SizeClass.SMALL);
        runEdits(
                List.of(
                        new MovementProfile(
                                "t:swimmer",
                                SizeClass.SMALL,
                                small.walkSpeed(),
                                small.sprintSpeed(),
                                small.jumpHeight(),
                                small.gap(),
                                small.safeDrop(),
                                small.maxDrop(),
                                small.hurtCost(),
                                small.climbing(),
                                small.climbSpeed(),
                                small.opensDoors(),
                                small.harmful(),
                                small.harmfulCost(),
                                0,
                                2,
                                true)),
                TestSwimmers.flooded(11, SIDE));
    }

    /**
     * Groups being built again while an edit marks more of them stay marked: the build began before
     * the edit was done, so it isn't kept.
     */
    @Test
    void testBuildDuringEditIsNotKept() throws InterruptedException {
        final Map<ChunkPos, Chunk> world = TestHierarchy.generated(11, SIDE);
        final Navigation navigation = TestHierarchy.navigation(world);
        final Hierarchy hierarchy = navigation.hierarchy(sized(SizeClass.SMALL));
        final ChunkPos pos = TestHierarchy.middle(SIDE).getFirst();
        assertTrue(hierarchy.groups(pos).isPresent());
        final int x = (int) pos.blockX();
        final int y = (int) pos.blockY();
        final int z = (int) pos.blockZ();
        final int last = World.CHUNK_SIZE - 1;
        hierarchy.edited(List.of(new int[] {x, y, z}));
        final int before = hierarchy.partialBuilds();

        final Thread builder = new Thread(() -> hierarchy.groups(pos), "Test builder");
        builder.setDaemon(true);
        hierarchy.edited(
                List.of(new int[] {x + last, y + last, z + last}),
                box -> {
                    if (builder.getState() == Thread.State.NEW) {
                        builder.start();
                        awaitWaiting(builder);
                    }
                });
        builder.join(WAIT.toMillis());
        assertFalse(builder.isAlive(), "The build never finished");
        assertEquals(before + 1, hierarchy.partialBuilds());
        assertTrue(hierarchy.groups(pos).isPresent());
        assertEquals(before + 2, hierarchy.partialBuilds(), "The second edit was forgotten");
    }

    /**
     * Wait until a thread building groups waits to keep what it built.
     *
     * @param builder The thread.
     */
    private static void awaitWaiting(Thread builder) {
        final long deadline = System.nanoTime() + WAIT.toNanos();
        while (builder.getState() != Thread.State.WAITING) {
            assertTrue(builder.isAlive(), "The build didn't wait for the edit");
            assertTrue(System.nanoTime() < deadline, "The build never got to keeping its groups");
            Thread.onSpinWait();
        }
    }

    /**
     * Run seeded random edits and check each profile's hierarchy against fresh builds after every
     * frame.
     *
     * @param profiles The profiles, one per size class.
     */
    private static void runEdits(List<MovementProfile> profiles) {
        runEdits(profiles, TestHierarchy.generated(11, SIDE));
    }

    /**
     * Run seeded random edits on a world and check each profile's hierarchy against fresh builds
     * after every frame.
     *
     * @param profiles The profiles, one per size class.
     * @param world The world, edited in place.
     */
    private static void runEdits(List<MovementProfile> profiles, Map<ChunkPos, Chunk> world) {
        final Random random = new Random(5);
        final int span = (SIDE - 2) * World.CHUNK_SIZE;
        // Ledges to drop from, high enough for long drops
        for (int y = LEDGES; y < LEDGES + LEDGE_BAND; ++y) {
            for (int z = World.CHUNK_SIZE; z < World.CHUNK_SIZE + span; ++z) {
                for (int x = World.CHUNK_SIZE; x < World.CHUNK_SIZE + span; ++x) {
                    if (random.nextDouble() < LEDGE_CHANCE) {
                        NavFixtures.set(world, x, y, z, NavFixtures.STONE);
                    }
                }
            }
        }
        final Navigation navigation = TestHierarchy.navigation(world);
        final List<ChunkPos> middle = TestHierarchy.middle(SIDE);
        final List<Hierarchy> hierarchies = new ArrayList<>();
        for (MovementProfile profile : profiles) {
            final Hierarchy hierarchy = navigation.hierarchy(profile);
            hierarchies.add(hierarchy);
            // Built before the edits, so they are rebuilt in part
            build(hierarchy, middle);
        }
        for (int frame = 0; frame < FRAMES; ++frame) {
            final Map<ChunkPos, Chunk> changed = new HashMap<>();
            final List<int[]> cells = new ArrayList<>();
            final int count = 1 + random.nextInt(MOST_PER_FRAME);
            for (int i = 0; i < count; ++i) {
                final int x = World.CHUNK_SIZE + random.nextInt(span);
                final int y = LOW + random.nextInt(BAND);
                final int z = World.CHUNK_SIZE + random.nextInt(span);
                final Block block = NavFixtures.ALL.get(random.nextInt(NavFixtures.ALL.size()));
                final ChunkPos pos = ChunkPos.containing(x, y, z);
                final Chunk chunk = changed.computeIfAbsent(pos, key -> world.get(key).copy());
                chunk.setBlock(
                        Math.floorMod(x, World.CHUNK_SIZE),
                        Math.floorMod(y, World.CHUNK_SIZE),
                        Math.floorMod(z, World.CHUNK_SIZE),
                        block);
                cells.add(new int[] {x, y, z});
            }
            world.putAll(changed);
            final Map<ChunkPos, Chunk> copies = new HashMap<>();
            changed.forEach((pos, chunk) -> copies.put(pos, chunk.copy()));
            navigation.blocksChanged(copies, cells);
            for (Hierarchy hierarchy : hierarchies) {
                assertMatchesFresh(navigation, hierarchy, middle, "frame " + frame);
            }
        }
        for (Hierarchy hierarchy : hierarchies) {
            log.debug(
                    "{}: {} chunks built again in part",
                    hierarchy.size(),
                    hierarchy.partialBuilds());
            assertTrue(hierarchy.partialBuilds() > FRAMES / 2, hierarchy.size().toString());
        }
    }

    /**
     * Build a hierarchy's groups for some chunks and every upper box over them.
     *
     * @param hierarchy The hierarchy.
     * @param chunks The chunks.
     */
    private static void build(Hierarchy hierarchy, List<ChunkPos> chunks) {
        for (ChunkPos pos : chunks) {
            assertTrue(hierarchy.groups(pos).isPresent());
            for (int level = GroupRef.CHUNK_LEVEL + 1; level <= hierarchy.top(); ++level) {
                final int shift = level - GroupRef.CHUNK_LEVEL;
                hierarchy.upper(level, pos.x() >> shift, pos.y() >> shift, pos.z() >> shift);
            }
        }
    }

    /**
     * Set a block of stone in a world after a profile's hierarchy over it was built, and check the
     * hierarchy built again matches a fresh one.
     *
     * @param world The world.
     * @param profile The profile.
     * @param block Where the block goes, as x, y and z.
     */
    static void assertStoneMatchesFresh(
            Map<ChunkPos, Chunk> world, MovementProfile profile, int[] block) {
        final Navigation navigation = TestHierarchy.navigation(world);
        final Hierarchy hierarchy = navigation.hierarchy(profile);
        final List<ChunkPos> chunks = List.copyOf(world.keySet());
        chunks.forEach(hierarchy::groups);
        for (int level = GroupRef.CHUNK_LEVEL + 1; level <= hierarchy.top(); ++level) {
            hierarchy.upper(level, 0, 0, 0);
        }
        NavFixtures.edit(navigation, world, NavFixtures.STONE, block);
        assertMatchesFresh(navigation, hierarchy, chunks, "stone at " + Arrays.toString(block));
    }

    /**
     * Cells some way in from each face of the middle chunk of the layer over the origin's.
     *
     * @param in How far in.
     * @return The six cells, as x, y and z.
     */
    static int[][] inFromFaces(int in) {
        final int mid = World.CHUNK_SIZE / 2;
        final int last = World.CHUNK_SIZE - 1;
        final int low = World.CHUNK_SIZE;
        return new int[][] {
            {in, low + mid, mid},
            {last - in, low + mid, mid},
            {mid, low + in, mid},
            {mid, low + last - in, mid},
            {mid, low + mid, in},
            {mid, low + mid, last - in}
        };
    }

    /**
     * Check a hierarchy against one built fresh from the same nav chunks.
     *
     * @param navigation The navigation.
     * @param hierarchy The hierarchy, rebuilt after edits.
     * @param chunks The chunks to compare.
     * @param when What was edited, for messages.
     */
    static void assertMatchesFresh(
            Navigation navigation, Hierarchy hierarchy, List<ChunkPos> chunks, String when) {
        final Hierarchy fresh =
                new Hierarchy(
                        hierarchy.size(),
                        hierarchy.reach(),
                        hierarchy.common(),
                        hierarchy.top(),
                        pos -> navigation.chunk(pos).orElse(null),
                        box -> true);
        final String where = hierarchy.size() + " after " + when;
        for (ChunkPos pos : chunks) {
            final Optional<ChunkGroups> edited = hierarchy.groups(pos);
            final Optional<ChunkGroups> built = fresh.groups(pos);
            assertEquals(built.isPresent(), edited.isPresent(), where);
            if (built.isPresent() && edited.isPresent()) {
                assertTrue(edited.get().sameAs(built.get()), pos + " groups, " + where);
            }
            for (int level = GroupRef.CHUNK_LEVEL + 1; level <= hierarchy.top(); ++level) {
                final int shift = level - GroupRef.CHUNK_LEVEL;
                final int x = pos.x() >> shift;
                final int y = pos.y() >> shift;
                final int z = pos.z() >> shift;
                final UpperBox mine = hierarchy.upper(level, x, y, z);
                final UpperBox theirs = fresh.upper(level, x, y, z);
                final String box = "level " + level + " box over " + pos + ", " + where;
                assertEquals(theirs.groupOf(), mine.groupOf(), box);
                assertEquals(theirs.links(), mine.links(), box);
                assertArrayEquals(theirs.representatives(), mine.representatives(), box);
            }
        }
    }
}
