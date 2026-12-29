package com.ikalagaming.graphics.lod;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.benchmark.SyntheticTerrain;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Tests for building level of detail in region cells. */
@Tag("slow")
class LodStoreTest {

    /** The section size, in units. */
    private static final int SECTION = SyntheticTerrain.SECTION;

    /** Options for a test build, on two threads, with visibility. */
    private static final DagBuilder.Options OPTIONS =
            new DagBuilder.Options(0.5, false, 2, false, 12);

    /** Clusters a cell stops at. */
    private static final int STOP_AT = 4;

    /** Columns of terrain along x and z. */
    private static final int COLUMNS = 4;

    /** The terrain. */
    private static List<LodMesh> sections;

    /** A store of the terrain in one-section cells, built. Tests only read it. */
    private static LodStore built;

    /** What it flattens to. */
    private static LodDag builtDag;

    /** Build the terrain once, as it takes seconds. */
    @BeforeAll
    static void build() {
        sections = LodFixtures.terrain(COLUMNS);
        built = store(sections);
        built.rebuild();
        builtDag = built.snapshot();
    }

    /**
     * A store of terrain sections in one-section cells.
     *
     * @param sections The sections.
     * @return The store, not yet built.
     */
    private static LodStore store(List<LodMesh> sections) {
        final LodStore store = new LodStore(new double[3], SECTION, 1, STOP_AT, OPTIONS);
        for (LodMesh mesh : sections) {
            store.put(LodFixtures.position(mesh), mesh);
        }
        return store;
    }

    /** Cells meet without cracks in any cut, over several levels of cells. */
    @Test
    void testCellsMeetWithoutCracks() {
        assertTrue(built.cellCount() > 8, built.cellCount() + " cells");
        LodFixtures.assertCutsCrackFree(builtDag, COLUMNS);
        System.out.print(LodStats.report("cells", builtDag, List.of()));
    }

    /** A parent's error is at least each child's, and its sphere holds theirs, across cells. */
    @Test
    void testSaturatedAcrossCells() {
        LodFixtures.assertSaturated(builtDag);
    }

    /** Adding a section later and rebuilding gives what building with it from the start does. */
    @Test
    void testRebuildMatchesFresh() {
        final LodStore later = store(sections.subList(0, sections.size() - 1));
        later.rebuild();
        final LodMesh last = sections.getLast();
        later.put(LodFixtures.position(last), last);
        final List<LodStore.CellKey> rebuilt = later.rebuild();
        // Only the section's cell and the cells above it are rebuilt
        for (int i = 1; i < rebuilt.size(); ++i) {
            assertEquals(rebuilt.get(i - 1).level() + 1, rebuilt.get(i).level(), "" + rebuilt);
        }
        LodFixtures.assertSameBuild(builtDag, later.snapshot());
    }

    /** Building several cells at once gives exactly what building them one at a time does. */
    @Test
    void testCellsAtOnceMatchOneAtATime() {
        final LodStore serial =
                new LodStore(
                        new double[3],
                        SECTION,
                        1,
                        STOP_AT,
                        new DagBuilder.Options(0.5, false, 1, false, 12));
        final LodStore parallel =
                new LodStore(
                        new double[3],
                        SECTION,
                        1,
                        STOP_AT,
                        new DagBuilder.Options(0.5, false, 16, false, 12));
        assertEquals(1, serial.getCellsAtOnce());
        assertTrue(parallel.getCellsAtOnce() > 1, "" + parallel.getCellsAtOnce());
        for (LodMesh mesh : sections) {
            serial.put(LodFixtures.position(mesh), mesh);
            parallel.put(LodFixtures.position(mesh), mesh);
        }
        serial.rebuild();
        parallel.rebuild();
        assertEquals(List.copyOf(serial.cellKeys()), List.copyOf(parallel.cellKeys()));
        assertTrue(serial.cellKeys().stream().anyMatch(key -> key.level() > 0), "Parents built");
        LodFixtures.assertSameBuild(serial.snapshot(), parallel.snapshot());
    }

