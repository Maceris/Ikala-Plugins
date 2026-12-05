package com.ikalagaming.factory.server.nav;

/** Disjoint sets with path halving and union by size. */
final class UnionFind {
    /** Each element's parent; a root is its own. */
    private final int[] up;

    /** Each root's set size. */
    private final int[] sizes;

    /**
     * Sets of one element each.
     *
     * @param count How many elements.
     */
    UnionFind(int count) {
        up = new int[count];
        sizes = new int[count];
        for (int i = 0; i < count; ++i) {
            up[i] = i;
            sizes[i] = 1;
        }
    }

    /**
     * An element's root.
     *
     * @param element The element.
     * @return The root.
     */
    int find(int element) {
        int at = element;
        while (up[at] != at) {
            up[at] = up[up[at]];
            at = up[at];
        }
        return at;
    }

    /**
     * Join two elements' sets.
     *
     * @param a One element.
     * @param b The other.
     */
    void union(int a, int b) {
        int ra = find(a);
        int rb = find(b);
        if (ra == rb) {
            return;
        }
        if (sizes[ra] < sizes[rb]) {
            final int swap = ra;
            ra = rb;
            rb = swap;
        }
        up[rb] = ra;
        sizes[ra] += sizes[rb];
    }
}
