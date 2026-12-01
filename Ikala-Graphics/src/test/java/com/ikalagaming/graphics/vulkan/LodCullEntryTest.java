package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.graphics.lod.ClusterInfo;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** A cluster's table entry written in two parts, ahead and when applied, is the one entry. */
class LodCullEntryTest {

    /** Where the entry starts in the buffers, past other entries. */
    private static final int BASE = LodCullMath.CLUSTER_ENTRY_SIZE * 3;

    /** The shape and slots parts together write exactly what the whole entry does. */
    @Test
    void testPartsMakeTheEntry() {
        for (int level = 0; level < 2; ++level) {
            final ClusterInfo cluster =
                    new ClusterInfo(
                            17,
                            level,
                            4,
                            2,
                            0.375,
                            new double[] {1.5, -2.25, 3.125, 6.5},
                            new double[] {1.25, -2, 3, 4.75},
                            12,
                            new int[] {3});
            final double[] parentBound = {0.5, 0.25, -8, 12};
            final int flags = LodCullMath.FLAG_CUT_OUT;
            final ByteBuffer whole = buffer();
            whole.position(BASE);
            LodCullMath.putCluster(
                    whole,
                    cluster,
                    1.75,
                    parentBound,
                    41,
                    7,
                    new LodCullMath.Place(5, 9, 11, 13, 21, 23, 6),
                    flags);
            final ByteBuffer parts = buffer();
            LodCullMath.putClusterShape(parts, BASE, cluster, 1.75, parentBound, 5, 6, flags);
            LodCullMath.putClusterSlots(parts, BASE, 41, 7, 9, 11, 13, 21, 23);
            whole.clear();
            parts.clear();
            assertEquals(whole, parts);
        }
    }

    /**
     * A buffer for a few entries, filled with a pattern so a byte left unwritten shows.
     *
     * @return The buffer.
     */
    private static ByteBuffer buffer() {
        final ByteBuffer out =
                ByteBuffer.allocate(LodCullMath.CLUSTER_ENTRY_SIZE * 5)
                        .order(ByteOrder.nativeOrder());
        for (int i = 0; i < out.capacity(); ++i) {
            out.put(i, (byte) (i * 31 + 7));
        }
        return out;
    }
}
