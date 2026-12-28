package com.ikalagaming.content.kvt;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Tests the value nodes.
 *
 * @author Ches Burks
 */
class TestNodes {
    /** Check if we can store regular values. */
    @SuppressWarnings("unchecked")
    @Test
    void testArrayNodes() {
        KVT tree = new Node();

        tree.addBooleanArray("bool", List.of(true, false));
        tree.addByteArray("byte", List.of((byte) 1));
        tree.addDoubleArray("double", List.of(1.02));
        tree.addFloatArray("float", List.of(2.34f));
        tree.addIntegerArray("int", List.of(3));
        tree.addLongArray("long", List.of(4L));
        tree.addShortArray("short", List.of((short) 5));
        tree.addStringArray("string", List.of("test"));

        assertTrue(((List<Boolean>) tree.get("bool")).getFirst());
        assertEquals(1, (byte) ((List<Byte>) tree.get("byte")).getFirst());
        assertEquals(1.02, ((List<Double>) tree.get("double")).getFirst());
        assertEquals(2.34f, (float) ((List<Float>) tree.get("float")).getFirst());
        assertEquals(3, (int) ((List<Integer>) tree.get("int")).getFirst());
        assertEquals(4L, (long) ((List<Long>) tree.get("long")).getFirst());
        assertEquals(5, (short) ((List<Short>) tree.get("short")).getFirst());
        assertEquals("test", ((List<String>) tree.get("string")).getFirst());
    }

    @Test
    void testGetKeys() {
        KVT tree = new Node();

        tree.addBoolean("bool", true);
        tree.addByte("byte", (byte) 1);
        tree.addDouble("double", 1.02);
        tree.addFloat("float", 2.34f);
        tree.addInteger("int", 3);
        tree.addLong("long", 4L);
        tree.addShort("short", (short) 5);
        tree.addString("string", "test");
        tree.addNode("child1.child2");

        tree.addBooleanArray("boolArray", List.of(true, false));
        tree.addByteArray("byteArray", List.of((byte) 1));
        tree.addDoubleArray("doubleArray", List.of(1.02));
        tree.addFloatArray("floatArray", List.of(2.34f));
        tree.addIntegerArray("intArray", List.of(3));
        tree.addLongArray("longArray", List.of(4L));
        tree.addShortArray("shortArray", List.of((short) 5));
        tree.addStringArray("stringArray", List.of("test"));
        tree.addNodeArray("childArray");

        var expectedKeys =
                Stream.of(
                                "bool",
                                "byte",
                                "double",
                                "float",
                                "int",
                                "long",
                                "short",
                                "string",
                                "child1",
                                "boolArray",
                                "byteArray",
                                "doubleArray",
                                "floatArray",
                                "intArray",
                                "longArray",
                                "shortArray",
                                "stringArray",
                                "childArray")
                        .sorted()
                        .toArray();

        assertArrayEquals(expectedKeys, tree.getKeys().toArray());
    }

    @Test
    void testGetTypes() {
        KVT tree = new Node();

        tree.addBoolean("bool", true);
        tree.addByte("byte", (byte) 1);
        tree.addDouble("double", 1.02);
        tree.addFloat("float", 2.34f);
        tree.addInteger("int", 3);
        tree.addLong("long", 4L);
        tree.addShort("short", (short) 5);
        tree.addString("string", "test");
        tree.addNode("child1.child2");

        tree.addBooleanArray("boolArray", List.of(true, false));
        tree.addByteArray("byteArray", List.of((byte) 1));
        tree.addDoubleArray("doubleArray", List.of(1.02));
        tree.addFloatArray("floatArray", List.of(2.34f));
        tree.addIntegerArray("intArray", List.of(3));
        tree.addLongArray("longArray", List.of(4L));
        tree.addShortArray("shortArray", List.of((short) 5));
        tree.addStringArray("stringArray", List.of("test"));
        tree.addNodeArray("childArray");

        assertEquals(Optional.of(NodeType.BOOLEAN), tree.getType("bool"));
        assertEquals(Optional.of(NodeType.BYTE), tree.getType("byte"));
        assertEquals(Optional.of(NodeType.DOUBLE), tree.getType("double"));
        assertEquals(Optional.of(NodeType.FLOAT), tree.getType("float"));
        assertEquals(Optional.of(NodeType.INTEGER), tree.getType("int"));
        assertEquals(Optional.of(NodeType.LONG), tree.getType("long"));
        assertEquals(Optional.of(NodeType.SHORT), tree.getType("short"));
        assertEquals(Optional.of(NodeType.STRING), tree.getType("string"));
        assertEquals(Optional.of(NodeType.NODE), tree.getType("child1"));
        assertEquals(Optional.of(NodeType.NODE), tree.getType("child1.child2"));

        assertEquals(Optional.of(NodeType.BOOLEAN_ARRAY), tree.getType("boolArray"));
        assertEquals(Optional.of(NodeType.BYTE_ARRAY), tree.getType("byteArray"));
        assertEquals(Optional.of(NodeType.DOUBLE_ARRAY), tree.getType("doubleArray"));
        assertEquals(Optional.of(NodeType.FLOAT_ARRAY), tree.getType("floatArray"));
        assertEquals(Optional.of(NodeType.INTEGER_ARRAY), tree.getType("intArray"));
        assertEquals(Optional.of(NodeType.LONG_ARRAY), tree.getType("longArray"));
        assertEquals(Optional.of(NodeType.SHORT_ARRAY), tree.getType("shortArray"));
        assertEquals(Optional.of(NodeType.STRING_ARRAY), tree.getType("stringArray"));
        assertEquals(Optional.of(NodeType.NODE_ARRAY), tree.getType("childArray"));
    }

