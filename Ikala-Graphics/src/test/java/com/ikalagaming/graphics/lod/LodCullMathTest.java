package com.ikalagaming.graphics.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.vulkan.LodCullMath;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.IntPredicate;

/** Tests for the cut the GPU picks, against the CPU's. */
@Tag("slow")
class LodCullMathTest {

    /** How many random views to compare. */
    private static final int VIEWS = 200;

    /** How close, relative to the threshold, a projected error must be to go either way. */
    private static final double ROUNDING = 1e-4;

    /** A single DAG of terrain. */
    private static LodDag single;

    /** The same terrain in a store of region cells, one section each, built. */
    private static LodStore store;

    /** What the store flattens to. */
    private static LodDag cells;

    /** The store's clusters as the renderer packs them. */
    private static Streamed streamed;

    /** Build the DAGs once. */
    @BeforeAll
    static void build() {
        final List<LodMesh> sections = LodFixtures.terrain(2);
        single = DagBuilder.build(sections, LodFixtures.OPTIONS);
        store = LodFixtures.store(sections, null);
        store.rebuild();
        cells = store.snapshot();
        streamed = streamed();
    }

    /** A packed entry holds the cluster's spheres and errors as floats. */
    @Test
    void testPackingRoundTrips() {
        final ByteBuffer out =
                ByteBuffer.allocate(LodCullMath.CLUSTER_ENTRY_SIZE).order(ByteOrder.nativeOrder());
        int roots = 0;
        for (LodDag.Cluster cluster : single.clusters()) {
            out.position(0);
            LodCullMath.putCluster(out, single, cluster.id(), LodCullMath.NO_MESH, 7);
            assertSphere(
                    cluster.tight(), LodCullMath.sphere(out, LodCullMath.CLUSTER_TIGHT_OFFSET));
            assertSphere(
                    cluster.bound(), LodCullMath.sphere(out, LodCullMath.CLUSTER_BOUND_OFFSET));
            assertSphere(
                    single.parentBound(cluster.id()),
                    LodCullMath.sphere(out, LodCullMath.CLUSTER_PARENT_BOUND_OFFSET));
            assertEquals((float) cluster.error(), out.getFloat(LodCullMath.CLUSTER_INFO_OFFSET), 0);
            final float parent = out.getFloat(LodCullMath.CLUSTER_INFO_OFFSET + Integer.BYTES);
            if (single.consumer(cluster.id()) < 0) {
                assertEquals(Float.POSITIVE_INFINITY, parent);
                ++roots;
            } else {
                assertEquals((float) single.parentError(cluster.id()), parent, 0);
            }
            assertEquals(
                    LodCullMath.NO_MESH,
                    out.getInt(LodCullMath.CLUSTER_INFO_OFFSET + 2 * Integer.BYTES));
            assertEquals(7, out.getInt(LodCullMath.CLUSTER_INFO_OFFSET + 3 * Integer.BYTES));
        }
        assertTrue(roots > 0);
    }

    /**
     * Check a packed sphere.
     *
     * @param expected The sphere in doubles.
     * @param actual The packed one.
     */
    private static void assertSphere(double[] expected, float[] actual) {
        for (int i = 0; i < actual.length; ++i) {
            assertEquals((float) expected[i], actual[i], 0);
        }
    }

    /** The float cut agrees with the CPU's, but for clusters within rounding of the threshold. */
    @Test
    void testAgreesWithCpuCut() {
        assertAgrees(single, 2);
        assertAgrees(cells, 2);
    }

    /**
     * Compare cuts from random views, failing on any disagreement not explained by rounding.
     *
     * @param dag The DAG.
     * @param columns Columns of sections it covers.
     */
    private static void assertAgrees(LodDag dag, int columns) {
        final double size = columns * LodFixtures.SECTION;
        final Random random = new Random(7);
        int compared = 0;
        int rounded = 0;
        for (int v = 0; v < VIEWS; ++v) {
            final LodCut.View view = LodFixtures.viewAround(random, size);
            final double threshold = 0.25 + random.nextDouble() * 16;
            final boolean[] cpu = LodCut.select(dag, view, threshold);
            final boolean[] gpu = LodCullMath.select(dag, view, threshold);
            for (int i = 0; i < cpu.length; ++i) {
                ++compared;
                if (cpu[i] == gpu[i]) {
                    continue;
                }
                ++rounded;
                assertTrue(
                        nearThreshold(dag, i, view, threshold),
                        "Cluster " + i + " differs in view " + v + " away from the threshold");
            }
        }
        System.out.printf(
                "%d of %d cluster choices went the other way by rounding%n", rounded, compared);
    }

