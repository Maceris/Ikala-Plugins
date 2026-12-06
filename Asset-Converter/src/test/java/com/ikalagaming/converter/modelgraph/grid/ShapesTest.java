package com.ikalagaming.converter.modelgraph.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.bake.CubeRotations;
import com.ikalagaming.graphics.bake.Face;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Boxes, planes and voxel grids, placed and checked. */
class ShapesTest {
    /** Boxes off the cell's middle, across cells, and at quarter steps. */
    private static final List<Box> BOXES =
            List.of(
                    Box.steps(0, 0, 0, 16, 16, 16),
                    Box.steps(3, 0, 3, 5, 7, 5),
                    Box.steps(1, 2, 3, 15, 30, 9),
                    new Box(new Vec(1, 2, 3), new Vec(7, 9, 63)));

    /**
     * Every transform worth trying: each rotation, with and without a mirror, and moved by whole
     * steps, so voxel grids of any resolution stay on their grid.
     */
    private static List<Transform> transforms() {
        final List<Transform> transforms = new ArrayList<>();
        for (int rotation = 0; rotation < CubeRotations.COUNT; ++rotation) {
            transforms.add(Transform.turn(rotation));
            transforms.add(new Transform(rotation, true, new Vec(64, 0, -4)));
        }
        return transforms;
    }

    @Test
    void boxesPlacedAndBackAreUnchanged() {
        for (Box box : BOXES) {
            for (Transform transform : transforms()) {
                final Box placed = box.transformed(transform);
                assertEquals(box, placed.transformed(transform.inverse()), transform.toString());
                for (int axis = 0; axis < 3; ++axis) {
                    assertTrue(placed.size(axis) > 0);
                }
            }
        }
    }

    @Test
    void aVoxelGridMovedOffItsGridIsRefused() {
        final VoxelGrid grid = new VoxelGrid(Box.steps(0, 0, 0, 4, 4, 4), 1);
        final Transform quarterStep = Transform.move(new Vec(0, 0, 1));
        assertThrows(GridException.class, () -> grid.transformed(quarterStep));
        final VoxelGrid fine = new VoxelGrid(Box.steps(0, 0, 0, 4, 4, 4), 4);
        assertEquals(
                fine.getBox().transformed(quarterStep), fine.transformed(quarterStep).getBox());
    }

    @Test
    void aHalfTurnAboutYKeepsACenteredBoxInPlace() {
        final Box centered = Box.steps(4, 0, 4, 12, 8, 12);
        final Transform halfTurn = Transform.mirror(true, false, true);
        assertEquals(centered, centered.transformed(halfTurn));
    }

    @Test
    void aBoxThatIsNotAboveItsStartIsRefused() {
        final GridException flat =
                assertThrows(GridException.class, () -> Box.steps(3, 0, 3, 5, 7, 3));
        assertEquals("to [5, 7, 3] is not above from [3, 0, 3] in z", flat.getMessage());
        final GridException named =
                assertThrows(
                        GridException.class,
                        () -> Part.box("leg", new int[] {3, 0, 3}, new int[] {5, 7, 2}, "frame"));
        assertEquals("part leg: to [5, 7, 2] is not above from [3, 0, 3] in z", named.getMessage());
    }

    @Test
    void quarterStepsAreWrittenAsDecimals() {
        assertEquals("[0.25, 7.5, -1.75]", Grid.format(new Vec(1, 30, -7)));
        assertEquals("16", Grid.format(64));
    }

    @Test
    void planesPlacedAndBackAreUnchanged() {
        final List<Plane> planes =
                List.of(
                        Plane.facingAxis(
                                1, 32, new int[] {4, 8}, new int[] {60, 16}, Plane.Facing.FRONT),
                        Plane.facingAxis(
                                2, 64, new int[] {0, 0}, new int[] {64, 32}, Plane.Facing.BOTH),
                        Plane.diagonal(
                                new int[] {0, 0}, new int[] {64, 64}, 0, 32, Plane.Facing.BACK));
        for (Plane plane : planes) {
            for (Transform transform : transforms()) {
                final Plane placed = plane.transformed(transform);
                assertEquals(plane, placed.transformed(transform.inverse()));
            }
        }
    }

