package com.ikalagaming.converter.modelgraph.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.bake.CubeRotations;
import com.ikalagaming.graphics.bake.Face;

import org.junit.jupiter.api.Test;

import java.util.List;

/** Footprints and the parts inside them. */
class PartListTest {
    @Test
    void aTurnedFootprintCoversTheCellsItTurnsTo() {
        final Footprint chair = new Footprint(1, 2, 1);
        for (int rotation = 0; rotation < CubeRotations.COUNT; ++rotation) {
            final List<Vec> cells = chair.cells(Transform.turn(rotation));
            // The origin cell stays, and the cell above goes where up turns to
            final Face up = CubeRotations.turn(rotation, Face.POS_Y);
            final int[] other = new int[3];
            other[up.getAxis()] = up.getSign();
            assertEquals(2, cells.size());
            assertTrue(cells.contains(Vec.ZERO), "rotation " + rotation);
            assertTrue(cells.contains(Vec.of(other)), "rotation " + rotation);
        }
    }

    @Test
    void aFootprintMovesByWholeCells() {
        final Footprint wide = new Footprint(2, 1, 3);
        final List<Vec> cells = wide.cells(Transform.move(new Vec(64, 128, 0)));
        assertEquals(6, cells.size());
        assertEquals(new Vec(1, 2, 0), cells.get(0));
        assertEquals(new Vec(2, 2, 2), cells.get(5));
        assertThrows(GridException.class, () -> wide.cells(Transform.move(new Vec(4, 0, 0))));
    }

    @Test
    void aChairTwoCellsTallFits() {
        final PartList parts = new PartList(new Footprint(1, 2, 1));
        parts.add(Part.box("seat", new int[] {2, 6, 2}, new int[] {14, 8, 14}, "frame"));
        parts.add(Part.box("back", new int[] {2, 8, 12}, new int[] {14, 26, 14}, "frame"));
        assertEquals(2, parts.size());
        assertEquals("back", parts.parts().get(1).name());
        assertEquals("seat", parts.get("seat").name());
    }

    @Test
    void aPartOutsideTheFootprintIsRefusedByName() {
        final PartList parts = new PartList(Footprint.ONE);
        final Part tall = Part.box("back", new int[] {2, 8, 12}, new int[] {14, 26, 14}, "frame");
        final GridException outside = assertThrows(GridException.class, () -> parts.add(tall));
        assertEquals(
                "part back: [2, 8, 12] to [14, 26, 14] is outside the footprint of 1 x 1 x 1 cells",
                outside.getMessage());
        assertEquals(0, parts.size());
    }

    @Test
    void twoPartsWithOneNameAreRefused() {
        final PartList parts = new PartList(Footprint.ONE);
        parts.add(Part.box("leg", new int[] {0, 0, 0}, new int[] {2, 7, 2}, "frame"));
        final Part again = Part.box("leg", new int[] {14, 0, 0}, new int[] {16, 7, 2}, "frame");
        final GridException clash = assertThrows(GridException.class, () -> parts.add(again));
        assertTrue(clash.getMessage().startsWith("part leg: "));
    }

    @Test
    void planesDoNotHideByDefault() {
        final Part sign =
                Part.of(
                        "sign",
                        Plane.facingAxis(
                                2, 60, new int[] {8, 8}, new int[] {56, 40}, Plane.Facing.BOTH),
                        "wood");
        assertFalse(sign.hides());
        assertTrue(Part.of("block", Box.steps(0, 0, 0, 16, 16, 16), "main").hides());
        assertNotNull(new PartList(Footprint.ONE).add(sign).get("sign"));
    }

    @Test
    void footprintsNeedACellOnEveryAxis() {
        assertThrows(GridException.class, () -> new Footprint(1, 0, 1));
    }
}