    /** No float cut has cracks or overlaps, so every leaf-to-root path switches once. */
    @Test
    void testFloatCutsAreCrackFree() {
        assertCrackFree(single, 2);
        assertCrackFree(cells, 2);
    }

    /**
     * Check random float cuts for cracks.
     *
     * @param dag The DAG.
     * @param columns Columns of sections it covers.
     */
    private static void assertCrackFree(LodDag dag, int columns) {
        final double size = columns * LodFixtures.SECTION;
        final CrackCheck check = new CrackCheck(dag);
        final Random random = new Random(99);
        for (int v = 0; v < VIEWS; ++v) {
            final LodCut.View view = LodFixtures.viewAround(random, size);
            final double threshold = 0.25 + random.nextDouble() * 16;
            LodFixtures.assertCrackFree(
                    check, LodCullMath.select(dag, view, threshold), "View " + v);
        }
    }

    /**
     * Whether a cluster's own or parent error projects to within rounding of the threshold.
     *
     * @param dag The DAG.
     * @param cluster The cluster.
     * @param view The view.
     * @param threshold The threshold.
     * @return True if rounding could tip it.
     */
    private static boolean nearThreshold(
            LodDag dag, int cluster, LodCut.View view, double threshold) {
        final double[] eye = {
            view.x() - dag.getOrigin()[0],
            view.y() - dag.getOrigin()[1],
            view.z() - dag.getOrigin()[2]
        };
        final double own =
                LodCut.projected(
                        dag.clusters().get(cluster).error(),
                        dag.clusters().get(cluster).bound(),
                        eye,
                        view.pixelsPerUnit());
        final double parent =
                LodCut.projected(
                        dag.parentError(cluster),
                        dag.parentBound(cluster),
                        eye,
                        view.pixelsPerUnit());
        return Math.abs(own - threshold) <= ROUNDING * threshold
                || Math.abs(parent - threshold) <= ROUNDING * threshold;
    }

    /**
     * With a section hidden and its cell and those above it stale, cuts have no cracks or overlaps
     * but the hole where the section was, which the section fills by drawing itself.
     */
    @Test
    void testOverrideLeavesOnlyTheSectionsHole() {
        final LodStore.SectionPos section = streamed.sectionSlots().keySet().iterator().next();
        final int[] flags = new int[streamed.cellSlots().size()];
        for (LodStore.CellKey key = store.cellOf(section);
                store.contains(key);
                key = key.parent()) {
            flags[streamed.cellSlots().get(key)] = LodCullMath.FLAG_STALE;
        }
        final int hiddenSlot = streamed.sectionSlots().get(section);
        final int[] hidden = bits(streamed.sectionSlots().size(), slot -> slot == hiddenSlot);
        final int[] everyUnit = bits(streamed.units().size(), unit -> true);

        final CrackCheck check = new CrackCheck(cells);
        final Random random = new Random(3);
        int holeEdges = 0;
        for (int v = 0; v < VIEWS; ++v) {
            final LodCut.View view = LodFixtures.viewAround(random, 2 * LodFixtures.SECTION);
            final double threshold = 0.25 + random.nextDouble() * 16;
            final CrackCheck.Result result =
                    check.check(streamed.select(view, threshold, flags, hidden, everyUnit));
            assertTrue(result.overdrawnEdges().isEmpty(), "View " + v + " draws an edge twice");
            for (Grouping.Edge edge : result.openEdges()) {
                assertTrue(
                        isInSection(edge.a(), section) && isInSection(edge.b(), section),
                        "View " + v + " has a crack away from the hidden section: " + edge);
                ++holeEdges;
            }
        }
        assertTrue(holeEdges > 0, "The hidden section leaves a hole");
    }

    /**
     * Whether a corner is in or on a section's box.
     *
     * @param corner The corner.
     * @param section The section.
     * @return True if it is.
     */
    private static boolean isInSection(Grouping.Corner corner, LodStore.SectionPos section) {
        final int[] min = {section.x(), section.y(), section.z()};
        final float[] at = {
            Float.intBitsToFloat(corner.x()),
            Float.intBitsToFloat(corner.y()),
            Float.intBitsToFloat(corner.z())
        };
        for (int axis = 0; axis < at.length; ++axis) {
            if (at[axis] < min[axis] * LodFixtures.SECTION
                    || at[axis] > (min[axis] + 1) * LodFixtures.SECTION) {
                return false;
            }
        }
        return true;
    }

