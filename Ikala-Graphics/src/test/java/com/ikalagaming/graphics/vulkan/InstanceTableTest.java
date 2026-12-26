package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/** The GPU instance table's entry layout and the split positions it stores. */
class InstanceTableTest {

    /**
     * What the instance transform shader computes for one coordinate, in float arithmetic: the
     * difference of the high parts plus the difference of the low parts.
     *
     * @param instance The instance's world coordinate.
     * @param camera The camera's world coordinate.
     * @return The coordinate relative to the camera, as the shader gets it.
     */
    private static float relative(double instance, double camera) {
        float high = InstanceTable.high(instance) - InstanceTable.high(camera);
        float low = InstanceTable.low(instance) - InstanceTable.low(camera);
        return high + low;
    }

    @Test
    void positionsStayExactNearTheCameraFarFromTheOrigin() {
        // A float can only step by 64 blocks out here, so the high parts alone are useless
        final double far = 1e9;
        assertEquals(0.37, relative(far + 0.37, far), 1e-4);
        assertEquals(-12.25, relative(far - 12.25, far), 1e-4);
        assertEquals(0.37, relative(-far + 0.37, -far), 1e-4);
        // A camera between whole floats, as a moving one usually is
        assertEquals(1.5, relative(far + 31.75, far + 30.25), 1e-4);
    }

    @Test
    void farApartPositionsKeepTheirRelativePrecision() {
        // Ten million blocks apart: only float precision of the distance itself is expected
        final double distance = 1e7;
        assertEquals(distance, relative(5e8 + distance, 5e8), distance * 1e-7);
        assertEquals(1234.5, relative(1234.5, 0), 1e-4);
    }

    @Test
    void entriesMatchTheShaderLayout() {
        ByteBuffer out = MemoryUtil.memCalloc(2 * InstanceTable.ENTRY_SIZE);
        try {
            out.position(InstanceTable.ENTRY_SIZE);
            Quaternionf rotation = new Quaternionf(0.1f, 0.2f, 0.3f, 0.9f);
            InstanceTable.writeEntry(
                    out,
                    6,
                    true,
                    new Vector3d(1e9 + 0.5, -2, 3),
                    rotation,
                    0.25f,
                    5,
                    2,
                    9,
                    true,
                    0,
                    0);
            assertEquals(InstanceTable.ENTRY_SIZE, out.position(), "The position is unchanged");

            final int base = InstanceTable.ENTRY_SIZE;
            assertEquals(64, InstanceTable.ENTRY_SIZE, "Four vec4s, as std430 lays them out");
            assertEquals(1e9f, out.getFloat(base + InstanceTable.POSITION_HIGH_OFFSET));
            assertEquals(0.25f, out.getFloat(base + InstanceTable.POSITION_HIGH_OFFSET + 12));
            assertEquals(
                    (float) (1e9 + 0.5 - 1e9f),
                    out.getFloat(base + InstanceTable.POSITION_LOW_OFFSET));
            assertEquals(-2f, out.getFloat(base + InstanceTable.POSITION_HIGH_OFFSET + 4));
            assertEquals(0f, out.getFloat(base + InstanceTable.POSITION_LOW_OFFSET + 4));
            assertEquals(
                    7,
                    out.getInt(base + InstanceTable.GENERATION_OFFSET),
                    "The generation plus 1, so a zeroed motion history never matches");
            assertEquals(
                    InstanceTable.POSITION_LOW_OFFSET + 12,
                    InstanceTable.GENERATION_OFFSET,
                    "In the low position's w, where instance_transform.comp reads it");
            assertEquals(48, InstanceTable.MOTION_SIZE, "Three vec4s");
            assertEquals(0.9f, out.getFloat(base + InstanceTable.ROTATION_OFFSET + 12));
            int flags = out.getInt(base + InstanceTable.INFO_OFFSET);
            assertEquals(InstanceTable.FLAG_ALIVE, flags & InstanceTable.FLAG_ALIVE);
            assertEquals(InstanceTable.FLAG_MOVING, flags & InstanceTable.FLAG_MOVING);
            assertEquals(
                    InstanceTable.VISIBLE_TO_ALL,
                    flags >>> InstanceTable.VISIBILITY_MASK_SHIFT & 0xFF);
            assertEquals(0, flags >>> InstanceTable.VIEW_SHIFT, "In the world's view");
            assertEquals(5, out.getInt(base + InstanceTable.INFO_OFFSET + 4));
            assertEquals(2, out.getInt(base + InstanceTable.INFO_OFFSET + 8));
            assertEquals(9, out.getInt(base + InstanceTable.INFO_OFFSET + 12));
            // The first entry was left alone
            assertEquals(0, out.getInt(InstanceTable.INFO_OFFSET));

            InstanceTable.writeEntry(
                    out, 7, false, new Vector3d(), new Quaternionf(), 0, 5, 2, 9, true, 0, 1);
            assertEquals(0, out.getInt(base + InstanceTable.INFO_OFFSET), "Not alive");
            assertEquals(0, out.getInt(base + InstanceTable.INFO_OFFSET + 4), "No meshes");

            // A preview's instance keeps its view and is hidden from the world's ray queries
            InstanceTable.writeEntry(
                    out, 0, true, new Vector3d(), new Quaternionf(), 1, 5, 2, 9, false, 0xFFFF, 0);
            flags = out.getInt(base + InstanceTable.INFO_OFFSET);
            assertEquals(0xFFFF, flags >>> InstanceTable.VIEW_SHIFT);
            assertEquals(0, flags >>> InstanceTable.VISIBILITY_MASK_SHIFT & 0xFF);
            assertEquals(InstanceTable.FLAG_ALIVE, flags & 0xFF);
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void cameraFadeSharesTheFlagsWithoutTouchingTheRest() {
        ByteBuffer out = MemoryUtil.memCalloc(InstanceTable.ENTRY_SIZE);
        try {
            InstanceTable.writeEntry(
                    out, 0, true, new Vector3d(), new Quaternionf(), 1, 5, 2, 9, true, 7, 1);
            final int flags = out.getInt(InstanceTable.INFO_OFFSET);
            assertEquals(
                    InstanceTable.CAMERA_FADE_GONE,
                    flags >>> InstanceTable.CAMERA_FADE_SHIFT & InstanceTable.CAMERA_FADE_GONE);
            assertEquals(InstanceTable.FLAG_ALIVE | InstanceTable.FLAG_MOVING, flags & 3);
            assertEquals(0, flags >>> InstanceTable.VISIBILITY_MASK_SHIFT & 0xFF);
            assertEquals(7, flags >>> InstanceTable.VIEW_SHIFT);
        } finally {
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void onlyTheEndsOfACameraFadeAreWholeOrGone() {
        assertEquals(0, InstanceTable.packCameraFade(0));
        assertEquals(1, InstanceTable.packCameraFade(1e-6f));
        assertEquals(32, InstanceTable.packCameraFade(0.5f));
        assertEquals(InstanceTable.CAMERA_FADE_GONE - 1, InstanceTable.packCameraFade(1 - 1e-6f));
        assertEquals(InstanceTable.CAMERA_FADE_GONE, InstanceTable.packCameraFade(1));
    }
}
