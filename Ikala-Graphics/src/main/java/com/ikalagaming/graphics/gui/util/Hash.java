package com.ikalagaming.graphics.gui.util;

import java.util.Arrays;

public class Hash {

    /**
     * Convenience method to hash a string. If the string contains "###", only the part starting at
     * the last "###" is used, so that labels can change while keeping the same ID (e.g. "Score:
     * 10###ID" and "Score: 12###ID" have the same ID). Like upstream, each "###" restarts the hash,
     * so "Label###A###B" has the same ID as "###B".
     *
     * @param name The name to hash, in isolation (no parent ID is considered).
     * @return 0 if the name is null, the hashcode of the name if not null.
     */
    public static int getID(String name) {
        int hash = 0;
        if (name != null) {
            final int idStart = name.lastIndexOf("###");
            if (idStart >= 0) {
                // The same as the hash code of the part, without making a string of it
                for (int i = idStart; i < name.length(); ++i) {
                    hash = 31 * hash + name.charAt(i);
                }
            } else {
                hash = name.hashCode();
            }
        }
        return mix(hash);
    }

    /**
     * Mix the bits of a hash, so that similar inputs give unrelated IDs. String.hashCode() is
     * linear, so without this "table2" would hash to exactly one more than "table1". ImGui derives
     * some IDs by adding small offsets to an ID (like a table ID + 1 + the column index for resize
     * borders), which relies on IDs being well distributed so they don't collide. This is the
     * MurmurHash3 finalizer, which maps 0 to 0.
     *
     * @param hash The hash.
     * @return The mixed hash.
     */
    private static int mix(int hash) {
        int h = hash;
        h ^= h >>> 16;
        h *= 0x85EBCA6B;
        h ^= h >>> 13;
        h *= 0xC2B2AE35;
        h ^= h >>> 16;
        return h;
    }

    /**
     * Find the part of a label that should be displayed, which excludes anything from "##" onward.
     *
     * @param label The label.
     * @return The displayed part of the label.
     */
    public static String getDisplayedText(String label) {
        if (label == null) {
            return "";
        }
        final int hidden = label.indexOf("##");
        if (hidden < 0) {
            return label;
        }
        if (hidden == 0) {
            // Hidden entirely, as "##" + an ID is
            return "";
        }
        // Labels are mostly the same every frame, if not the same strings, so their displayed
        // parts are kept
        // Two ways per set, so two labels that land together don't evict each other every frame
        final int hash = label.hashCode();
        final int set = (hash ^ (hash >>> 16)) & (DISPLAYED_KEPT / 2 - 1);
        final int first = set * 2;
        final Displayed kept0 = displayed[first];
        if (kept0 != null && kept0.label().equals(label)) {
            displayedVictim[set] = 1;
            return kept0.text();
        }
        final Displayed kept1 = displayed[first + 1];
        if (kept1 != null && kept1.label().equals(label)) {
            displayedVictim[set] = 0;
            return kept1.text();
        }
        final String text = label.substring(0, hidden);
        final int victim = displayedVictim[set];
        displayed[first + victim] = new Displayed(label, text);
        displayedVictim[set] = (byte) (1 - victim);
        return text;
    }

    /**
     * A label's displayed part, kept by {@link #getDisplayedText(String)}.
     *
     * @param label The label.
     * @param text The part of it displayed.
     */
    private record Displayed(String label, String text) {}

    /** How many displayed parts are kept, a power of 2. */
    private static final int DISPLAYED_KEPT = 2048;

    /**
     * Displayed parts of labels, by the label's hash. Each slot is replaced whole, so threads see a
     * label with its own part.
     */
    private static final Displayed[] displayed = new Displayed[DISPLAYED_KEPT];

    /**
     * Which way of each set to replace next: the one not used last. Only a hint, so a race between
     * threads costs at most a miss.
     */
    private static final byte[] displayedVictim = new byte[DISPLAYED_KEPT / 2];

    /** Forget the displayed parts kept, when the IkGui context is destroyed. */
    public static void forgetDisplayed() {
        Arrays.fill(displayed, null);
        Arrays.fill(displayedVictim, (byte) 0);
    }

    /**
     * Hash a name, given a parent ID. As in ImGui, an empty name produces the parent ID, so {@code
     * pushID(label)} followed by an item with an empty label has the same ID as the label would.
     *
     * @param name The name.
     * @param parentID The parent ID.
     * @return A combined hash.
     */
    public static int getID(String name, int parentID) {
        if (name != null && name.isEmpty()) {
            return parentID;
        }
        // Names at the root, like window names, hash the same as on their own
        if (parentID == 0) {
            return getID(name);
        }
        return getID(getID(name), parentID);
    }

    /**
     * Hash an ID, given a parent ID.
     *
     * @param id The ID.
     * @param parentID The parent ID.
     * @return A combined hash.
     */
    public static int getID(int id, int parentID) {
        return mix(31 * parentID + id);
    }

    /** Private constructor so this is not instantiated. */
    private Hash() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
