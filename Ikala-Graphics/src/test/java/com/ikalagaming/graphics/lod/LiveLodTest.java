package com.ikalagaming.graphics.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.benchmark.SyntheticTerrain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Tests for keeping the level of detail of a changing world, built batch by batch. */
@Tag("slow")
class LiveLodTest {

    /** The section size, in units. */
    private static final int SECTION = SyntheticTerrain.SECTION;

    /** Options for a test build, on two threads. */
    private static final DagBuilder.Options OPTIONS =
            new DagBuilder.Options(0.5, false, 2, false, 0);

    /** More steps than any test's world needs, each building a batch. */
    private static final int MAX_STEPS = 1000;

    /** A live world whose batches are kept, built by stepping. */
    private static final class Kept {
        /** The batches, in order. */
        final List<LiveLod.Batch> batches = new ArrayList<>();

        /** The world. */
        final LiveLod live = new LiveLod(new double[3], SECTION, 1, OPTIONS, batches::add);

        /** The time its changes are made at, in nanoseconds. */
        long now;

        /** A world whose cells are built as soon as they change. */
        Kept() {
            this(0);
        }

        /**
         * A world whose cells wait for their sections to settle.
         *
         * @param settleNanos How long they wait.
         */
        Kept(long settleNanos) {
            live.setSettleNanos(settleNanos);
            live.setClock(() -> now);
        }

        /** The cells the batches leave, with their piece sizes. */
        final Map<LodStore.CellKey, Integer> cells = new TreeMap<>();

        /** The newest generation each section is shown at. */
        final Map<LodStore.SectionPos, Long> covered = new TreeMap<>();

        /** Each cell's own clusters as the batches told them, consumers and all, by local id. */
        final Map<LodStore.CellKey, Map<Integer, LodStore.PieceCluster>> told = new HashMap<>();

        /**
         * Step until there is nothing left to build, applying each batch.
         *
         * @return The batches built.
         */
        List<LiveLod.Batch> settle() {
            final int from = batches.size();
            // Each step publishes one batch
            int steps = 0;
            while (live.step()) {
                assertTrue(++steps < MAX_STEPS, "It never runs out of work");
            }
            final List<LiveLod.Batch> out = batches.subList(from, batches.size());
            for (LiveLod.Batch batch : out) {
                batch.removed().forEach(cells::remove);
                batch.removed().forEach(told::remove);
                for (LiveLod.Piece piece : batch.added()) {
                    assertEquals(piece.clusters().size(), piece.meshes().size());
                    cells.put(piece.key(), piece.clusters().size());
                    final Map<Integer, LodStore.PieceCluster> own = new HashMap<>();
                    piece.clusters().forEach(cluster -> own.put(cluster.local(), cluster));
                    told.put(piece.key(), own);
                }
                for (LiveLod.Piece tops : batch.tops()) {
                    for (LodStore.PieceCluster cluster : tops.clusters()) {
                        told.get(tops.key()).put(cluster.local(), cluster);
                    }
                }
                covered.putAll(batch.covered());
            }
            return out;
        }

        /**
         * Check that the batches told every cell's clusters' consumers as the store has them now:
         * no top whose consumer changed was left out.
         */
        void assertToldAsStored() {
            final LodStore store = live.store();
            assertEquals(store.cellKeys(), told.keySet());
            for (LodStore.CellKey key : store.cellKeys()) {
                for (LodStore.PieceCluster cluster : store.piece(key)) {
                    final LodStore.PieceCluster said = told.get(key).get(cluster.local());
                    assertTrue(
                            cluster.sameConsumer(said),
                            key + " cluster " + cluster.local() + " was told another consumer");
                }
            }
        }
    }

    /**
     * Put sections in at a generation.
     *
     * @param kept The world.
     * @param sections The sections.
     * @param generation Their generation.
     */
    private static void putAll(Kept kept, List<LodMesh> sections, long generation) {
        for (LodMesh mesh : sections) {
            kept.live.put(LodFixtures.position(mesh), mesh, generation);
        }
    }

    /** Loading builds near cells in batches, then their parents, ending with every cell. */
    @Test
    void testLoadEndsWithAllCells() {
        final List<LodMesh> sections = LodFixtures.terrain(4);
        final Kept kept = new Kept();
        putAll(kept, sections, 1);
        final List<LiveLod.Batch> batches = kept.settle();
        assertTrue(batches.size() > 1, batches.size() + " batches");
        final LiveLod.Batch last = batches.getLast();
        assertTrue(last.stale().isEmpty());
        assertTrue(last.added().stream().anyMatch(piece -> piece.key().level() > 0));
        int clusters = 0;
        for (int size : kept.cells.values()) {
            clusters += size;
        }
        assertEquals(kept.live.snapshot().clusters().size(), clusters);
        for (LodMesh mesh : sections) {
            assertEquals(1L, kept.covered.get(LodFixtures.position(mesh)));
        }
    }