    /** Check if we can store regular values. */
    @Test
    void testNestedNodes() {
        KVT tree = new Node();

        tree.add("several.nodes.down");
        assertNotNull(tree.get("several"));
        assertNotNull(tree.get("several.nodes"));
        assertNotNull(tree.get("several.nodes.down"));

        assertNotNull(((Node) tree.get("several")).get("nodes"));
        assertNotNull(((Node) ((Node) tree.get("several")).get("nodes")).get("down"));

        tree.addInteger("several.up", 2);
        assertEquals(2, tree.getInteger("several.up"));

        assertNull(tree.getString("several.up.invalid"));

        tree.addDoubleArray("multiple.nodes.values", List.of(3.4, 1.2));
        assertEquals(3.4, tree.getDoubleArray("multiple.nodes.values").getFirst());
    }

    /** Check that the toString functionality works. */
    @Test
    void testToString() {
        KVT tree = new Node();

        tree.addString(
                "annoying name 7!@#$%^ %^&_+'-={}|[]\\\\*()\\\"",
                "annoying value 7!@#$%^ %^&_+'-={}|[]\\\\*()\\\"");
        tree.addBoolean("bool", true);
        tree.addByte("byte", (byte) 1);
        tree.addDouble("double", 1.02);
        tree.addFloat("float", 2.34f);
        tree.addInteger("int", 3);
        tree.addLong("long", 4L);
        tree.addShort("short", (short) 5);
        tree.addString("string", "test");
        tree.addNode("child1.child2");

        tree.addBooleanArray("boolArray", List.of(true, false));
        tree.addByteArray("byteArray", List.of((byte) 1));
        tree.addDoubleArray("doubleArray", List.of(1.02));
        tree.addFloatArray("floatArray", List.of(2.34f));
        tree.addIntegerArray("intArray", List.of(3));
        tree.addLongArray("longArray", List.of(4L));
        tree.addShortArray("shortArray", List.of((short) 5));
        tree.addStringArray("stringArray", List.of("test"));
        tree.addNodeArray("childArray");

        final String expected =
                String.format(
                        "{%s}",
                        String.join(
                                ",",
                                // Backslashes and quotes escaped
                                "\"annoying name 7!@#$%^ %^&_+'-={}|[]\\\\\\\\*()\\\\\\\"\":"
                                        + "\"annoying value 7!@#$%^ %^&_+'-={}|[]\\\\\\\\*()"
                                        + "\\\\\\\"\"",
                                "bool:true",
                                "boolArray:[Z;true,false]",
                                "byte:1B",
                                "byteArray:[B;1]",
                                "child1:{child2:{}}",
                                "childArray:[N;]",
                                "double:1.02",
                                "doubleArray:[D;1.02]",
                                "float:2.34F",
                                "floatArray:[F;2.34]",
                                "int:3",
                                "intArray:[I;3]",
                                "long:4L",
                                "longArray:[L;4]",
                                "short:5S",
                                "shortArray:[S;5]",
                                "string:\"test\"",
                                "stringArray:[T;\"test\"]"));

        assertEquals(expected, tree.toString());
    }

    /** Check if we can store regular values. */
    @Test
    void testValueNodes() {
        KVT tree = new Node();

        tree.addBoolean("bool", true);
        tree.addByte("byte", (byte) 1);
        tree.addDouble("double", 1.02);
        tree.addFloat("float", 2.34f);
        tree.addInteger("int", 3);
        tree.addLong("long", 4L);
        tree.addShort("short", (short) 5);
        tree.addString("string", "test");

        assertTrue((boolean) tree.get("bool"));
        assertEquals(1, (byte) tree.get("byte"));
        assertEquals(1.02, tree.get("double"));
        assertEquals(2.34f, (float) tree.get("float"));
        assertEquals(3, (int) tree.get("int"));
        assertEquals(4L, (long) tree.get("long"));
        assertEquals(5, (short) tree.get("short"));
        assertEquals("test", tree.get("string"));
    }

