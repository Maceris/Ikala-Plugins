package com.ikalagaming.converter.workbench;

import com.ikalagaming.converter.modelgraph.export.Glb;
import com.ikalagaming.converter.modelgraph.field.Aabb;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.mesh.FieldMesher;
import com.ikalagaming.converter.modelgraph.recipe.Geometry;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.PartNodes;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.ui.graph.model.Graph;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.annotation.Nullable;

/**
 * Evaluates a graph that makes a character part on a background thread, since meshing a field can
 * take seconds: the part, each node's value and picture, and the guides drawn with it in the 3D
 * view, the mannequin's slots, clothing forms and seam rings from its reference. The render thread
 * asks for a graph after each edit and takes the newest result when it is done; edits made while
 * one runs are evaluated after it, the newest only.
 */
@Slf4j
public final class PartPreview {
    /**
     * The finest spacing fields are meshed at for the quick preview, in meters, which also leaves
     * out finer boxes; the full detail is what partgen gets.
     */
    static final double PREVIEW_SPACING = 0.004;

    /** How many cells across a field node's picture is meshed with, along its longest side. */
    static final int PICTURE_CELLS = 24;

    /** A mannequin slot's edges. */
    static final int SLOT_COLOR = Color.rgba(0.55f, 0.65f, 0.8f, 0.35f);

    /** A clothing form's edges. */
    static final int FORM_COLOR = Color.rgba(0.4f, 0.85f, 0.5f, 0.35f);

    /** A seam ring. */
    static final int SEAM_COLOR = Color.rgba(1.0f, 0.6f, 0.15f, 1.0f);

    /** The most guide lines drawn; past it, a reference shows only its seam rings. */
    static final int MAX_GUIDE_LINES = 12_000;

    /**
     * A graph to evaluate.
     *
     * @param graph A copy of it, which nothing else changes.
     * @param changes The history change it is from.
     * @param folder The folder its files are relative to.
     * @param full Whether to mesh at full detail, rather than the quick preview.
     */
    private record Job(Graph graph, long changes, Path folder, boolean full) {}

    /**
     * Lines drawn with a part, from its reference.
     *
     * @param file The reference.
     * @param stamp When it was changed and its size, to know when to read it again.
     * @param lines The lines, start and end x, y, z each.
     * @param colors Each line's color.
     */
    public record Guides(@NonNull Path file, @NonNull String stamp, float[] lines, int[] colors) {}

    /**
     * What an evaluation made.
     *
     * @param changes The history change it is from.
     * @param full Whether it was meshed at full detail.
     * @param part The part, or null if the graph failed.
     * @param problem Why it failed, or empty.
     * @param errors Each failed node's problem.
     * @param values Each node's value.
     * @param pictures New pictures for nodes whose values changed, linear RGBA by node, each {@link
     *     SwatchAtlas#CELL} square; a node mapped to null has none.
     * @param guides The reference's lines, or null for none.
     * @param millis How long it took.
     */
    public record Result(
            long changes,
            boolean full,
            @Nullable ModelEvaluator.PartModel part,
            @NonNull String problem,
            @NonNull Map<String, String> errors,
            @NonNull Map<String, Geometry> values,
            @NonNull Map<String, float[]> pictures,
            @Nullable Guides guides,
            long millis) {}

    /** Where evaluations run. */
    private final Executor background;

    /** Evaluates graphs; the background thread's only. */
    private final ModelEvaluator evaluator;

    /** What each node's picture was drawn from; the background thread's only. */
    private final Map<String, Geometry> drawn = new IdentityHashMap<>();

    /** The guides read last; the background thread's only. */
    private @Nullable Guides guides;

    /** The graph waiting to be evaluated, the newest asked for. */
    private final AtomicReference<Job> pending = new AtomicReference<>();

    /** Whether an evaluation is running or queued. */
    private final AtomicBoolean running = new AtomicBoolean();

    /** The newest result not taken yet. */
    private final AtomicReference<Result> done = new AtomicReference<>();

