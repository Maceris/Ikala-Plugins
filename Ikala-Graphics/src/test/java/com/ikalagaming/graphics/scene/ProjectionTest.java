package com.ikalagaming.graphics.scene;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

/** Tests for {@link Projection}. */
class ProjectionTest {

    private static final float EPSILON = 1e-4f;

    @Test
    void theFieldOfViewReachesEveryMatrix() {
        Projection projection = new Projection(200, 100);
        projection.setJitter(0.25f, -0.25f);
        final float radians = (float) Math.toRadians(30);
        projection.setFieldOfView(radians);

        final float scale = (float) (1 / Math.tan(radians / 2));
        assertEquals(scale, projection.getProjectionMatrix().m11(), EPSILON);
        assertEquals(scale / 2, projection.getProjectionMatrix().m00(), EPSILON, "Twice as wide");
        assertEquals(scale, projection.getJitteredProjectionMatrix().m11(), EPSILON);
        assertEquals(0.25f, projection.getJitterX(), "The sample offset is kept");
        Matrix4f identity =
                new Matrix4f(projection.getProjectionMatrix())
                        .mul(projection.getInverseProjectionMatrix());
        assertEquals(1, identity.m00(), EPSILON);
        assertEquals(1, identity.m11(), EPSILON);

        projection.updateProjMatrix(100, 100);
        assertEquals(scale, projection.getProjectionMatrix().m11(), EPSILON, "Kept when resized");
    }

    @Test
    void theFieldOfViewStaysWithinItsLimits() {
        Projection projection = new Projection(100, 100);
        assertEquals(Projection.DEFAULT_FIELD_OF_VIEW, projection.getFieldOfView());
        projection.setFieldOfView(0);
        assertEquals(Projection.MIN_FIELD_OF_VIEW, projection.getFieldOfView());
        projection.setFieldOfView(4);
        assertEquals(Projection.MAX_FIELD_OF_VIEW, projection.getFieldOfView());
        assertThrows(IllegalArgumentException.class, () -> projection.setFieldOfView(Float.NaN));
    }
}