    /** Check if we can fetch regular values. */
    @Test
    void testValueNodesGetters() {
        KVT tree = new Node();

        tree.addBoolean("bool", true);
        tree.addByte("byte", (byte) 1);
        tree.addDouble("double", 1.02);
        tree.addFloat("float", 2.34f);
        tree.addInteger("int", 3);
        tree.addLong("long", 4L);
        tree.addShort("short", (short) 5);
        tree.addString("string", "test");

        assertTrue(tree.getBoolean("bool"));
        assertEquals(1, tree.getByte("byte"));
        assertEquals(1.02, tree.getDouble("double"));
        assertEquals(2.34f, tree.getFloat("float"));
        assertEquals(3, tree.getInteger("int"));
        assertEquals(4L, tree.getLong("long"));
        assertEquals(5, tree.getShort("short"));
        assertEquals("test", tree.getString("string"));

        assertFalse(tree.getBoolean("DoesNotExist"));
        assertNull(tree.getBooleanArray("DoesNotExist"));

        assertEquals(0, tree.getByte("DoesNotExist"));
        assertNull(tree.getByteArray("DoesNotExist"));
        assertEquals(0, tree.getDouble("DoesNotExist"));
        assertNull(tree.getDoubleArray("DoesNotExist"));
        assertEquals(0, tree.getFloat("DoesNotExist"));
        assertNull(tree.getFloatArray("DoesNotExist"));
        assertEquals(0, tree.getInteger("DoesNotExist"));
        assertNull(tree.getIntegerArray("DoesNotExist"));
        assertEquals(0, tree.getLong("DoesNotExist"));
        assertNull(tree.getLongArray("DoesNotExist"));
        assertEquals(0, tree.getShort("DoesNotExist"));
        assertNull(tree.getShortArray("DoesNotExist"));
        assertNull(tree.getString("DoesNotExist"));
        assertNull(tree.getStringArray("DoesNotExist"));
    }

    /** The generic add picks the type from the value, for every supported value type. */
    @Test
    void testGenericAdd() {
        KVT tree = new Node();
        Node child = new Node();
        child.addInteger("inner", 7);

        tree.add("bool", true);
        tree.add("byte", (byte) 1);
        tree.add("double", 1.02);
        tree.add("float", 2.34f);
        tree.add("int", 3);
        tree.add("long", 4L);
        tree.add("short", (short) 5);
        tree.add("string", "test");
        tree.add("child", child);
        tree.add("parent.nested", "deep");

        assertEquals(Optional.of(NodeType.BOOLEAN), tree.getType("bool"));
        assertEquals(Optional.of(NodeType.BYTE), tree.getType("byte"));
        assertEquals(Optional.of(NodeType.DOUBLE), tree.getType("double"));
        assertEquals(Optional.of(NodeType.FLOAT), tree.getType("float"));
        assertEquals(Optional.of(NodeType.INTEGER), tree.getType("int"));
        assertEquals(Optional.of(NodeType.LONG), tree.getType("long"));
        assertEquals(Optional.of(NodeType.SHORT), tree.getType("short"));
        assertEquals(Optional.of(NodeType.STRING), tree.getType("string"));
        assertEquals(Optional.of(NodeType.NODE), tree.getType("child"));
        assertEquals(Optional.of(NodeType.STRING), tree.getType("parent.nested"));

        assertEquals("test", tree.getString("string"));
        assertSame(child, tree.getNode("child"));
        assertEquals(7, tree.getInteger("child.inner"));
        assertEquals("deep", tree.getString("parent.nested"));

        assertThrows(UnsupportedOperationException.class, () -> tree.add("char", 'c'));
    }

    /** Values and arrays have nothing in them, and nothing can be put there. */
    @Test
    void testLeaves() {
        for (KVT leaf :
                List.of(
                        new ValueNode<>(NodeType.INTEGER, 1),
                        new ArrayNode<>(NodeType.STRING_ARRAY, List.of("a")))) {
            assertThrows(UnsupportedOperationException.class, () -> leaf.add("child"));
            assertThrows(UnsupportedOperationException.class, () -> leaf.add("child", 1));
            assertThrows(UnsupportedOperationException.class, () -> leaf.addInteger("child", 1));
            assertThrows(UnsupportedOperationException.class, () -> leaf.addString("child", "a"));
            assertThrows(UnsupportedOperationException.class, () -> leaf.addBoolean("child", true));
            assertThrows(UnsupportedOperationException.class, () -> leaf.addNode("a", new Node()));
            assertThrows(UnsupportedOperationException.class, () -> leaf.addNodeArray("child"));
            assertThrows(UnsupportedOperationException.class, () -> leaf.get("child"));
            assertFalse(leaf.hasChild("child"));
            assertTrue(leaf.getType("child").isEmpty());
            assertTrue(leaf.getKeys().isEmpty());
        }
        assertEquals(NodeType.INTEGER, new ValueNode<>(NodeType.INTEGER, 1).getType());
        assertEquals(
                NodeType.BYTE_ARRAY,
                new ArrayNode<>(NodeType.BYTE_ARRAY, List.of((byte) 1)).getType());
    }
}