    /** An edit comes back as one batch with its cell and every cell above it. */
    @Test
    void testEditIsOneChain() {
        final List<LodMesh> sections = LodFixtures.terrain(4);
        final Kept kept = new Kept();
        putAll(kept, sections, 1);
        kept.settle();
        final LodMesh edited = sections.get(sections.size() / 2);
        kept.live.put(LodFixtures.position(edited), edited, 2);
        final List<LiveLod.Batch> batches = kept.settle();
        assertEquals(1, batches.size());
        final LiveLod.Batch batch = batches.getFirst();
        assertTrue(batch.stale().isEmpty());
        final List<LiveLod.Piece> added = batch.added();
        for (int i = 0; i < added.size(); ++i) {
            assertEquals(i, added.get(i).key().level(), "One cell per level, bottom up");
        }
        assertEquals(2L, batch.covered().get(LodFixtures.position(edited)));
        assertFalse(batch.tops().isEmpty(), "Untouched cells' tops get their new parents");
    }

    /**
     * Batches send only the tops whose consumer changed, yet every consumer comes out as stored,
     * through loading, an edit and taking a corner out; and fewer than every cell's tops.
     */
    @Test
    void testOnlyChangedTopsAreSent() {
        final List<LodMesh> sections = LodFixtures.terrain(4);
        final Kept kept = new Kept();
        putAll(kept, sections, 1);
        kept.settle();
        kept.assertToldAsStored();

        final LodMesh edited = sections.get(sections.size() / 2);
        kept.live.put(LodFixtures.position(edited), edited, 2);
        final List<LiveLod.Batch> batches = kept.settle();
        kept.assertToldAsStored();
        int sent = 0;
        for (LiveLod.Batch batch : batches) {
            for (LiveLod.Piece piece : batch.tops()) {
                sent += piece.clusters().size();
            }
        }
        int tops = 0;
        for (LodStore.CellKey key : kept.live.store().cellKeys()) {
            for (LodStore.PieceCluster cluster : kept.live.store().piece(key)) {
                tops += cluster.parentCell() == null || !cluster.parentCell().equals(key) ? 1 : 0;
            }
        }
        assertTrue(sent < tops, sent + " tops sent of " + tops);

        // A corner of sections out, so cells and parents above them go or are rebuilt
        long generation = 3;
        for (LodMesh mesh : sections) {
            final LodStore.SectionPos at = LodFixtures.position(mesh);
            if (at.x() < 2 && at.z() < 2) {
                kept.live.remove(at, generation++);
            }
        }
        kept.settle();
        kept.assertToldAsStored();
    }

    /** Many edits to a section before a build come back as one, at the newest generation. */
    @Test
    void testRapidEditsCoalesce() {
        final List<LodMesh> sections = LodFixtures.terrain(2);
        final Kept kept = new Kept();
        putAll(kept, sections, 1);
        kept.settle();
        final LodMesh edited = sections.getFirst();
        for (long generation = 2; generation <= 5; ++generation) {
            kept.live.put(LodFixtures.position(edited), edited, generation);
        }
        // An older change arriving late is ignored
        kept.live.put(LodFixtures.position(edited), edited, 3);
        final List<LiveLod.Batch> batches = kept.settle();
        assertEquals(1, batches.size());
        assertEquals(5L, batches.getFirst().covered().get(LodFixtures.position(edited)));
    }

    /**
     * Loading cells wait until their sections settle, even the observer's, and parents wait for
     * all; afterwards an edit to the observer's cell is built at once and one elsewhere waits.
     */
    @Test
    void testCellsWaitToSettle() {
        final List<LodMesh> sections = LodFixtures.terrain(4);
        final Kept kept = new Kept(LiveLod.SETTLE_NANOS);
        final LodMesh own = sections.getFirst();
        final double[] corner = own.getOrigin();
        kept.live.setNear(corner[0] + 1, corner[1] + 1, corner[2] + 1);
        putAll(kept, sections, 1);
        assertTrue(kept.settle().isEmpty(), "Nothing is built while sections arrive");
        kept.now += LiveLod.SETTLE_NANOS - 1;
        assertTrue(kept.settle().isEmpty(), "Nothing has settled yet");
        kept.now += 1;
        final List<LiveLod.Batch> loaded = kept.settle();
        assertFalse(loaded.isEmpty());
        assertTrue(loaded.getLast().stale().isEmpty());
        for (LodMesh mesh : sections) {
            assertEquals(1L, kept.covered.get(LodFixtures.position(mesh)));
        }
        // An edit in the observer's cell is built at once, with its chain
        kept.live.put(LodFixtures.position(own), own, 2);
        final List<LiveLod.Batch> near = kept.settle();
        assertEquals(1, near.size());
        assertEquals(
                kept.live.cellOf(LodFixtures.position(own)),
                near.getFirst().added().getFirst().key());
        assertEquals(2L, kept.covered.get(LodFixtures.position(own)));
        // One elsewhere waits for its section to settle
        final LodMesh edited = sections.getLast();
        kept.live.put(LodFixtures.position(edited), edited, 2);
        assertTrue(kept.settle().isEmpty());
        kept.now += LiveLod.SETTLE_NANOS;
        assertEquals(1, kept.settle().size());
        assertEquals(2L, kept.covered.get(LodFixtures.position(edited)));
    }

