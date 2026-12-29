package com.ikalagaming.content.kvt;

import java.util.List;

/** Trees the tests share. */
final class KvtTrees {
    /** A key that has to be quoted, with characters that have to be escaped. */
    static final String AWKWARD_KEY = "annoying name 7!@#$%^ %^&_+'-={}|[]\\\\*()\\\"";

    /** A value with characters that have to be escaped. */
    static final String AWKWARD_VALUE = "annoying value 7!@#$%^ %^&_+'-={}|[]\\\\*()\\\"";

    /**
     * A tree with a value and an array of every type. The values are named for their type, like
     * {@code int}, and the arrays like {@code intArray}. The nodes are {@code child1.child2} and
     * {@code childArray}.
     *
     * @return A new tree.
     */
    static Node everyType() {
        final Node tree = new Node();

        tree.addString(AWKWARD_KEY, AWKWARD_VALUE);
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
        return tree;
    }

    private KvtTrees() {}
}
