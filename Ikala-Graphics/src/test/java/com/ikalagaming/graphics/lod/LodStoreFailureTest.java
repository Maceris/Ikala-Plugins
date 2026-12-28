package com.ikalagaming.graphics.lod;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** Tests for a store some of whose cells fail to build. */
class LodStoreFailureTest {

    /** Columns of terrain along x and z: more than one parent, so one can fail beside others. */
    private static final int COLUMNS = 4;

    /** Where cells are built nearest to. */
    private static final double[] NEAR = new double[3];

    /** The sections. */
    private List<LodMesh> sections;

    /** A store of them, not yet built. */
    private LodStore store;

    @BeforeEach
    void setUp() {
        sections = LodFixtures.terrain(COLUMNS);
        store = store();
    }

    /**
     * A store of the sections in one-section cells, not yet built. Its cells stop at one cluster,
     * so every parent of several has groups to build.
     *
     * @return The store.
     */
    private LodStore store() {
        final LodStore out =
                new LodStore(new double[3], LodFixtures.SECTION, 1, 1, LodFixtures.OPTIONS, null);
        for (LodMesh mesh : sections) {
            out.put(LodFixtures.position(mesh), mesh);
        }
        return out;
    }

    /**
     * Rebuild whatever may be, once.
     *
     * @return What was done.
     */
    private LodStore.Rebuilt rebuild() {
        return store.rebuild(Integer.MAX_VALUE, NEAR);
    }

    /**
     * Whether there is anything to build.
     *
     * @return True if there is.
     */
    private boolean hasWork() {
        return store.hasWork(key -> true, true);
    }

    /** Assert the store holds the DAG of one built from the same sections without a failure. */
    private void assertAsIfNothingFailed() {
        final LodStore expected = store();
        expected.rebuild();
        assertEquals(Set.copyOf(expected.cellKeys()), Set.copyOf(store.cellKeys()));
        final LodDag a = expected.snapshot();
        final LodDag b = store.snapshot();
        assertEquals(a.clusters().size(), b.clusters().size());
        assertEquals(a.groups().size(), b.groups().size());
        for (int i = 0; i < a.clusters().size(); ++i) {
            assertArrayEquals(a.clusters().get(i).corners(), b.clusters().get(i).corners());
            assertArrayEquals(a.clusters().get(i).materials(), b.clusters().get(i).materials());
            assertEquals(a.clusters().get(i).error(), b.clusters().get(i).error());
            assertEquals(a.consumer(i), b.consumer(i));
        }
    }

    /**
     * Add a top to a built cell that has a triangle but not how much of it is seen, so its parent
     * fails to build until the cell is built again.
     *
     * @param key The cell.
     */
    private void breakCell(LodStore.CellKey key) {
        final LodDag dag = store.built(key).dag();
        final LodDag.Cluster last = dag.clusters().getLast();
        dag.add(
                new LodDag.Cluster(
                        dag.clusters().size(),
                        last.level(),
                        last.corners(),
                        last.materials(),
                        new float[0],
                        last.attributes(),
                        last.error(),
                        last.bound(),
                        last.tight(),
                        -1,
                        -1));
    }

    /**
     * The section with the most triangles, whose cell's parent has the most to build.
     *
     * @return Its mesh.
     */
    private LodMesh largest() {
        return Collections.max(sections, Comparator.comparingInt(LodMesh::getTriangleCount));
    }

    /**
     * Build the level 0 cells, but not their parents.
     *
     * @return Their keys.
     */
    private List<LodStore.CellKey> buildLeaves() {
        store.rebuild(Integer.MAX_VALUE, NEAR, key -> true, false);
        return new ArrayList<>(store.cellKeys());
    }

    /** A cell that fails once doesn't lose the others, and is built by the next rebuild. */
    @Test
    void testFailedLeafIsBuiltLater() {
        final LodMesh mesh = sections.getFirst();
        final LodStore.CellKey bad = store.cellOf(LodFixtures.position(mesh));
        final int corner = mesh.triangles[0];
        mesh.triangles[0] = Integer.MAX_VALUE;
        final LodStore.Rebuilt first;
        try {
            first = rebuild();
        } finally {
            mesh.triangles[0] = corner;
        }
        assertEquals(1, first.failed().size());
        assertEquals(bad, first.failed().getFirst().key());
        assertTrue(first.failed().getFirst().retried());
        assertFalse(store.contains(bad));
        for (LodMesh other : sections.subList(1, sections.size())) {
            final LodStore.CellKey key = store.cellOf(LodFixtures.position(other));
            assertTrue(first.built().contains(key) && store.contains(key), "Built: " + key);
        }
        assertEquals(Set.of(bad), Set.copyOf(store.dirtyCells()));
        assertTrue(hasWork());

        final LodStore.Rebuilt second = rebuild();
        assertTrue(second.failed().isEmpty());
        assertTrue(second.built().contains(bad));
        assertFalse(hasWork());
        assertAsIfNothingFailed();
    }

