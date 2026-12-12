package com.ikalagaming.factory.save;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ikalagaming.ecs.World;
import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.kvt.NodeType;
import com.ikalagaming.factory.kvt.TreeBinarySerialization;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.ItemEntities;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;

/** Tests for entity chunks. */
class TestEntityChunks {

    private static Node throughBytes(Node node) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        TreeBinarySerialization.write(node, out);
        return TreeBinarySerialization.read(new ByteArrayInputStream(out.toByteArray()))
                .orElseThrow();
    }

    @Test
    void testItemRoundTrip() {
        final World before = new World();
        final long entity = before.create();
        final ItemEntities.Item item = new ItemEntities.Item("lotomation:oak_log", 12);
        final ItemEntities.Body body =
                new ItemEntities.Body(
                        Fixed.ofMeters(-123_456) + 12_345,
                        Fixed.ofMeters(70) + 1,
                        Fixed.ofMeters(3, 4),
                        -77,
                        1234,
                        3,
                        true,
                        false);
        before.set(ItemEntities.ITEM, entity, item);
        before.set(ItemEntities.BODY, entity, body);
        before.set(ItemEntities.TIMES, entity, new ItemEntities.Times(1500, 1010));

        final Node chunk =
                throughBytes(EntityChunks.chunk(List.of(EntityChunks.item(before, entity, 1000))));

        final World after = new World();
        final List<Long> made = EntityChunks.load(after, chunk, 5000);
        assertEquals(1, made.size());
        final long loaded = made.getFirst();
        assertEquals(item, after.get(ItemEntities.ITEM, loaded));
        assertEquals(body, after.get(ItemEntities.BODY, loaded));
        assertEquals(new ItemEntities.Times(5500, 5010), after.get(ItemEntities.TIMES, loaded));
    }

    @Test
    void testPastTimesClampToNow() {
        final World before = new World();
        final long entity = before.create();
        before.set(ItemEntities.ITEM, entity, new ItemEntities.Item("t:x", 1));
        before.set(ItemEntities.BODY, entity, ItemEntities.Body.at(0, 0, 0));
        before.set(ItemEntities.TIMES, entity, new ItemEntities.Times(900, 10));
        final Node chunk = EntityChunks.chunk(List.of(EntityChunks.item(before, entity, 1000)));
        final World after = new World();
        final long loaded = EntityChunks.load(after, chunk, 20).getFirst();
        assertEquals(new ItemEntities.Times(20, 20), after.get(ItemEntities.TIMES, loaded));
    }

    @Test
    void testUnknownAndBrokenEntitiesSkipped() {
        final Node unknown = new Node();
        unknown.add(EntityChunks.KEY_ID, NodeType.STRING, "somemod:dragon");
        final Node broken = new Node();
        broken.add(EntityChunks.KEY_ID, NodeType.STRING, EntityChunks.ITEM_TYPE);
        final World world = new World();
        assertEquals(
                List.of(),
                EntityChunks.load(world, EntityChunks.chunk(List.of(unknown, broken)), 0));
    }

    @Test
    void testNewerFormatRefused() {
        final Node chunk = new Node();
        chunk.add(EntityChunks.KEY_VERSION, NodeType.INTEGER, EntityChunks.FORMAT_VERSION + 1);
        assertThrows(
                IllegalArgumentException.class, () -> EntityChunks.load(new World(), chunk, 0));
    }
}