    /** The change last asked for, on the render thread. */
    private long asked = -1;

    /** Whether the last asked for was at full detail, on the render thread. */
    private boolean askedFull;

    /**
     * Set up the preview.
     *
     * @param library The node types.
     * @param background Where evaluations run.
     */
    PartPreview(@NonNull ModelLibrary library, @NonNull Executor background) {
        this.background = background;
        evaluator = new ModelEvaluator(library);
    }

    /**
     * Ask for a graph to be evaluated, unless it was already asked for. Render thread.
     *
     * @param graph The graph, copied now.
     * @param changes Its history change.
     * @param folder The folder its files are relative to.
     * @param full Whether to mesh at full detail.
     */
    void request(@NonNull Graph graph, long changes, @NonNull Path folder, boolean full) {
        if (changes == asked && full == askedFull) {
            return;
        }
        asked = changes;
        askedFull = full;
        pending.set(new Job(graph.copy(), changes, folder, full));
        start();
    }

    /** Forget what was asked for, so the next request runs even for the same change. */
    void forget() {
        asked = -1;
    }

    /**
     * Whether an evaluation is running or waiting.
     *
     * @return True if busy.
     */
    boolean busy() {
        return running.get();
    }

    /**
     * Take the newest result, once. Render thread.
     *
     * @return It, or null if there is none new.
     */
    @Nullable Result take() {
        return done.getAndSet(null);
    }

    /** Run the waiting graph on the background thread, unless one already runs. */
    private void start() {
        if (running.compareAndSet(false, true)) {
            background.execute(this::drain);
        }
    }

    /** Evaluate waiting graphs until none wait. Background thread. */
    private void drain() {
        try {
            Job job;
            while ((job = pending.getAndSet(null)) != null) {
                done.set(evaluate(job));
            }
        } catch (RuntimeException e) {
            log.warn("Evaluating a part graph failed", e);
        } finally {
            running.set(false);
        }
        // Asked for while this was finishing
        if (pending.get() != null) {
            start();
        }
    }

    /**
     * Evaluate a graph. Background thread.
     *
     * @param job The graph.
     * @return What it made.
     */
    private Result evaluate(Job job) {
        final long start = System.nanoTime();
        evaluator.setFolder(job.folder());
        evaluator.setCoarsest(job.full() ? 0 : PREVIEW_SPACING);
        final Map<String, String> errors = new LinkedHashMap<>();
        ModelEvaluator.PartModel part = null;
        String problem = "";
        try {
            part = evaluator.part(job.graph());
        } catch (ModelEvaluator.NodeFailure e) {
            problem = e.getMessage();
            errors.put(e.getNode(), e.getMessage());
        } catch (GridException e) {
            problem = e.getMessage();
            for (Graph.Node node : job.graph().nodes()) {
                if (PartNodes.PART.equals(node.getType())) {
                    errors.put(node.getId(), e.getMessage());
                }
            }
        }
        final Map<String, Geometry> values = new HashMap<>();
        for (Graph.Node node : job.graph().nodes()) {
            final Geometry value = evaluator.value(node.getId());
            if (value != null) {
                values.put(node.getId(), value);
            }
        }
        final List<String> slots = slotsOf(job.graph());
        final Map<String, float[]> pictures = new HashMap<>();
        for (Map.Entry<String, Geometry> entry : values.entrySet()) {
            if (drawn.get(entry.getKey()) != entry.getValue()) {
                drawn.put(entry.getKey(), entry.getValue());
                pictures.put(entry.getKey(), picture(entry.getValue(), slots));
            }
        }
        drawn.keySet().retainAll(values.keySet());
        final Guides lines = guides(job.graph(), job.folder());
        return new Result(
                job.changes(),
                job.full(),
                part,
                problem,
                errors,
                values,
                pictures,
                lines,
                (System.nanoTime() - start) / 1_000_000);
    }