    @Test
    void aPlaneFacingAnAxisFrontsTowardIt() {
        for (int axis = 0; axis < 3; ++axis) {
            final Plane plane =
                    Plane.facingAxis(
                            axis, 8, new int[] {0, 0}, new int[] {4, 8}, Plane.Facing.FRONT);
            final Vec normal = plane.normal();
            assertTrue(normal.get(axis) > 0, "axis " + axis);
            assertEquals(1, normal.nonZeroCount());
            assertEquals(8, plane.bounds().low().get(axis));
            assertEquals(8, plane.bounds().high().get(axis));
        }
        // On y the other axes are x then z: from and to list x first
        final Plane floor =
                Plane.facingAxis(1, 0, new int[] {1, 2}, new int[] {5, 9}, Plane.Facing.FRONT);
        assertEquals(new Bounds(new Vec(1, 0, 2), new Vec(5, 0, 9)), floor.bounds());
    }

    @Test
    void mirroringAPlaneKeepsItsFrontOnTheSameSide() {
        final Plane plane =
                Plane.facingAxis(0, 8, new int[] {0, 0}, new int[] {4, 8}, Plane.Facing.FRONT);
        final Plane mirrored = plane.transformed(Transform.mirror(false, false, true));
        assertEquals(Plane.Facing.BACK, mirrored.facing());
        // The drawn side still faces +x: the back of a normal that now points -x
        assertTrue(mirrored.normal().x() < 0);
    }

    @Test
    void badPlanesAreRefused() {
        assertThrows(
                GridException.class,
                () ->
                        Plane.diagonal(
                                new int[] {0, 0}, new int[] {64, 32}, 0, 8, Plane.Facing.FRONT));
        assertThrows(
                GridException.class,
                () -> new Plane(Vec.ZERO, new Vec(4, 0, 0), new Vec(4, 4, 0), Plane.Facing.FRONT));
        assertThrows(
                GridException.class,
                () -> new Plane(Vec.ZERO, new Vec(4, 0, 0), Vec.ZERO, Plane.Facing.FRONT));
    }

    @Test
    void voxelGridsPlacedAndBackAreUnchanged() {
        for (int resolution : new int[] {1, 2, 4}) {
            final VoxelGrid grid =
                    new VoxelGrid(new Box(new Vec(4, 0, 8), new Vec(32, 16, 64)), resolution);
            final int size = Grid.voxelSize(resolution);
            grid.fill(new Box(new Vec(4, 0, 8), new Vec(4 + size, size, 8 + size)), 1);
            grid.fill(new Box(new Vec(12, 8, 32), new Vec(32, 16, 64)), 2);
            grid.set(grid.count(0) - 1, 0, 0, 3);
            for (Transform transform : transforms()) {
                final VoxelGrid placed = grid.transformed(transform);
                assertEquals(grid.filledCount(), placed.filledCount());
                assertEquals(grid, placed.transformed(transform.inverse()), transform.toString());
            }
        }
    }

    @Test
    void aMirroredVoxelLandsOpposite() {
        final VoxelGrid grid = new VoxelGrid(Box.steps(0, 0, 0, 16, 1, 1), 1);
        grid.set(0, 0, 0, 5);
        final VoxelGrid mirrored = grid.transformed(Transform.mirror(true, false, false));
        assertEquals(5, mirrored.get(15, 0, 0));
        assertEquals(0, mirrored.get(0, 0, 0));
    }

    @Test
    void voxelsOffTheirGridAreRefused() {
        assertThrows(
                GridException.class, () -> new VoxelGrid(new Box(Vec.ZERO, new Vec(6, 4, 4)), 1));
        assertThrows(GridException.class, () -> new VoxelGrid(Box.steps(0, 0, 0, 1, 1, 1), 3));
        final VoxelGrid grid = new VoxelGrid(Box.steps(0, 0, 0, 4, 4, 4), 2);
        assertThrows(GridException.class, () -> grid.fill(new Box(Vec.ZERO, new Vec(1, 2, 2)), 1));
        assertThrows(GridException.class, () -> grid.fill(Box.steps(0, 0, 0, 5, 1, 1), 1));
    }

    @Test
    void faceSlotsFollowTheirFaces() {
        final Part log =
                new Part(
                        "log",
                        Box.steps(0, 0, 0, 16, 16, 16),
                        "bark",
                        Map.of(Face.POS_Y, "rings", Face.NEG_Y, "rings"),
                        true,
                        false);
        // Lying down: a quarter turn that takes y to an axis on the ground
        int lying = -1;
        for (int rotation = 0; rotation < CubeRotations.COUNT && lying < 0; ++rotation) {
            if (CubeRotations.turn(rotation, Face.POS_Y) == Face.POS_X) {
                lying = rotation;
            }
        }
        final Part turned = log.transformed(Transform.turn(lying), "log.turned");
        assertEquals("rings", turned.slotOf(Face.POS_X));
        assertEquals("rings", turned.slotOf(Face.NEG_X));
        assertEquals("bark", turned.slotOf(Face.POS_Y));
    }
}
