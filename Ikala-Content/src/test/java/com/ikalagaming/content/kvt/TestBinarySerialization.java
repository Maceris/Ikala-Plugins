package com.ikalagaming.content.kvt;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Optional;

/**
 * Tests converting to and from binary.
 *
 * @author Ches Burks
 */
class TestBinarySerialization {
    /** Test converting to and from binary data. */
    @Test
    void testFromBinary() {
        Node tree = KvtTrees.everyType();

        final int sizeInBytes = TreeBinarySerialization.calculateTotalSize(tree);

        ByteArrayOutputStream outputStream = new ByteArrayOutputStream(sizeInBytes);

        Assertions.assertTrue(TreeBinarySerialization.write(tree, outputStream));
        Assertions.assertEquals(sizeInBytes, outputStream.size());

        byte[] dataBuffer = outputStream.toByteArray();

        Assertions.assertEquals(sizeInBytes, dataBuffer.length);

        ByteArrayInputStream inputStream = new ByteArrayInputStream(dataBuffer);

        Optional<Node> parsed = TreeBinarySerialization.read(inputStream);
        Assertions.assertTrue(parsed.isPresent());
        Assertions.assertEquals(tree, parsed.get());
    }

    /** Nodes that are equal, or the very same one in two places, are each written in full. */
    @Test
    void testEqualNodes() {
        final Node one = new Node();
        one.addString("name", "twin");
        one.addStringArray("words", List.of("a", "b"));
        final Node other = new Node();
        other.addString("name", "twin");
        other.addStringArray("words", List.of("a", "b"));
        Assertions.assertEquals(one, other);

        final Node tree = new Node();
        tree.addNode("one", one);
        tree.addNode("other", other);
        tree.addNode("again", one);
        tree.addNodeArray("all", List.of(one, other, one));

        final ByteArrayOutputStream stream = new ByteArrayOutputStream();
        Assertions.assertTrue(TreeBinarySerialization.write(tree, stream));
        Assertions.assertEquals(TreeBinarySerialization.calculateTotalSize(tree), stream.size());
        Assertions.assertEquals(
                Optional.of(tree),
                TreeBinarySerialization.read(new ByteArrayInputStream(stream.toByteArray())));
    }
}