    /**
     * The slots a part graph's output names, which fields' slots are among.
     *
     * @param graph The graph.
     * @return The slots, or main alone if it names none.
     */
    static List<String> slotsOf(@NonNull Graph graph) {
        for (Graph.Node node : graph.nodes()) {
            if (PartNodes.PART.equals(node.getType())) {
                final List<String> slots = new ArrayList<>();
                for (String slot :
                        node.getParams().getOrDefault(ModelLibrary.SLOTS, "").split(",")) {
                    if (!slot.isBlank()) {
                        slots.add(slot.strip());
                    }
                }
                if (!slots.isEmpty()) {
                    return slots;
                }
            }
        }
        return List.of("main");
    }

    /**
     * A node's picture: its mesh, or its field meshed coarsely, framed by its own bounds.
     *
     * @param value The node's value.
     * @param slots The part's slots.
     * @return Linear RGBA pixels, or null if there is nothing to draw.
     */
    static @Nullable float[] picture(@NonNull Geometry value, @NonNull List<String> slots) {
        try {
            final MeshData data;
            final List<com.ikalagaming.graphics.asset.SlotSection.Slot> runs;
            switch (value) {
                case Geometry.Mesh mesh -> {
                    data = mesh.data();
                    runs = mesh.slots();
                }
                case Geometry.Field field -> {
                    final FieldMesher.Result result = coarse(field, slots);
                    data = result.data();
                    runs = result.slots();
                }
                case Geometry.Parts parts -> {
                    return null;
                }
            }
            final float[] low = new float[3];
            final float[] high = new float[3];
            if (!bounds(data, low, high)) {
                return null;
            }
            return ModelSketch.draw(data, runs, low, high, SwatchAtlas.CELL);
        } catch (RuntimeException e) {
            // Nothing to draw, like a field with no surface or a slot that isn't the part's
            return null;
        }
    }

    /**
     * A field meshed coarsely, for its picture.
     *
     * @param field The field.
     * @param slots The part's slots.
     * @return The mesh.
     */
    static FieldMesher.Result coarse(@NonNull Geometry.Field field, @NonNull List<String> slots) {
        final Aabb box = field.sdf().bounds();
        double longest = 0;
        for (int axis = 0; axis < 3; ++axis) {
            longest = Math.max(longest, box.max(axis) - box.min(axis));
        }
        final double spacing = Math.max(longest / PICTURE_CELLS, 1e-4);
        return FieldMesher.mesh(
                field.sdf(), slots, new FieldMesher.Settings(spacing, List.of(), spacing / 4));
    }

    /**
     * A mesh's bounds.
     *
     * @param data The mesh.
     * @param low Receives the low corner.
     * @param high Receives the high corner.
     * @return Whether it has any vertices.
     */
    static boolean bounds(@NonNull MeshData data, float[] low, float[] high) {
        final float[] v = data.getVertexData();
        if (v.length < 3) {
            return false;
        }
        for (int axis = 0; axis < 3; ++axis) {
            low[axis] = Float.MAX_VALUE;
            high[axis] = -Float.MAX_VALUE;
        }
        for (int i = 0; i + 2 < v.length; i += MeshData.VERTEX_SIZE_IN_FLOATS) {
            for (int axis = 0; axis < 3; ++axis) {
                low[axis] = Math.min(low[axis], v[i + axis]);
                high[axis] = Math.max(high[axis], v[i + axis]);
            }
        }
        return true;
    }

    /**
     * The reference a part graph is made against: its part output's, or else its first body node's.
     *
     * @param graph The graph.
     * @param folder The folder it is relative to.
     * @return The file, or null if none is named.
     */
    static @Nullable Path referenceOf(@NonNull Graph graph, @NonNull Path folder) {
        String named = null;
        for (Graph.Node node : graph.nodes()) {
            final String reference = node.getParams().get(PartNodes.REFERENCE);
            if (reference == null || reference.isBlank()) {
                continue;
            }
            if (PartNodes.PART.equals(node.getType())) {
                named = reference;
                break;
            }
            if (named == null && PartNodes.BODY.equals(node.getType())) {
                named = reference;
            }
        }
        return named == null ? null : folder.resolve(named.strip()).toAbsolutePath().normalize();
    }

