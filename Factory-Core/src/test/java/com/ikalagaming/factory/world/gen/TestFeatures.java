package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.data.Diagnostic;
import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Tests for placed features: single blocks on floors. */
class TestFeatures {

    /** The mod with features. */
    private static final String FEATURES = "features";

    /** The fewest desert floors that measure a share. */
    private static final int MIN_FLOORS = 100;

    /** The tuft block. */
    private static final String TUFT = "test:tuft";

    /** The flower block. */
    private static final String FLOWER = "test:flower";

    /** How far around the origin to look for chunks with ground, in chunks. */
    private static final int SEARCH = 3;

    /**
     * A chunk near the origin that holds some ground.
     *
     * @param pos Where it is.
     * @param plain The chunk before features.
     * @param featured The chunk with features.
     */
    private record Ground(ChunkPos pos, Chunk plain, Chunk featured) {}

    /**
     * The fixture plus a mod with features: tufts on every grass floor in plains, and flowers or
     * tufts on 30% of sand floors in deserts.
     */
    private static WorldGenerator generator;

    /** The chunks near the origin that hold some ground: more than one kind of block. */
    private static List<Ground> grounds;

    /** Generate the chunks near the origin once, for every test that looks at them. */
    @BeforeAll
    static void scan() {
        generator = StructureFixtures.generator(FEATURES);
        grounds = new ArrayList<>();
        for (int cx = -SEARCH; cx <= SEARCH; ++cx) {
            for (int cz = -SEARCH; cz <= SEARCH; ++cz) {
                for (int cy = -2; cy <= 2; ++cy) {
                    final ChunkPos pos = new ChunkPos(cx, cy, cz);
                    final Chunk plain = generator.generate(pos, Stage.BLOCK_RULES);
                    if (plain.paletteBlocks().size() > 1) {
                        grounds.add(
                                new Ground(pos, plain, generator.generate(pos, Stage.FEATURES)));
                    }
                }
            }
        }
    }

    /** Placed features load, sorted by priority, and reach the world type. */
    @Test
    void testCompiles() {
        final List<PlacedFeature> features = generator.getWorldType().features();
        assertEquals(
                List.of("feat:tufts", "feat:flowers"),
                features.stream().map(PlacedFeature::id).toList());
        assertEquals(Set.of("test:plains"), features.getFirst().biomes());
    }