    /** A cell that always fails is given up on, until a section in it is put in again. */
    @Test
    void testLeafIsGivenUpOn() {
        final LodMesh mesh = sections.getFirst();
        final LodStore.SectionPos position = LodFixtures.position(mesh);
        final LodStore.CellKey bad = store.cellOf(position);
        final int corner = mesh.triangles[0];
        mesh.triangles[0] = Integer.MAX_VALUE;
        try {
            for (int i = 1; i <= LodStore.MAX_ATTEMPTS; ++i) {
                assertTrue(hasWork(), "Tried " + i + " times");
                final LodStore.Failure failure = rebuild().failed().getFirst();
                assertEquals(bad, failure.key());
                assertEquals(i < LodStore.MAX_ATTEMPTS, failure.retried());
            }
            assertFalse(hasWork(), "Given up on");
        } finally {
            mesh.triangles[0] = corner;
        }
        store.put(position, mesh);
        assertTrue(rebuild().failed().isEmpty());
        assertAsIfNothingFailed();
    }

    /** The plain rebuild says a cell failed, once the others are built. */
    @Test
    void testPlainRebuildThrows() {
        final LodMesh mesh = sections.getFirst();
        final int corner = mesh.triangles[0];
        mesh.triangles[0] = Integer.MAX_VALUE;
        try {
            assertThrows(IllegalStateException.class, store::rebuild);
        } finally {
            mesh.triangles[0] = corner;
        }
        assertFalse(store.cellKeys().isEmpty());
        store.rebuild();
        assertAsIfNothingFailed();
    }

    /**
     * A parent that fails leaves its siblings and children built and everything above it waiting,
     * without going on forever, until what is under it changes.
     */
    @Test
    void testParentIsGivenUpOn() {
        final List<LodStore.CellKey> leaves = buildLeaves();
        final LodMesh largest = largest();
        final LodStore.CellKey bad = store.cellOf(LodFixtures.position(largest));
        final LodStore.CellKey parent = bad.parent();
        breakCell(bad);
        for (int i = 1; i <= LodStore.MAX_ATTEMPTS; ++i) {
            assertTrue(hasWork(), "Tried " + i + " times");
            final LodStore.Rebuilt rebuilt = rebuild();
            assertEquals(1, rebuilt.failed().size());
            final LodStore.Failure failure = rebuilt.failed().getFirst();
            assertEquals(parent, failure.key());
            assertEquals(i < LodStore.MAX_ATTEMPTS, failure.retried());
            assertTrue(rebuilt.removed().isEmpty());
        }
        assertFalse(hasWork(), "Given up on");
        assertFalse(store.contains(parent));
        for (LodStore.CellKey key : leaves) {
            assertTrue(store.contains(key));
            assertTrue(
                    key.parent().equals(parent) || store.contains(key.parent()),
                    "Built beside the one that failed: " + key.parent());
        }

        store.put(LodFixtures.position(largest), largest);
        assertTrue(hasWork());
        assertTrue(rebuild().failed().isEmpty());
        assertFalse(hasWork());
        assertAsIfNothingFailed();
    }

    /** A parent that fails to be built again stays as it was, and so does what is above it. */
    @Test
    void testFailedParentKeepsTheOldOne() {
        store.rebuild();
        final Set<LodStore.CellKey> before = Set.copyOf(store.cellKeys());
        final LodMesh largest = largest();
        final LodStore.CellKey bad = store.cellOf(LodFixtures.position(largest));
        final LodStore.Cell old = store.built(bad.parent());
        store.put(LodFixtures.position(largest), largest);
        store.rebuild(Integer.MAX_VALUE, NEAR, key -> true, false);
        breakCell(bad);
        final LodStore.Rebuilt rebuilt = rebuild();
        assertEquals(bad.parent(), rebuilt.failed().getFirst().key());
        assertTrue(rebuilt.stale().contains(bad.parent()));
        assertEquals(before, Set.copyOf(store.cellKeys()));
        assertEquals(old, store.built(bad.parent()));

        store.put(LodFixtures.position(largest), largest);
        assertTrue(rebuild().failed().isEmpty());
        assertAsIfNothingFailed();
    }
}