    /**
     * The store's clusters packed with their places and streaming units, in snapshot order, as the
     * renderer packs them, with the units for {@link LodResidency}.
     *
     * @param entries The packed entries.
     * @param units The units, by slot.
     * @param cellSlots Each cell's slot.
     * @param sectionSlots Each section's slot.
     */
    private record Streamed(
            ByteBuffer entries,
            List<LodResidency.Unit> units,
            Map<LodStore.CellKey, Integer> cellSlots,
            Map<LodStore.SectionPos, Integer> sectionSlots) {

        /**
         * The cut from a view.
         *
         * @param view The view.
         * @param threshold The most error, in pixels.
         * @param flags Each cell's flags.
         * @param hidden The hidden sections, as bits.
         * @param shown The shown units, as bits.
         * @return Whether each cluster is drawn.
         */
        boolean[] select(
                LodCut.View view, double threshold, int[] flags, int[] hidden, int[] shown) {
            return LodCullMath.select(
                    entries,
                    cells.clusters().size(),
                    cells.getOrigin(),
                    view,
                    threshold,
                    flags,
                    hidden,
                    shown);
        }

        /**
         * The cut from a view with no cell stale and no section hidden.
         *
         * @param view The view.
         * @param threshold The most error, in pixels.
         * @param residency Which units are shown.
         * @return Whether each cluster is drawn.
         */
        boolean[] select(LodCut.View view, double threshold, LodResidency residency) {
            return select(
                    view,
                    threshold,
                    new int[cellSlots.size()],
                    new int[0],
                    bits(residency.size(), residency::isShown));
        }
    }

    /**
     * Pack the store's clusters with their units: the group consuming each cluster, or the root
     * unit, and the unit its producer group consumed.
     *
     * @return The entries, units and slots.
     */
    private static Streamed streamed() {
        final Map<LodStore.CellKey, Integer> cellSlots = new HashMap<>();
        for (LodStore.CellKey key : store.cellKeys()) {
            cellSlots.put(key, cellSlots.size());
        }
        final Map<LodStore.SectionPos, Integer> sectionSlots = new LinkedHashMap<>();
        record Key(LodStore.CellKey cell, int group) {}
        final Map<Key, Integer> slots = new HashMap<>();
        final List<double[]> bounds = new ArrayList<>();
        final List<Double> errors = new ArrayList<>();
        final List<Set<Integer>> parents = new ArrayList<>();
        final List<Integer> own = new ArrayList<>();
        for (LodStore.CellKey key : store.cellKeys()) {
            for (LodStore.PieceCluster piece : store.piece(key)) {
                final Key unit =
                        piece.parentCell() == null
                                ? new Key(null, -1)
                                : new Key(piece.parentCell(), piece.parentGroup());
                if (!slots.containsKey(unit)) {
                    slots.put(unit, slots.size());
                    bounds.add(piece.parentBound());
                    errors.add(piece.parentError());
                    parents.add(new HashSet<>());
                }
                own.add(slots.get(unit));
            }
        }
        final ByteBuffer entries =
                ByteBuffer.allocate(own.size() * LodCullMath.CLUSTER_ENTRY_SIZE)
                        .order(ByteOrder.nativeOrder());
        int at = 0;
        for (LodStore.CellKey key : store.cellKeys()) {
            for (LodStore.PieceCluster piece : store.piece(key)) {
                final int producer = piece.info().producer();
                final Integer child = producer < 0 ? null : slots.get(new Key(key, producer));
                if (child != null) {
                    parents.get(child).add(own.get(at));
                }
                entries.position(at * LodCullMath.CLUSTER_ENTRY_SIZE);
                LodCullMath.putCluster(
                        entries,
                        piece.info(),
                        piece.parentError(),
                        piece.parentBound(),
                        0,
                        0,
                        new LodCullMath.Place(
                                0,
                                cellSlots.get(key),
                                piece.parentCell() == null
                                        ? LodCullMath.NONE
                                        : cellSlots.get(piece.parentCell()),
                                piece.section() == null
                                        ? LodCullMath.NONE
                                        : sectionSlots.computeIfAbsent(
                                                piece.section(), k -> sectionSlots.size()),
                                own.get(at),
                                child == null ? LodCullMath.NONE : child,
                                piece.info().level()),
                        0);
                ++at;
            }
        }
        final List<LodResidency.Unit> units = new ArrayList<>();
        for (int u = 0; u < slots.size(); ++u) {
            units.add(
                    new LodResidency.Unit(
                            errors.get(u),
                            bounds.get(u),
                            1,
                            parents.get(u).stream().mapToInt(Integer::intValue).toArray()));
        }
        return new Streamed(entries, units, cellSlots, sectionSlots);
    }