    /**
     * The guides for a graph's reference, read again only when it changed.
     *
     * @param graph The graph.
     * @param folder The folder it is relative to.
     * @return The guides, or null if it names no reference or it can't be read.
     */
    private @Nullable Guides guides(Graph graph, Path folder) {
        final Path file = referenceOf(graph, folder);
        if (file == null) {
            return null;
        }
        final String stamp;
        try {
            stamp = Files.getLastModifiedTime(file) + "|" + Files.size(file);
        } catch (IOException e) {
            return null;
        }
        final Guides known = guides;
        if (known != null && known.file().equals(file) && known.stamp().equals(stamp)) {
            return known;
        }
        try {
            final Guides read = lines(file, stamp, Glb.read(file));
            guides = read;
            return read;
        } catch (IOException | RuntimeException e) {
            log.warn("Can't read the reference {}: {}", file, e.getMessage());
            return null;
        }
    }

    /**
     * A reference's guide lines: each slot's and form's edges, faint, and its seam rings, bright.
     *
     * @param file The reference.
     * @param stamp Its change stamp.
     * @param pieces Its pieces.
     * @return The guides.
     */
    static Guides lines(
            @NonNull Path file, @NonNull String stamp, @NonNull Map<String, Glb.Piece> pieces) {
        final List<float[]> seams = new ArrayList<>();
        final List<float[]> edges = new ArrayList<>();
        final List<Integer> edgeColors = new ArrayList<>();
        for (Glb.Piece piece : pieces.values()) {
            final String name = piece.name();
            if (name.startsWith(PartNodes.SEAM_PREFIX)) {
                final int[] l = piece.lines();
                for (int i = 0; i + 1 < l.length; i += 2) {
                    seams.add(segment(piece.positions(), l[i], l[i + 1]));
                }
                continue;
            }
            final boolean form = name.startsWith(PartNodes.FORM_PREFIX);
            if (!form && !name.startsWith(PartNodes.SLOT_PREFIX)) {
                continue;
            }
            final int[] t = piece.triangles();
            final Set<Long> seen = new HashSet<>();
            for (int i = 0; i + 2 < t.length; i += 3) {
                for (int k = 0; k < 3; ++k) {
                    final int a = t[i + k];
                    final int b = t[i + (k + 1) % 3];
                    final long key = ((long) Math.min(a, b) << 32) | Math.max(a, b);
                    if (seen.add(key)) {
                        edges.add(segment(piece.positions(), a, b));
                        edgeColors.add(form ? FORM_COLOR : SLOT_COLOR);
                    }
                }
            }
        }
        final boolean withEdges = seams.size() + edges.size() <= MAX_GUIDE_LINES;
        final int count = seams.size() + (withEdges ? edges.size() : 0);
        final float[] lines = new float[count * 6];
        final int[] colors = new int[count];
        int at = 0;
        if (withEdges) {
            for (int i = 0; i < edges.size(); ++i, ++at) {
                System.arraycopy(edges.get(i), 0, lines, at * 6, 6);
                colors[at] = edgeColors.get(i);
            }
        }
        for (float[] seam : seams) {
            System.arraycopy(seam, 0, lines, at * 6, 6);
            colors[at++] = SEAM_COLOR;
        }
        return new Guides(file, stamp, lines, colors);
    }

    /**
     * A line between two vertices.
     *
     * @param positions The vertices, x, y, z each.
     * @param a One end.
     * @param b The other.
     * @return Start and end x, y, z.
     */
    private static float[] segment(float[] positions, int a, int b) {
        return new float[] {
            positions[a * 3],
            positions[a * 3 + 1],
            positions[a * 3 + 2],
            positions[b * 3],
            positions[b * 3 + 1],
            positions[b * 3 + 2]
        };
    }
}