    /** Taking every section out leaves no cells. */
    @Test
    void testRemovingSectionsFreesCells() {
        final List<LodMesh> few = LodFixtures.terrain(2);
        final LodStore store = store(few);
        store.rebuild();
        assertTrue(store.cellCount() > 0);
        for (LodMesh mesh : few.subList(1, few.size())) {
            assertTrue(store.remove(LodFixtures.position(mesh)));
        }
        store.rebuild();
        assertEquals(1, store.cellCount(), "One section's cell is its own root");
        assertTrue(store.remove(LodFixtures.position(few.getFirst())));
        store.rebuild();
        assertEquals(0, store.cellCount());
        assertEquals(0, store.snapshot().clusters().size());
    }

    /** A limited rebuild takes the nearest cells first, and leaves parents until none is dirty. */
    @Test
    void testLimitedRebuildNearestFirst() {
        final LodStore store = store(sections);
        final double[] near = {0, 0, 0};
        LodStore.Rebuilt first = store.rebuild(2, near);
        assertEquals(2, first.built().size());
        for (LodStore.CellKey key : first.built()) {
            assertEquals(0, key.level());
            assertTrue(key.x() - LodStore.BIAS <= 1 && key.z() - LodStore.BIAS <= 1, "" + key);
        }
        assertTrue(store.isDirty());
        LodStore.Rebuilt last = first;
        // Each rebuild with work left builds a cell at least
        for (int i = 0; store.isDirty(); ++i) {
            assertTrue(i < built.cellCount(), "Still not done");
            last = store.rebuild(2, near);
        }
        assertTrue(last.built().stream().anyMatch(key -> key.level() > 0), "Parents come last");
        assertTrue(last.stale().isEmpty());
        LodFixtures.assertSameBuild(builtDag, store.snapshot());
    }

    /** Ancestors of a rebuilt cell whose parents wait are stale until they are rebuilt. */
    @Test
    void testStaleAncestors() {
        final LodStore store = store(sections);
        store.rebuild();
        final LodMesh a = sections.getFirst();
        final LodMesh b = sections.getLast();
        store.put(LodFixtures.position(a), a);
        store.put(LodFixtures.position(b), b);
        final LodStore.Rebuilt one = store.rebuild(1, a.getOrigin());
        assertEquals(1, one.built().size());
        assertFalse(one.stale().isEmpty());
        for (LodStore.CellKey key : one.stale()) {
            assertTrue(key.level() > 0);
            assertTrue(store.contains(key));
        }
        final LodStore.Rebuilt rest = store.rebuild(1, a.getOrigin());
        assertTrue(rest.stale().isEmpty());
        assertTrue(rest.built().containsAll(one.stale()), "Every stale cell is rebuilt");
    }

    /** Pieces, cell by cell, give every cluster the same parent as the flattened DAG. */
    @Test
    void testPiecesMatchSnapshot() {
        int id = 0;
        int leaves = 0;
        for (LodStore.CellKey key : built.cellKeys()) {
            for (LodStore.PieceCluster piece : built.piece(key)) {
                final LodDag.Cluster cluster = builtDag.clusters().get(id);
                assertArrayEquals(cluster.corners(), piece.body().corners(), "" + id);
                assertEquals(builtDag.parentError(id), piece.parentError(), 0, "" + id);
                assertArrayEquals(builtDag.parentBound(id), piece.parentBound(), 0, "" + id);
                assertEquals(builtDag.consumer(id) < 0, piece.parentCell() == null, "" + id);
                if (cluster.level() == 0) {
                    assertNotNull(piece.section());
                    ++leaves;
                }
                ++id;
            }
        }
        assertEquals(builtDag.clusters().size(), id);
        assertTrue(leaves > 0);
    }

    /** Clusters share a piece unit, their consuming group, exactly when the snapshot says so. */
    @Test
    void testUnitsMatchSnapshotGroups() {
        final Map<String, Integer> groupOfUnit = new HashMap<>();
        int id = 0;
        for (LodStore.CellKey key : built.cellKeys()) {
            for (LodStore.PieceCluster piece : built.piece(key)) {
                final String unit = piece.parentCell() + "/" + piece.parentGroup();
                final Integer group = groupOfUnit.putIfAbsent(unit, builtDag.consumer(id));
                assertEquals(
                        group == null ? builtDag.consumer(id) : group,
                        builtDag.consumer(id),
                        "Cluster " + id + " in unit " + unit);
                ++id;
            }
        }
        assertEquals(
                groupOfUnit.size(),
                new HashSet<>(groupOfUnit.values()).size(),
                "Each unit is one group");
    }
}