    /**
     * A bit set.
     *
     * @param size How many bits.
     * @param set Which are set.
     * @return The words.
     */
    private static int[] bits(int size, IntPredicate set) {
        final int[] words = new int[size / LodCullMath.BITS_PER_WORD + 1];
        for (int i = 0; i < size; ++i) {
            if (set.test(i)) {
                words[i / LodCullMath.BITS_PER_WORD] |= 1 << (i % LodCullMath.BITS_PER_WORD);
            }
        }
        return words;
    }

    /**
     * With any upward-closed set of units on the GPU, cuts have no cracks or overlaps. Also with
     * every cell stale, as while a section near the observer waits for its cell to catch up: the
     * clusters above the leaves still stand in for children that aren't there, or every place whose
     * leaves weren't on the GPU would go undrawn.
     *
     * @param cellFlags Every cell's flags.
     */
    @ParameterizedTest
    @ValueSource(ints = {0, LodCullMath.FLAG_STALE})
    void testPartialResidencyIsCrackFree(int cellFlags) {
        final int[] flags = new int[streamed.cellSlots().size()];
        Arrays.fill(flags, cellFlags);
        final CrackCheck check = new CrackCheck(cells);
        final Random random = new Random(11);
        int partial = 0;
        for (int v = 0; v < VIEWS; ++v) {
            final boolean[] loaded = new boolean[streamed.units().size()];
            for (int u = 0; u < loaded.length; ++u) {
                loaded[u] = random.nextDouble() < 0.7;
            }
            final LodResidency residency = new LodResidency(streamed.units(), loaded);
            final LodCut.View view = LodFixtures.viewAround(random, 2 * LodFixtures.SECTION);
            final double threshold = 0.25 + random.nextDouble() * 16;
            final int[] shown = bits(residency.size(), residency::isShown);
            LodFixtures.assertCrackFree(
                    check, streamed.select(view, threshold, flags, new int[0], shown), "View " + v);
            partial += residency.shownCount() < residency.size() ? 1 : 0;
        }
        assertTrue(partial > 0, "Some views had units missing");
    }

    /**
     * With the units wanted at half the threshold on the GPU, the cut is the one with everything
     * there, from the same eye and from one moved a little.
     */
    @Test
    void testWantedUnitsGiveTheFullCut() {
        final CrackCheck check = new CrackCheck(cells);
        final Random random = new Random(5);
        int fewer = 0;
        for (int v = 0; v < VIEWS; ++v) {
            // Near and far, so some views leave the finer units out
            final LodCut.View view =
                    LodFixtures.viewAround(random, (1 + v % 4) * 8 * LodFixtures.SECTION);
            final double threshold = 0.25 + random.nextDouble() * 16;
            final boolean[] all = new boolean[streamed.units().size()];
            Arrays.fill(all, true);
            final LodResidency planner = new LodResidency(streamed.units(), all);
            final double[] eye = {
                view.x() - cells.getOrigin()[0],
                view.y() - cells.getOrigin()[1],
                view.z() - cells.getOrigin()[2]
            };
            planner.update(eye, view.pixelsPerUnit(), threshold, 0, true);
            final boolean[] wanted = new boolean[all.length];
            int count = 0;
            for (int u = 0; u < wanted.length; ++u) {
                wanted[u] = planner.isWanted(u);
                count += wanted[u] ? 1 : 0;
            }
            fewer += count < wanted.length ? 1 : 0;
            final LodResidency residency = new LodResidency(streamed.units(), wanted);
            final boolean[] full = LodCut.select(cells, view, threshold);
            final boolean[] drawn = streamed.select(view, threshold, residency);
            for (int i = 0; i < full.length; ++i) {
                assertTrue(
                        full[i] == drawn[i] || nearThreshold(cells, i, view, threshold),
                        "Cluster " + i + " differs in view " + v);
            }
            // A step to the side, before the residency catches up
            final LodCut.View moved =
                    new LodCut.View(view.x() + 2, view.y(), view.z() + 2, view.pixelsPerUnit());
            LodFixtures.assertCrackFree(
                    check, streamed.select(moved, threshold, residency), "Moved view " + v);
        }
        assertTrue(fewer > 0, "Some views want fewer than every unit");
    }
}
