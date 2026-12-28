package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.Format;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.scene.OrbitCamera;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** Tests for the scene view's picking rays and the material editor's copies. */
class SceneViewTest {

    @Test
    void testRayThroughTheMiddleIsForward() {
        final double pitch = 0.3;
        final double yaw = -1.1;
        Vector3d ray = SceneView.rayDirection(0.5, 0.5, 16 / 9.0, pitch, yaw);
        Vector3d forward = OrbitCamera.forward(pitch, yaw, new Vector3d());
        assertTrue(ray.distance(forward) < 1e-9);
        // The top edge of the screen is half the field of view above the middle
        Vector3d top = SceneView.rayDirection(0.5, 0, 1, 0, 0);
        assertEquals(OrbitCamera.FIELD_OF_VIEW / 2, Math.atan2(top.y, -top.z), 1e-9);
        // Right of the middle is to the right, +x with no rotation
        assertTrue(SceneView.rayDirection(1, 0.5, 1, 0, 0).x > 0);
    }

    /** Projecting a point finds where the ray through that spot on the screen goes. */
    @Test
    void testProjectUndoesTheRay() {
        final double pitch = 0.4;
        final double yaw = 2.2;
        final double aspect = 4 / 3.0;
        final Vector3d camera = new Vector3d(1, 2, 3);
        final Vector3d point =
                SceneView.rayDirection(0.3, 0.7, aspect, pitch, yaw).mul(5).add(camera);
        final double[] at = new double[2];
        assertTrue(SceneView.project(point, camera, pitch, yaw, aspect, at));
        assertEquals(0.3, at[0], 1e-9);
        assertEquals(0.7, at[1], 1e-9);
        // Behind the camera isn't on the screen
        final Vector3d behind =
                SceneView.rayDirection(0.5, 0.5, aspect, pitch, yaw).mul(-2).add(camera);
        assertTrue(!SceneView.project(behind, camera, pitch, yaw, aspect, at));
    }

    @Test
    void testCopyKeepsEverything() {
        Material source = new Material();
        source.getBaseColor().set(0.1f, 0.2f, 0.3f, 0.4f);
        source.setRoughness(0.7f);
        source.setMetallic(0.6f);
        source.getEmissive().set(2, 3, 4);
        source.setNormalGreenDown(true);
        source.setPackedOcclusion(true);
        source.setTransparency(Material.Transparency.CUTOUT);
        source.setTriplanar(true);
        source.setFiber(true);
        source.setTexture(texture(1));
        source.setNormalMap(texture(2));
        source.setOcclusionRoughnessMetal(texture(3));
        source.setEmissiveMap(texture(4));
        Material copy = MaterialEditor.copy(source);
        assertNotSame(source.getBaseColor(), copy.getBaseColor());
        assertEquals(source.getBaseColor(), copy.getBaseColor());
        assertEquals(0.7f, copy.getRoughness());
        assertEquals(0.6f, copy.getMetallic());
        assertEquals(source.getEmissive(), copy.getEmissive());
        assertTrue(copy.isNormalGreenDown());
        assertTrue(copy.isPackedOcclusion());
        assertSame(Material.Transparency.CUTOUT, copy.getTransparency());
        assertTrue(copy.isTriplanar());
        assertTrue(copy.isFiber());
        assertEquals(texture(1), copy.getTexture());
        assertEquals(texture(2), copy.getNormalMap());
        assertEquals(texture(3), copy.getOcclusionRoughnessMetal());
        assertEquals(texture(4), copy.getEmissiveMap());
    }

    private static TextureHandle texture(int slot) {
        return new TextureHandle(slot, 0, 16, 16, Format.R8G8B8A8_SRGB);
    }
}