    /** A cell waits for a bake on the way however long it takes, and not for one abandoned. */
    @Test
    void testCellsWaitForExpectedBakes() {
        final List<LodMesh> sections = LodFixtures.terrain(2);
        final Kept kept = new Kept(LiveLod.SETTLE_NANOS);
        final LodMesh late = sections.getFirst();
        final LodMesh failed = sections.getLast();
        kept.live.expect(LodFixtures.position(late), 1);
        kept.live.expect(LodFixtures.position(failed), 1);
        for (LodMesh mesh : sections) {
            if (mesh != late && mesh != failed) {
                kept.live.put(LodFixtures.position(mesh), mesh, 1);
            }
        }
        kept.now += 10 * LiveLod.SETTLE_NANOS;
        final List<LiveLod.Batch> early = kept.settle();
        for (LiveLod.Batch batch : early) {
            for (LiveLod.Piece piece : batch.added()) {
                // Parents elsewhere may be built, but none over a cell still waiting
                assertFalse(
                        isAbove(piece.key(), kept.live.cellOf(LodFixtures.position(late))),
                        "No parent over a cell waiting for a bake: " + piece.key());
                assertFalse(
                        isAbove(piece.key(), kept.live.cellOf(LodFixtures.position(failed))),
                        "No parent over a cell waiting for a bake: " + piece.key());
            }
        }
        kept.live.abandon(LodFixtures.position(failed), 1);
        kept.live.put(LodFixtures.position(late), late, 1);
        kept.now += LiveLod.SETTLE_NANOS;
        kept.settle();
        assertEquals(1L, kept.covered.get(LodFixtures.position(late)));
        assertTrue(kept.cells.containsKey(kept.live.cellOf(LodFixtures.position(late))));
        assertTrue(kept.cells.keySet().stream().anyMatch(key -> key.level() > 0));
    }

    /**
     * Whether a cell is a level 0 cell or one of the cells above it.
     *
     * @param key The cell.
     * @param cell The level 0 cell.
     * @return True if it is that cell or above it.
     */
    private static boolean isAbove(LodStore.CellKey key, LodStore.CellKey cell) {
        for (LodStore.CellKey up = cell; up.level() <= key.level(); up = up.parent()) {
            if (up.equals(key)) {
                return true;
            }
        }
        return false;
    }

    /** Sections taken out before their cell was ever built are covered all the same. */
    @Test
    void testRemovalsBeforeTheFirstBuildAreCovered() {
        final List<LodMesh> sections = LodFixtures.terrain(2);
        final Kept kept = new Kept(LiveLod.SETTLE_NANOS);
        final LodStore.SectionPos gone = LodFixtures.position(sections.getFirst());
        kept.live.put(gone, sections.getFirst(), 1);
        // Taken out while its cell still settles, so the cell is never built
        kept.settle();
        kept.live.remove(gone, 2);
        kept.now += 10 * LiveLod.SETTLE_NANOS;
        kept.settle();
        assertEquals(2L, kept.covered.get(gone));
        assertFalse(kept.cells.containsKey(kept.live.cellOf(gone)));
    }

    /** Taking sections out is covered once their cells are rebuilt, or at once if never in. */
    @Test
    void testRemovalsAreCovered() {
        final List<LodMesh> sections = LodFixtures.terrain(2);
        final Kept kept = new Kept();
        putAll(kept, sections, 1);
        kept.settle();
        final LodStore.SectionPos gone = LodFixtures.position(sections.getFirst());
        kept.live.remove(gone, 2);
        final LodStore.SectionPos never = new LodStore.SectionPos(100, 100, 100);
        kept.live.remove(never, 7);
        kept.settle();
        assertEquals(2L, kept.covered.get(gone));
        assertEquals(7L, kept.covered.get(never));
    }
}
