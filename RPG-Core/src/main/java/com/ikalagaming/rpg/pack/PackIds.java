package com.ikalagaming.rpg.pack;

import lombok.NonNull;

/** Takes the IDs of what is in packs apart, such as {@code test_world:hub}. */
public final class PackIds {

    /** What is between the pack and what is in it. */
    public static final char SEPARATOR = ':';

    /**
     * Whether an ID starts with a pack.
     *
     * @param id The ID.
     * @return False if it is just a name.
     */
    public static boolean hasPack(@NonNull String id) {
        return id.indexOf(SEPARATOR) >= 0;
    }

    /**
     * The pack an ID starts with.
     *
     * @param id The ID, which has one.
     * @return The pack's ID.
     */
    public static String packOf(@NonNull String id) {
        return id.substring(0, id.indexOf(SEPARATOR));
    }

    /**
     * What an ID calls something within its pack.
     *
     * @param id The ID.
     * @return It without the pack.
     */
    public static String nameOf(@NonNull String id) {
        return id.substring(id.indexOf(SEPARATOR) + 1);
    }

    /**
     * What a file in a pack means by an ID, which is the pack's own if it doesn't say another.
     *
     * @param pack The pack's ID.
     * @param id The ID, with or without a pack.
     * @return It with a pack.
     */
    public static String within(@NonNull String pack, @NonNull String id) {
        return hasPack(id) ? id : pack + SEPARATOR + id;
    }

    private PackIds() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
