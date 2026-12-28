package com.ikalagaming.rpg.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.debug.Block.Paint;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.state.ThingId;

import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

/** Tests for where the plain drawing puts things. */
class BlockTest {

    private static final double CLOSE = 1e-6;

    @TempDir Path folder;

    private Sentences sentences;
    private GameMap map;

    @BeforeEach
    void open() {
        sentences = SmallPack.in(folder);
        map = sentences.getPacks().maps().get(SmallPack.MAP);
    }

    /** The floor is under the whole room, and walls leave the door open. */
    @Test
    void drawsTheRoom() {
        final List<Block> blocks = Block.of(sentences.getPacks(), map);
        assertEquals(48, sum(blocks, Paint.FLOOR, block -> 4 * block.half().x * block.half().z));
        // All the way around, without the door
        assertEquals(27, sum(blocks, Paint.WALL, block -> 2 * block.half().x));
    }

    private static double sum(List<Block> blocks, Paint paint, ToDoubleFunction<Block> size) {
        return blocks.stream().filter(block -> block.paint() == paint).mapToDouble(size).sum();
    }

    /** Things are where the map says, on what they stand on. */
    @Test
    void drawsThings() {
        final Map<String, Block> things = things();
        near(new Vector3d(4, 0.4, 3), things.get("table").middle());
        assertEquals(90, things.get("table").turn(), CLOSE);
        near(new Vector3d(4, 0.85, 3), things.get("mug").middle());
        assertEquals(Paint.SMALL, things.get("mug").paint());
        near(new Vector3d(8, 1, 3), things.get("front").middle());
        assertEquals(0.1, things.get("front").half().z, CLOSE, "As thick as its wall");
        assertTrue(
                things.values().stream().anyMatch(block -> block.paint() == Paint.SPEAKER),
                things::toString);
    }

    /** Something taken goes where whoever has it is. */
    @Test
    void takenThingsMove() {
        sentences.type("take the mug");
        sentences.carryOut(sentences.getExplanation().answer());
        assertTrue(things().get("mug").middle().y > 1);
    }

    private Map<String, Block> things() {
        return Block.of(sentences.getPacks(), map, sentences.getWorld()).entrySet().stream()
                .collect(Collectors.toMap(entry -> name(entry.getKey()), Map.Entry::getValue));
    }

    private static String name(ThingId id) {
        return id.id();
    }

    private static void near(Vector3d expected, Vector3d actual) {
        assertTrue(expected.distance(actual) < CLOSE, () -> expected + " but was " + actual);
    }
}
