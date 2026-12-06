package com.ikalagaming.converter.modelgraph.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.bake.CubeRotations;
import com.ikalagaming.graphics.bake.Face;

import org.junit.jupiter.api.Test;

/** Turns, mirrors and moves on the grid. */
class TransformTest {
    @Test
    void rotationsAreTheCubeRotations() {
        for (int rotation = 0; rotation < CubeRotations.COUNT; ++rotation) {
            final Transform turn = Transform.turn(rotation);
            for (int row = 0; row < 3; ++row) {
                for (int column = 0; column < 3; ++column) {
                    assertEquals(
                            CubeRotations.element(rotation, row, column),
                            turn.element(row, column),
                            "rotation " + rotation);
                }
            }
            for (Face face : Face.ALL) {
                assertEquals(CubeRotations.turn(rotation, face), turn.face(face));
            }
        }
    }

    @Test
    void composingMatchesCubeRotations() {
        for (int first = 0; first < CubeRotations.COUNT; ++first) {
            for (int second = 0; second < CubeRotations.COUNT; ++second) {
                final Transform both = Transform.turn(first).then(Transform.turn(second));
                assertEquals(CubeRotations.compose(first, second), both.rotation());
                assertFalse(both.mirror());
            }
        }
    }

    @Test
    void everyTransformAndItsInverseIsTheIdentity() {
        final Vec offset = new Vec(64, -12, 5);
        for (int rotation = 0; rotation < CubeRotations.COUNT; ++rotation) {
            for (boolean mirror : new boolean[] {false, true}) {
                final Transform transform = new Transform(rotation, mirror, offset);
                assertEquals(Transform.IDENTITY, transform.then(transform.inverse()));
                assertEquals(Transform.IDENTITY, transform.inverse().then(transform));
            }
        }
    }

    @Test
    void thenAppliesInOrder() {
        final Vec point = new Vec(3, 17, 41);
        for (int rotation = 0; rotation < CubeRotations.COUNT; ++rotation) {
            final Transform first = new Transform(rotation, rotation % 2 == 0, new Vec(4, 0, -8));
            final Transform second = new Transform((rotation * 7) % 24, true, new Vec(0, 64, 1));
            assertEquals(second.point(first.point(point)), first.then(second).point(point));
        }
    }

    @Test
    void mirroringTwiceIsTheIdentity() {
        for (int axes = 1; axes < 8; ++axes) {
            final Transform mirror =
                    Transform.mirror((axes & 1) != 0, (axes & 2) != 0, (axes & 4) != 0);
            assertEquals(Transform.IDENTITY, mirror.then(mirror), "axes " + axes);
        }
    }

    @Test
    void anOddNumberOfMirrorsFlipsWinding() {
        assertTrue(Transform.mirror(true, false, false).flipsWinding());
        assertTrue(Transform.mirror(false, false, true).flipsWinding());
        assertTrue(Transform.mirror(true, true, true).flipsWinding());
        assertFalse(Transform.mirror(true, false, true).flipsWinding());
        assertFalse(Transform.IDENTITY.flipsWinding());
    }

    @Test
    void mirrorsAreAboutTheCellMiddle() {
        final Transform mirror = Transform.mirror(true, false, false);
        assertEquals(new Vec(60, 2, 3), mirror.point(new Vec(4, 2, 3)));
        assertEquals(Face.NEG_X, mirror.face(Face.POS_X));
        assertEquals(Face.POS_Y, mirror.face(Face.POS_Y));
    }

    @Test
    void doubledPointsTurnLikePoints() {
        final Vec point = new Vec(5, 9, 60);
        for (int rotation = 0; rotation < CubeRotations.COUNT; ++rotation) {
            final Transform transform = new Transform(rotation, true, new Vec(1, 2, 3));
            assertEquals(transform.point(point).times(2), transform.doubledPoint(point.times(2)));
        }
    }

    @Test
    void aRotationOutOfRangeIsRefused() {
        assertThrows(GridException.class, () -> Transform.turn(24));
        assertThrows(GridException.class, () -> Transform.turn(-1));
    }
}