    /**
     * With a chance of 1, every open floor on grass in plains holds a tuft and nothing else does,
     * including floors on a chunk's bottom row, whose grass is in the chunk below.
     */
    @Test
    void testEveryGrassFloor() {
        int tufts = 0;
        int bottomRow = 0;
        for (Ground ground : grounds) {
            final ChunkPos pos = ground.pos();
            final Chunk plain = ground.plain();
            final Chunk featured = ground.featured();
            final Chunk below =
                    generator.generate(
                            new ChunkPos(pos.x(), pos.y() - 1, pos.z()), Stage.BLOCK_RULES);
            for (int y = 0; y < World.CHUNK_SIZE; ++y) {
                for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                    for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                        final String before = plain.getBlock(x, y, z).getName();
                        final String after = featured.getBlock(x, y, z).getName();
                        final String under =
                                (y > 0
                                                ? plain.getBlock(x, y - 1, z)
                                                : below.getBlock(x, World.CHUNK_SIZE - 1, z))
                                        .getName();
                        final boolean wanted =
                                World.AIR_NAME.equals(before)
                                        && "test:grass".equals(under)
                                        && "test:plains".equals(plain.getBiome(x, y, z));
                        if (wanted) {
                            assertEquals(TUFT, after, "at " + pos + " " + x + "," + y + "," + z);
                            ++tufts;
                            if (y == 0) {
                                ++bottomRow;
                            }
                        } else if (!FLOWER.equals(after) && !TUFT.equals(after)) {
                            assertEquals(
                                    before,
                                    after,
                                    "changed at " + pos + " " + x + "," + y + "," + z);
                        }
                    }
                }
            }
        }
        assertTrue(tufts > 0, "no grass floors near the origin to test");
        assertTrue(bottomRow > 0, "no grass floors on a chunk's bottom row to test");
    }

    /** A chance below 1 places about that share, and the same each time. */
    @Test
    void testChanceAndDeterminism() {
        final WorldGenerator again = StructureFixtures.generator(FEATURES);
        int floors = 0;
        int placed = 0;
        for (Ground ground : grounds) {
            final ChunkPos pos = ground.pos();
            final Chunk plain = ground.plain();
            final Chunk featured = ground.featured();
            assertEquals(featured.contentHash(), again.generate(pos).contentHash());
            for (int y = 1; y < World.CHUNK_SIZE; ++y) {
                for (int z = 0; z < World.CHUNK_SIZE; ++z) {
                    for (int x = 0; x < World.CHUNK_SIZE; ++x) {
                        if (World.AIR_NAME.equals(plain.getBlock(x, y, z).getName())
                                && "test:sand".equals(plain.getBlock(x, y - 1, z).getName())
                                && "test:desert".equals(plain.getBiome(x, y, z))) {
                            ++floors;
                            final String after = featured.getBlock(x, y, z).getName();
                            if (FLOWER.equals(after) || TUFT.equals(after)) {
                                ++placed;
                            }
                        }
                    }
                }
            }
        }
        assertTrue(floors >= MIN_FLOORS, "Only " + floors + " desert floors to measure a share");
        final double share = placed / (double) floors;
        assertTrue(share > 0.2 && share < 0.4, "placed " + placed + " of " + floors);
    }

    /** Tags pick biomes, and features for biomes a world type doesn't have are left out. */
    @Test
    void testTagsAndWorldType() {
        final WorldgenCompiler compiler =
                new WorldgenFixtures.Text()
                        .add(Kind.BIOME, "t:meadow", "{climate:{}, tags:[T;\"t:green\"]}")
                        .add(Kind.BIOME, "t:moor", "{climate:{}, tags:[T;\"t:green\"]}")
                        .add(Kind.BIOME, "t:rock", "{climate:{}}")
                        .add(
                                Kind.PLACED_FEATURE,
                                "t:green",
                                "{feature:{type:\"block\", blocks:[N;{block:\"t:tuft\"}]},"
                                        + " biomes:\"#t:green\","
                                        + " placement:[N;{type:\"each_floor\", chance:0.5}]}")
                        .add(
                                Kind.PLACED_FEATURE,
                                "t:rocky",
                                "{feature:{type:\"block\", blocks:[N;{block:\"t:pebble\"}]},"
                                        + " biomes:[T;\"t:rock\"],"
                                        + " placement:[N;{type:\"each_floor\", chance:0.5}]}")
                        .add(
                                Kind.WORLD_TYPE,
                                "t:world",
                                "{density:-1.0, default_block:\"t:stone\", parameters:[T;],"
                                        + " biomes:[T;\"t:meadow\"], fallback_biome:\"t:meadow\"}")
                        .compileAll();
        assertFalse(compiler.hasErrors(), () -> compiler.getDiagnostics().toString());
        assertEquals(
                Set.of("t:meadow", "t:moor"),
                compiler.placedFeature("t:green", null).orElseThrow().biomes());
        assertEquals(
                List.of("t:green"),
                compiler.worldType("t:world", null).orElseThrow().features().stream()
                        .map(PlacedFeature::id)
                        .toList());
    }

    /** Unknown layers, and placements a layer needs but lacks, are errors. */
    @Test
    void testPlacementErrors() {
        final WorldgenCompiler compiler =
                new WorldgenFixtures.Text()
                        .add(Kind.BIOME, "t:meadow", "{climate:{}}")
                        .add(
                                Kind.PLACED_FEATURE,
                                "t:huge",
                                "{feature:{type:\"block\", blocks:[N;{block:\"t:log\"}]},"
                                        + " biomes:[T;\"t:meadow\"], layer:\"huge\","
                                        + " placement:[N;{type:\"each_floor\", chance:0.5}]}")
                        .add(
                                Kind.PLACED_FEATURE,
                                "t:nocells",
                                "{feature:{type:\"block\", blocks:[N;{block:\"t:log\"}]},"
                                        + " biomes:[T;\"t:meadow\"], layer:\"large\","
                                        + " placement:[N;{type:\"each_floor\", chance:0.5}]}")
                        .add(
                                Kind.PLACED_FEATURE,
                                "t:nofloor",
                                "{feature:{type:\"block\", blocks:[N;{block:\"t:log\"}]},"
                                        + " biomes:[T;\"t:meadow\"],"
                                        + " placement:[N;{type:\"scatter\", count:3}]}")
                        .compileAll();
        final List<String> codes =
                compiler.getDiagnostics().stream().map(Diagnostic::code).toList();
        assertTrue(codes.contains("WORLDGEN_LAYER_NOT_BUILT"), codes::toString);
        assertTrue(codes.contains("WORLDGEN_NEEDS_CELLS"), codes::toString);
        assertTrue(codes.contains("WORLDGEN_NEEDS_EACH_FLOOR"), codes::toString);
        assertTrue(codes.contains("WORLDGEN_UNKNOWN_TYPE"), codes::toString);
    }
}
