package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.data.WorldgenData;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Tests for the {@code settlements} world option. */
class TestSettlements {

    /** The set that says it is a settlement. */
    private static final String POSTS = "rds:posts";

    /** The set that doesn't. */
    private static final String SMALLS = "rds:smalls";

    /**
     * The fixture's world with roads, at a level of settlement.
     *
     * @param level The level.
     * @return The world type.
     */
    private static WorldType world(Settlements level) {
        final WorldgenCompiler compiler =
                new WorldgenCompiler(
                        WorldgenData.load(
                                List.of(WorldgenFixtures.folder(), TestStructures.mod("roads"))),
                        WorldgenFixtures.SEED,
                        null,
                        level);
        final WorldType type = compiler.worldType(WorldgenFixtures.WORLD, null).orElseThrow();
        assertFalse(compiler.hasErrors(), () -> compiler.getDiagnostics().toString());
        return type;
    }

    /**
     * A world's posts.
     *
     * @param type The world type.
     * @return The set.
     */
    private static StructureSet posts(WorldType type) {
        return type.structureSets().stream()
                .filter(set -> POSTS.equals(set.id()))
                .findFirst()
                .orElseThrow();
    }

    /**
     * A world's roads between posts.
     *
     * @param type The world type.
     * @return The kind.
     */
    private static RoadKind road(WorldType type) {
        return type.roads().stream()
                .filter(road -> "rds:road".equals(road.id()))
                .findFirst()
                .orElseThrow();
    }

    /** None leaves out settlements and the roads that join them, and nothing else. */
    @Test
    void testNone() {
        final WorldType type = world(Settlements.NONE);
        assertEquals(
                List.of(SMALLS), type.structureSets().stream().map(StructureSet::id).toList());
        assertTrue(type.roads().isEmpty());
    }

    /** Normal is the way the data is written. */
    @Test
    void testNormal() {
        final StructureSet posts = posts(world(Settlements.NORMAL));
        assertEquals(512, posts.spacing());
        assertEquals(128, posts.separation());
        assertEquals(1, posts.chance());
        assertEquals(1200, road(world(Settlements.NORMAL)).maxLength());
    }

    /** A level changes what it names and keeps the rest. */
    @Test
    void testLevelsChangeWhatTheyName() {
        final WorldType sparse = world(Settlements.SPARSE);
        assertEquals(1024, posts(sparse).spacing());
        assertEquals(256, posts(sparse).separation());
        assertEquals(1, posts(sparse).chance());
        assertEquals(2400, road(sparse).maxLength());
        assertEquals(400, road(sparse).stops().minSpacing());
        assertEquals(700, road(sparse).stops().maxSpacing());

        final WorldType dense = world(Settlements.DENSE);
        assertEquals(512, posts(dense).spacing());
        assertEquals(300, posts(dense).separation());
        assertEquals(0.5, posts(dense).chance());
        assertEquals(900, road(dense).maxLength());
        assertEquals(150, road(dense).stops().minSpacing());
    }

    /** A mistake in a level the world doesn't have is still found. */
    @Test
    void testBadLevelIsFoundInEveryWorld() {
        final WorldgenCompiler compiler =
                new WorldgenFixtures.Text()
                        .add(
                                Kind.TEMPLATE,
                                "test:hut",
                                "{palette:[N;{key:\"x\", block:\"test:log\"}],"
                                        + " layers:[N;{rows:[T;\"x\"]}]}")
                        .add(
                                Kind.STRUCTURE,
                                "test:hut",
                                "{type:\"template\", template:\"test:hut\"}")
                        .add(Kind.BIOME, "test:plains", "{}")
                        .add(
                                Kind.STRUCTURE_SET,
                                "test:huts",
                                "{structures:[N;{id:\"test:hut\"}], spacing:100,"
                                        + " biomes:\"test:plains\","
                                        + " settlements:{sparse:{spacing:50, separation:60}}}")
                        .compileAll();
        assertTrue(
                compiler.getDiagnostics().stream()
                        .anyMatch(d -> "WORLDGEN_BAD_STRUCTURE_SET".equals(d.code())),
                () -> compiler.getDiagnostics().toString());
    }
}
