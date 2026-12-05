package com.ikalagaming.factory.server.nav;

/**
 * Rough sizes of objects on a 64-bit JVM with compressed references, for measuring how much the nav
 * data takes. They are estimates: nothing here asks the JVM.
 */
final class MemoryEstimate {

    /** An object header. */
    static final long OBJECT = 16;

    /** An array header. */
    private static final long ARRAY = 16;

    /** A reference. */
    private static final long REFERENCE = 4;

    /** A link with its move: two small objects. */
    static final long LINK = 72;

    /** A hash map entry with a group key and a boxed value. */
    static final long MAP_ENTRY = 80;

    /** Not made. */
    private MemoryEstimate() {}

    /**
     * An array.
     *
     * @param length How many elements.
     * @param each Bytes per element.
     * @return The estimate, in bytes.
     */
    static long array(int length, int each) {
        return ARRAY + (long) length * each;
    }

    /**
     * An array list of references, not counting what they point to.
     *
     * @param size How many elements.
     * @return The estimate, in bytes.
     */
    static long list(int size) {
        return OBJECT + ARRAY + size * REFERENCE;
    }
}
