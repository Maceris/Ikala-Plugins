package com.ikalagaming.converter.workbench;

import com.ikalagaming.converter.modelgraph.ModelGraphFile;
import com.ikalagaming.converter.modelgraph.grid.Footprint;
import com.ikalagaming.converter.modelgraph.grid.GridException;
import com.ikalagaming.converter.modelgraph.grid.Part;
import com.ikalagaming.converter.modelgraph.grid.PartList;
import com.ikalagaming.converter.modelgraph.mesh.BuiltMesh;
import com.ikalagaming.converter.modelgraph.mesh.ModelMesher;
import com.ikalagaming.converter.modelgraph.recipe.Geometry;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.modelgraph.recipe.ModelHelp;
import com.ikalagaming.converter.modelgraph.recipe.ModelLibrary;
import com.ikalagaming.converter.modelgraph.recipe.RecipeCompiler;
import com.ikalagaming.converter.modelgraph.recipe.SdfNodes;
import com.ikalagaming.converter.scene.ImportedScene;
import com.ikalagaming.converter.scene.PreviewShapes;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.Textures;
import com.ikalagaming.graphics.UI;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.flags.InputTextFlags;
import com.ikalagaming.graphics.gui.flags.TableFlags;
import com.ikalagaming.graphics.ui.Column;
import com.ikalagaming.graphics.ui.Immediate;
import com.ikalagaming.graphics.ui.Node;
import com.ikalagaming.graphics.ui.Sizing;
import com.ikalagaming.graphics.ui.UiFrame;
import com.ikalagaming.graphics.ui.graph.GraphEditor;
import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.graphics.ui.graph.model.GraphFile;
import com.ikalagaming.graphics.ui.graph.model.GraphHistory;
import com.ikalagaming.graphics.ui.graph.model.NodeTypes;

import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.annotation.Nullable;

/**
 * The Model Graph panel's logic: a node editor over {@link ModelLibrary}'s node types, editing the
 * same graph a text recipe compiles to. Each change is evaluated at once, as models are small; the
 * chosen variant is meshed in the background and shown in the 3D view, one mesh per slot, each in
 * the look picked for its slot; and every node carries a small picture of what it makes. Graphs
 * save as {@code *.modelgraph.yml}, which the build reads beside recipes, and recipes open as
 * graphs.
 */
@Slf4j
public final class ModelGraphTool {
    /** The suffix of model graph files. */
    public static final String SUFFIX = ModelGraphFile.SUFFIX;

    /** The toolbar's height. */
    private static final float TOOLBAR_HEIGHT = 30;

    /** The most node pictures drawn in one frame, so a big graph doesn't stall one. */
    private static final int SKETCHES_PER_FRAME = 4;

    /** Parameters edited in a box of several lines. */
    private static final Set<String> MULTILINE =
            Set.of(ModelLibrary.PARAMETERS, ModelLibrary.VARIANTS, "fields", "layers");

    /** What shows the model and brings the panel forward. */
    public interface Host {
        /**
         * Show a model in the 3D view: make its scene on a background thread, then show it on the
         * render thread, and run what follows.
         *
         * @param make Makes the scene; may throw to say the model can't be shown.
         * @param keepView Whether to keep the camera, as when the same model was edited.
         * @param then Run on the render thread once the scene shows.
         */
        void showModel(@NonNull Supplier<ImportedScene> make, boolean keepView, Runnable then);

        /**
         * The 3D view, for putting slot looks on.
         *
         * @return The view.
         */
        SceneView sceneView();

        /**
         * Whether the 3D view shows the model this tool last asked for, so slot looks go on its
         * meshes and not on another scene's.
         *
         * @return True if it shows.
         */
        boolean showsModel();

        /** Bring the model graph panel to the front. */
        default void showModelGraph() {}

        /**
         * Bring the 3D view to the front, with the model graph's model. Edits never do, so the
         * graph stays in front while it is edited.
         */
        default void showModelView() {}
    }

    /** The node types. */
    @Getter private final ModelLibrary library = new ModelLibrary();

    /** The UI, for the file dialogs. */
    private final UI ui;

    /** Shows what happened in the workbench's status line. */
    private final Consumer<String> report;

    /** Shows the model. */
    private final Host host;

    /** The graph and its edits. */
    @Getter private final GraphHistory history;

    /** The node editor. */
    @Getter private final GraphEditor editor;

    /** Evaluates the graph, keeping each node's parts. */
    private final ModelEvaluator evaluator = new ModelEvaluator(library);

    /** The pictures on the nodes. */
    private final SwatchAtlas atlas;

    /** What each node's picture was drawn from, to know when to draw it again. */
    private final Map<String, Geometry> sketched = new HashMap<>();

    /** Each slot's look in the 3D view. */
    @Getter private final SlotLooks looks;

    /** The workbench's undo stack, or null when the editor keeps its own. */
    private @Nullable EditHistory shared;

    /** The graph's file, or null for a graph not saved yet. */
    @Getter private @Nullable Path file;

    /** The recipe a graph not saved yet was opened from, which names its meshes, or null. */
    @Getter private @Nullable Path recipe;

    /** What the last evaluation made, one model per variant. */
    @Getter private List<ModelEvaluator.Model> models = List.of();

    /** Which variant is shown. */
    @Getter private int variant;

    /** The shown variant's mesh, once built. */
    @Getter private volatile @Nullable BuiltMesh mesh;

    /** Why the model can't be shown, or empty. */
    @Getter private String problem = "";

    /** What happened last, shown in the toolbar. */
    @Getter private String status = "";

    /** The history change the shown mesh was built for. */
    private long meshFor = -1;

    /** The variant the shown mesh was built for. */
    private int meshVariant = -1;

    /** Whether the panel has shown or a graph was opened, so the preview is kept up to date. */
    private boolean active;

    /** How many meshes have been built for the 3D view; the builder may run on another thread. */
    private final AtomicInteger meshBuilds = new AtomicInteger();

    /** The name of the model last shown, to keep the camera while it is edited. */
    private @Nullable String shownName;

    /** What the 3D view was last asked to show, so edits that change no part don't rebuild it. */
    private @Nullable Shown shown;

    /** Whether the model must be shown again even if it hasn't changed, as after a look change. */
    private boolean showAgain = true;

    /**
     * A model as shown: what its mesh is built from.
     *
     * @param name Its name.
     * @param slots Its slots.
     * @param footprint Its footprint.
     * @param parts Its parts.
     */
    record Shown(
            @NonNull String name,
            @NonNull List<String> slots,
            @NonNull Footprint footprint,
            @NonNull List<Part> parts) {
        /**
         * What a model is built from.
         *
         * @param model The model.
         * @return Its parts and the rest.
         */
        static Shown of(@NonNull ModelEvaluator.Model model) {
            return new Shown(
                    model.name(),
                    List.copyOf(model.slots()),
                    model.parts().getFootprint(),
                    List.copyOf(model.parts().parts()));
        }
    }

    /** Whether node pictures are drawn. */
    @Getter @Setter private boolean sketches = true;

    /** Nodes of unknown types the open file had, which saving over it would lose. */
    private int leftOut;

    /** Text being edited, by field. */
    private final Map<String, IkString> fields = new HashMap<>();

    /** The field being typed in. */
    private @Nullable String activeField;

    /** Evaluates graphs that make character parts, in the background. */
    private final PartPreview partPreview;

    /** Sends saved part graphs to partgen. */
    private final PartgenSender sender;

    /** Whether the graph makes a character part rather than a block model. */
    @Getter private boolean partGraph;

    /** Whether a part is meshed at full detail rather than the quick preview. */
    @Getter @Setter private boolean fullDetail;

    /** The last part evaluation, or null before one finishes. */
    @Getter private volatile @Nullable PartPreview.Result partResult;

    /** What happened when the part was last sent to partgen, from the background, or null. */
    private volatile @Nullable String sendNews;

    /** The node whose points can be dragged in the 3D view, and its points' text, or null. */
    private @Nullable String handlesFor;

    /** Runs a replacing open, first asking about unsaved edits. */
    @Setter private Consumer<Runnable> beforeReplacing = Runnable::run;

    /**
     * Make the tool.
     *
     * @param ui The UI, for the file dialogs.
     * @param textures Uploads node pictures and slot maps.
     * @param background Where slot texture graphs are made.
     * @param report Shows what happened in the workbench's status line.
     * @param host Shows the model.
     */
    public ModelGraphTool(
            @NonNull UI ui,
            @NonNull Textures textures,
            @NonNull Executor background,
            @NonNull Consumer<String> report,
            @NonNull Host host) {
        this.ui = ui;
        this.report = report;
        this.host = host;
        atlas = new SwatchAtlas(textures);
        looks = new SlotLooks(textures, background);
        partPreview = new PartPreview(library, background);
        sender = new PartgenSender(background);
        library.getNodeTypes()
                .bindKey('B', ModelLibrary.BOX)
                .bindKey('M', ModelLibrary.MIRROR)
                .bindKey('R', ModelLibrary.REPEAT);
        history = new GraphHistory(starter(library));
        editor =
                new GraphEditor("model-graph-canvas", history)
                        .validator(this::validate)
                        .previews(id -> sketches ? preview(id) : null)
                        .typeTooltips(ModelHelp::node);
    }

    /**
     * The graph a new model starts as: one box, merged on the grid into the block output.
     *
     * @param library The node types.
     * @return The graph.
     */
    static Graph starter(@NonNull ModelLibrary library) {
        final Graph graph = library.newGraph();
        final Graph.Node output = graph.add(ModelLibrary.OUTPUT, 544, 0);
        final Graph.Node merge = graph.add(ModelLibrary.MERGE, 320, 0);
        final Graph.Node box = graph.add(ModelLibrary.BOX, 0, 0);
        graph.setParam(box.getId(), ModelLibrary.NAME, "body");
        graph.setParam(box.getId(), ModelLibrary.FROM, "0, 0, 0");
        graph.setParam(box.getId(), ModelLibrary.TO, "16, 16, 16");
        graph.link(box.getId(), ModelLibrary.PARTS, merge.getId(), ModelLibrary.PARTS);
        graph.link(merge.getId(), ModelLibrary.MESH, output.getId(), ModelLibrary.MESH);
        return graph;
    }

    /**
     * The meshes built for the 3D view, so a check can see a slot's look change without one.
     *
     * @return The count.
     */
    public int getMeshBuilds() {
        return meshBuilds.get();
    }

    /**
     * The name meshes take unless the output names them.
     *
     * @return The file's or recipe's name without its suffix, else "model".
     */
    public String defaultName() {
        final Path named = file != null ? file : recipe;
        return named == null ? "model" : ModelGraphFile.stem(named.getFileName().toString());
    }

    /**
     * The folder picks and includes are relative to.
     *
     * @return The graph's or recipe's folder, or null.
     */
    public @Nullable Path folder() {
        final Path named = file != null ? file : recipe;
        return named == null ? null : named.toAbsolutePath().getParent();
    }

    /**
     * The folder files are relative to, the working folder for a graph not saved.
     *
     * @return The folder.
     */
    private Path folderOrHere() {
        final Path folder = folder();
        return folder == null ? Path.of("").toAbsolutePath() : folder;
    }

    /**
     * Check and evaluate the graph, as the editor asks after each change.
     *
     * @param graph The graph.
     * @return Each node's problem.
     */
    Map<String, String> validate(@NonNull Graph graph) {
        partGraph = ModelEvaluator.makesPart(graph);
        if (partGraph) {
            // Meshing a field takes seconds, so parts are made in the background; update() shows
            // them, with the errors of the last one finished
            models = List.of();
            partPreview.request(graph, history.getChanges(), folderOrHere(), fullDetail);
            final PartPreview.Result last = partResult;
            return last == null ? Map.of() : last.errors();
        }
        final Map<String, String> errors = new LinkedHashMap<>();
        try {
            models = evaluator.evaluate(graph, defaultName(), variant);
            problem = "";
        } catch (ModelEvaluator.NodeFailure e) {
            models = List.of();
            problem = e.getMessage();
            errors.put(e.getNode(), e.getMessage());
        } catch (GridException e) {
            models = List.of();
            problem = e.getMessage();
            for (Graph.Node node : graph.nodes()) {
                if (ModelLibrary.OUTPUT.equals(node.getType())) {
                    errors.put(node.getId(), e.getMessage());
                }
            }
        }
        // A failed edit keeps the variant, so undoing it shows the same one again
        if (!models.isEmpty() && variant >= models.size()) {
            variant = 0;
        }
        return errors;
    }

    /**
     * A node's picture for the editor.
     *
     * @param id The node.
     * @return Its picture, or null if it has none yet.
     */
    private @Nullable GraphEditor.NodePreview preview(String id) {
        final SwatchAtlas.Cell cell = atlas.cell(id);
        final TextureHandle handle = atlas.getTexture();
        if (cell == null || handle == null) {
            return null;
        }
        return new GraphEditor.NodePreview(
                handle,
                SwatchAtlas.VIEW,
                cell.minU(),
                cell.minV(),
                cell.maxU(),
                cell.maxV(),
                cell.aspect(),
                null,
                false);
    }

    /**
     * The panel's content: a toolbar, then the editor filling the rest.
     *
     * @return The content.
     */
    public Node<?> content() {
        return new Column("model-graph-root")
                .gap(4)
                .height(Sizing.grow())
                .add(
                        new Immediate("model-graph-toolbar", this::drawToolbar)
                                .height(Sizing.fixed(TOOLBAR_HEIGHT)),
                        editor.getCanvas());
    }

    /**
     * Keep the preview up to date: build the shown variant's mesh after a change, draw node
     * pictures, and refresh slot looks. Render thread, each frame, whether or not the panel is in
     * front, since the model is watched in the 3D view while the properties panel edits it. Does
     * nothing until the panel has shown or a graph was opened, so the starter graph never replaces
     * another scene.
     */
    void update() {
        if (!active) {
            return;
        }
        // The editor validates when it draws; a closed panel's graph is checked here
        if (meshFor != history.getChanges() || meshVariant != variant) {
            validate(history.getGraph());
            showMesh();
        }
        if (partGraph) {
            partPreview.request(
                    history.getGraph(), history.getChanges(), folderOrHere(), fullDetail);
            final PartPreview.Result made = partPreview.take();
            if (made != null) {
                showPart(made);
            }
            updateHandles();
        } else if (handlesFor != null) {
            handlesFor = null;
            host.sceneView().setHandles(null);
        }
        final String news = sendNews;
        if (news != null) {
            sendNews = null;
            status = news;
            report.accept(news);
        }
        if (sketches && !partGraph) {
            drawSketches();
        }
        if (looks.update(folder()) && mesh != null && host.showsModel()) {
            looks.wear(host.sceneView(), folder());
        }
    }

    /**
     * Build and show the chosen variant's mesh, keeping the camera if it is the same model. Moving
     * a node, or any edit that leaves the parts as they were, builds nothing.
     */
    private void showMesh() {
        meshFor = history.getChanges();
        meshVariant = variant;
        if (models.isEmpty()) {
            return;
        }
        final ModelEvaluator.Model model = models.get(variant);
        final Shown now = Shown.of(model);
        if (!showAgain && now.equals(shown)) {
            return;
        }
        shown = now;
        showAgain = false;
        final boolean same = model.name().equals(shownName);
        shownName = model.name();
        final Footprint footprint = model.parts().getFootprint();
        host.showModel(
                () -> {
                    final BuiltMesh built = model.mesh();
                    mesh = built;
                    meshBuilds.incrementAndGet();
                    return PreviewShapes.slotScene(model.name(), built.mesh(), built.slots());
                },
                same,
                () -> {
                    final SceneView view = host.sceneView();
                    view.getOverlays()
                            .setFootprint(
                                    view.getPlacement(),
                                    new int[] {footprint.x(), footprint.y(), footprint.z()});
                    looks.wear(view, folder());
                });
    }

    /**
     * Show a part evaluation: its errors on the nodes, its pictures, and the part in the 3D view
     * with its reference's slots, forms and seam rings.
     *
     * @param made The evaluation.
     */
    private void showPart(PartPreview.Result made) {
        partResult = made;
        problem = made.problem();
        for (Map.Entry<String, float[]> picture : made.pictures().entrySet()) {
            if (picture.getValue() == null) {
                atlas.remove(picture.getKey());
            } else {
                atlas.put(picture.getKey(), picture.getValue(), SwatchAtlas.CELL, SwatchAtlas.CELL);
            }
        }
        for (String key : atlas.keys().toArray(String[]::new)) {
            if (history.getGraph().node(key) == null) {
                atlas.remove(key);
            }
        }
        editor.revalidate();
        final ModelEvaluator.PartModel part = made.part();
        if (part == null) {
            return;
        }
        final String name = defaultName();
        final boolean same = name.equals(shownName);
        shownName = name;
        shown = null;
        final PartPreview.Guides guides = made.guides();
        host.showModel(
                () -> {
                    meshBuilds.incrementAndGet();
                    return PreviewShapes.partScene(name, part.mesh().data(), part.mesh().slots());
                },
                same,
                () -> {
                    final SceneView view = host.sceneView();
                    view.getOverlays().setFootprint(view.getPlacement(), null);
                    if (guides != null) {
                        view.getOverlays()
                                .setGuides(view.getPlacement(), guides.lines(), guides.colors());
                    }
                    looks.wear(view, folder());
                });
    }

    /**
     * Let the selected node's points, like a sweep's, be dragged in the 3D view; each drag sets the
     * node's points when let go.
     */
    private void updateHandles() {
        String node = null;
        String text = null;
        if (editor.getSelection().size() == 1 && host.showsModel()) {
            node = editor.getSelection().iterator().next();
            text = history.getGraph().param(node, SdfNodes.POINTS);
        }
        final String key = text == null ? null : node + "|" + text;
        if (java.util.Objects.equals(key, handlesFor)) {
            return;
        }
        handlesFor = key;
        final List<double[]> points = text == null ? null : PointHandles.parse(text);
        final String target = node;
        host.sceneView()
                .setHandles(
                        points == null || points.isEmpty()
                                ? null
                                : new PointHandles(
                                        points,
                                        moved -> editor.setParam(target, SdfNodes.POINTS, moved)));
    }

    /** Send the saved graph to partgen to be fitted, saving it first. */
    public void sendToPartgen() {
        if (file == null) {
            status = "Save the part graph before sending it to partgen";
            askToSave();
            return;
        }
        if (history.isDirty() && !saveInPlace()) {
            return;
        }
        if (!sender.send(file, news -> sendNews = news)) {
            status = sender.busy() ? "partgen is still fitting the last part" : status;
        }
    }

    /**
     * Whether a part is being sent to partgen.
     *
     * @return True while partgen runs.
     */
    public boolean sending() {
        return sender.busy();
    }

    /**
     * A node's value as a mesh to draw.
     *
     * @param value What the node gave.
     * @param footprint The model's cells.
     * @param slots The model's slots.
     * @return The mesh, merged on the grid if the node gave parts.
     */
    private static Geometry.Mesh meshOf(
            @NonNull Geometry value, @NonNull Footprint footprint, @NonNull List<String> slots) {
        return switch (value) {
            case Geometry.Mesh mesh -> mesh;
            case Geometry.Field field -> {
                final var coarse = PartPreview.coarse(field, slots);
                yield new Geometry.Mesh(coarse.data(), coarse.slots(), Map.of(), null);
            }
            case Geometry.Parts parts -> {
                final PartList list = new PartList(footprint);
                for (Part part : parts.parts()) {
                    list.add(part);
                }
                yield Geometry.Mesh.onGrid(ModelMesher.build(list, slots), list);
            }
        };
    }

    /** Draw a few nodes' pictures whose values changed. */
    private void drawSketches() {
        if (models.isEmpty()) {
            return;
        }
        final ModelEvaluator.Model model = models.get(variant);
        final Footprint footprint = model.parts().getFootprint();
        int drawn = 0;
        for (Graph.Node node : history.getGraph().nodes()) {
            final String id = node.getId();
            final Geometry value = evaluator.value(id);
            if (value == null || value == sketched.get(id)) {
                continue;
            }
            if (drawn++ >= SKETCHES_PER_FRAME) {
                break;
            }
            sketched.put(id, value);
            try {
                final Geometry.Mesh built = meshOf(value, footprint, model.slots());
                atlas.put(
                        id,
                        ModelSketch.draw(
                                built.data(),
                                built.slots(),
                                new int[] {footprint.x(), footprint.y(), footprint.z()},
                                SwatchAtlas.CELL),
                        SwatchAtlas.CELL,
                        SwatchAtlas.CELL);
            } catch (RuntimeException e) {
                // Nothing to draw, like a node of no faces
                atlas.remove(id);
            }
        }
        // Forget nodes that are gone
        sketched.keySet().removeIf(id -> history.getGraph().node(id) == null);
        for (String key : atlas.keys().toArray(String[]::new)) {
            if (history.getGraph().node(key) == null) {
                atlas.remove(key);
            }
        }
    }

    /**
     * Draw the toolbar: new, open, save, the variant shown, pictures, undo and redo, and the file.
     *
     * @param frame The current frame.
     */
    private void drawToolbar(UiFrame frame) {
        active = true;
        if (IkGui.button("New")) {
            frame.fire(() -> beforeReplacing.accept(this::newGraph));
        }
        IkGui.sameLine();
        if (IkGui.button("Open...")) {
            frame.fire(
                    () ->
                            ui.openFile(
                                    "Open model graph or recipe",
                                    folder(),
                                    chosen -> {
                                        if (chosen != null) {
                                            beforeReplacing.accept(() -> open(chosen));
                                        }
                                    },
                                    "yml"));
        }
        IkGui.sameLine();
        if (IkGui.button("Save...")) {
            frame.fire(this::askToSave);
        }
        IkGui.sameLine();
        if (IkGui.button("3D View")) {
            frame.fire(host::showModelView);
        }
        IkGui.sameLine();
        IkGui.setNextItemWidth(180);
        final String shown = models.isEmpty() ? "No model" : models.get(variant).name();
        if (IkGui.beginCombo("##variant", shown)) {
            for (int i = 0; i < models.size(); ++i) {
                if (IkGui.selectable(models.get(i).name(), i == variant)) {
                    final int chosen = i;
                    frame.fire(() -> variant = chosen);
                }
            }
            IkGui.endCombo();
        }
        IkGui.sameLine();
        if (partGraph) {
            if (IkGui.checkbox("Full detail", fullDetail)) {
                frame.fire(() -> fullDetail = !fullDetail);
            }
            GraphEditor.itemTooltip(
                    "Mesh fields at each node's own spacing, with finer boxes, as partgen gets"
                            + " them; otherwise no finer than "
                            + Math.round(PartPreview.PREVIEW_SPACING * 1000)
                            + " mm, to see edits quickly");
            IkGui.sameLine();
            final boolean sending = sender.busy();
            if (sending) {
                IkGui.beginDisabled();
            }
            if (IkGui.button(sending ? "Fitting..." : "Send to partgen")) {
                frame.fire(this::sendToPartgen);
            }
            if (sending) {
                IkGui.endDisabled();
            }
            GraphEditor.itemTooltip(
                    "Save the graph and have partgen fit the part to the mannequin, with the"
                            + " brief from the part output: covers, unclothed, material,"
                            + " description and tags");
            IkGui.sameLine();
        }
        if (IkGui.checkbox("Pictures", sketches)) {
            frame.fire(() -> sketches = !sketches);
        }
        IkGui.sameLine();
        final String undo = shared != null ? shared.nextUndo() : history.nextUndo();
        if (IkGui.button(undo == null ? "Undo" : "Undo " + undo + "###undo")) {
            frame.fire(shared != null ? shared::undo : editor::undo);
        }
        IkGui.sameLine();
        final String redo = shared != null ? shared.nextRedo() : history.nextRedo();
        if (IkGui.button(redo == null ? "Redo" : "Redo " + redo + "###redo")) {
            frame.fire(shared != null ? shared::redo : editor::redo);
        }
        IkGui.sameLine();
        IkGui.textDisabled(
                (file != null
                                ? file.getFileName().toString()
                                : recipe != null
                                        ? "From " + recipe.getFileName()
                                        : "New model graph")
                        + (history.isDirty() ? " *" : "")
                        + (status.isEmpty() ? "" : "  " + status));
    }

    /**
     * Draw the selected node's parameters, or with none selected the model's summary and each
     * slot's look, for the properties panel.
     *
     * @param frame The current frame.
     */
    public void drawProperties(@NonNull UiFrame frame) {
        final Graph graph = history.getGraph();
        IkGui.textWrapped(
                String.format(
                        "%d nodes, %d links. Drag from a pin to link; Tab or a drop on empty"
                                + " space adds a node; hold B, M or R and click to place a box,"
                                + " mirror or repeat.",
                        graph.nodes().size(), graph.links().size()));
        if (editor.getSelection().size() == 1) {
            drawNode(frame, editor.getSelection().iterator().next());
            return;
        }
        IkGui.separator();
        if (!problem.isEmpty()) {
            IkGui.textWrapped(problem);
        }
        final PartPreview.Result made = partResult;
        if (partGraph && made != null && made.part() != null) {
            final ModelEvaluator.PartModel part = made.part();
            IkGui.textUnformatted(
                    defaultName()
                            + ": "
                            + part.mesh().triangles()
                            + " triangles in "
                            + part.slots().size()
                            + " slots, "
                            + (made.full() ? "full detail" : "quick preview")
                            + ", "
                            + made.millis()
                            + " ms"
                            + (partPreview.busy() ? " (updating)" : ""));
            IkGui.pushTextWrapPos();
            IkGui.textDisabled(
                    "Seam rings orange, mannequin slots blue, clothing forms green. Select a"
                            + " sweep to drag its points in the 3D view.");
            IkGui.popTextWrapPos();
            drawLooks(frame, part.slots());
            return;
        }
        if (partGraph && partPreview.busy()) {
            IkGui.textDisabled("Making the part...");
        }
        final BuiltMesh built = mesh;
        if (!models.isEmpty()) {
            final ModelEvaluator.Model model = models.get(variant);
            IkGui.textUnformatted(
                    model.name()
                            + ": "
                            + model.parts().getFootprint()
                            + " cells, "
                            + model.parts().parts().size()
                            + " parts"
                            + (built == null ? "" : ", " + built.triangles() + " triangles"));
            if (built != null) {
                for (String warning : built.warnings()) {
                    IkGui.textWrapped("Warning: " + warning);
                }
            }
            drawLooks(frame, model.slots());
        }
    }

    /**
     * Draw one node's parameters.
     *
     * @param frame The current frame.
     * @param id The node.
     */
    private void drawNode(UiFrame frame, String id) {
        final Graph graph = history.getGraph();
        final NodeTypes.NodeType type = graph.typeOf(id);
        if (type == null) {
            return;
        }
        IkGui.separator();
        IkGui.textWrapped(type.title() + "  (" + id + ", " + type.id() + ")");
        final String about = ModelHelp.node(type.id());
        if (about != null) {
            IkGui.pushTextWrapPos();
            IkGui.textDisabled(about);
            IkGui.popTextWrapPos();
        }
        final String error = editor.errorOf(id);
        if (error != null) {
            IkGui.textWrapped(error);
        }
        switch (valueOf(id)) {
            case Geometry.Parts parts ->
                    IkGui.textDisabled(
                            parts.parts().size() == 1 ? "1 part" : parts.parts().size() + " parts");
            case Geometry.Mesh mesh -> IkGui.textDisabled(mesh.triangles() + " triangles");
            case Geometry.Field field -> IkGui.textDisabled("Field in " + field.sdf().bounds());
            case null -> {
                // Not evaluated yet
            }
        }
        if (type.params().isEmpty()) {
            IkGui.textDisabled("No parameters");
            return;
        }
        if (IkGui.beginTable("model-params", 2, TableFlags.ROW_BACKGROUND)) {
            for (NodeTypes.Param param : type.params()) {
                final String value = graph.param(id, param.name());
                field(
                        id + "/" + param.name(),
                        param.name(),
                        ModelHelp.param(type.id(), param.name()),
                        value == null ? "" : value,
                        MULTILINE.contains(param.name()) || value != null && value.contains("\n"),
                        edited -> frame.fire(() -> editor.setParam(id, param.name(), edited)));
            }
            IkGui.endTable();
        }
    }

    /**
     * What a node gave the last time it was evaluated.
     *
     * @param id The node.
     * @return Its value, or null if not evaluated.
     */
    private @Nullable Geometry valueOf(String id) {
        if (partGraph) {
            final PartPreview.Result made = partResult;
            return made == null ? null : made.values().get(id);
        }
        return evaluator.value(id);
    }

    /**
     * Draw each slot's look: the file it shows with in the 3D view.
     *
     * @param frame The current frame.
     * @param slots The model's slots.
     */
    private void drawLooks(UiFrame frame, List<String> slots) {
        IkGui.separator();
        IkGui.textUnformatted("Slot looks in the 3D view");
        // Wrapped at the panel's edge, gray
        IkGui.pushTextWrapPos();
        IkGui.textDisabled(
                "A texture graph (its first face's maps) or a material, relative to the graph");
        IkGui.popTextWrapPos();
        if (IkGui.beginTable("slot-looks", 2, TableFlags.ROW_BACKGROUND)) {
            for (String slot : slots) {
                final String pick = looks.picks().getOrDefault(slot, "");
                field(
                        "look/" + slot,
                        slot,
                        null,
                        pick,
                        false,
                        edited -> frame.fire(() -> pickLook(slot, edited)));
            }
            IkGui.endTable();
        }
        if (!looks.problem().isEmpty()) {
            IkGui.textWrapped(looks.problem());
        }
    }

    /** Bring the 3D view to the front with the model, as the toolbar's 3D View button does. */
    public void showView() {
        host.showModelView();
    }

    /**
     * Pick what a slot shows in the 3D view, marking the graph changed.
     *
     * @param slot The slot.
     * @param pick A texture graph or material relative to the graph's file, or empty for none.
     */
    public void pickLook(@NonNull String slot, @Nullable String pick) {
        looks.pick(slot, pick);
        history.markDirty();
        // Shown again so a removed look goes back to the slot's plain color
        showAgain = true;
        meshFor = -1;
    }

    /**
     * A labeled text field in a two-column table, calling back when an edit is finished.
     *
     * @param key Its key.
     * @param label Its label.
     * @param help What it is for, shown as a tooltip on its label and field, or null for none.
     * @param value The value it shows.
     * @param multiline Whether it is a box of several lines.
     * @param edited Gets the new text.
     */
    private void field(
            String key,
            String label,
            @Nullable String help,
            String value,
            boolean multiline,
            Consumer<String> edited) {
        IkGui.tableNextRow();
        IkGui.tableNextColumn();
        IkGui.textUnformatted(label);
        GraphEditor.itemTooltip(help);
        IkGui.tableNextColumn();
        final IkString text = fields.computeIfAbsent(key, k -> new IkString(1024));
        if (!key.equals(activeField) && !text.get().equals(value)) {
            text.set(value, true);
        }
        IkGui.setNextItemWidth(-1);
        final boolean entered =
                multiline
                        ? IkGui.inputTextMultiline("##" + key, text, -1, 80)
                        : IkGui.inputText("##" + key, text, InputTextFlags.ENTER_RETURNS_TRUE);
        GraphEditor.itemTooltip(help);
        if (IkGui.isItemActive()) {
            activeField = key;
        } else if (key.equals(activeField)) {
            activeField = null;
        }
        if (((entered && !multiline) || IkGui.isItemDeactivatedAfterEdit())
                && !text.get().equals(value)) {
            edited.accept(text.get());
        }
    }

    /**
     * Put the graph's edits on the workbench's undo stack among other editors'.
     *
     * @param undo The workbench's undo stack.
     */
    public void useHistory(@NonNull EditHistory undo) {
        shared = undo;
        history.setOnRecord(name -> undo.push(new ModelGraphStep(name, editor), null, false));
        editor.setUndoKeys(false);
    }

    /**
     * An edit of the model graph, undone through its own history.
     *
     * @param name What it is called.
     * @param editor The graph editor.
     */
    private record ModelGraphStep(String name, GraphEditor editor) implements EditHistory.Step {
        @Override
        public void undo() {
            editor.undo();
        }

        @Override
        public void redo() {
            editor.redo();
        }
    }

    /**
     * Start over with a graph's text, forgetting the last one's edits, pictures and evaluation.
     *
     * @param graph The new graph.
     */
    private void replace(Graph graph) {
        history.getGraph().restore(graph);
        history.clear();
        if (shared != null) {
            shared.forget(ModelGraphStep.class::isInstance);
        }
        editor.getCanvas().forgetPanned();
        editor.select(List.of());
        evaluator.clear();
        partPreview.forget();
        partResult = null;
        handlesFor = null;
        sketched.clear();
        for (String key : atlas.keys().toArray(String[]::new)) {
            atlas.remove(key);
        }
        fields.clear();
        variant = 0;
        shownName = null;
        shown = null;
        showAgain = true;
        meshFor = -1;
        mesh = null;
        editor.revalidate();
        host.showModelGraph();
    }

    /** Start a new graph: an output and a box. */
    public void newGraph() {
        active = true;
        file = null;
        recipe = null;
        leftOut = 0;
        looks.pickAll(Map.of());
        replace(starter(library));
        status = "";
    }

    /**
     * Open a model graph, or a text recipe as a graph not saved yet.
     *
     * @param path The file.
     * @return True if it opened.
     */
    public boolean open(@NonNull Path path) {
        active = true;
        final Path absolute = path.toAbsolutePath().normalize();
        final String name = absolute.getFileName().toString();
        try {
            final String text = Files.readString(absolute, StandardCharsets.UTF_8);
            if (name.endsWith(RecipeCompiler.SUFFIX)) {
                final RecipeCompiler.Compiled compiled =
                        RecipeCompiler.compile(
                                library,
                                text,
                                name,
                                include -> {
                                    try {
                                        return Files.readString(
                                                absolute.resolveSibling(include),
                                                StandardCharsets.UTF_8);
                                    } catch (IOException e) {
                                        throw new UncheckedIOException(e);
                                    }
                                });
                file = null;
                recipe = absolute;
                leftOut = 0;
                looks.pickAll(Map.of());
                replace(compiled.graph());
                // Not saved anywhere yet
                history.markDirty();
                status = "Opened the recipe as a graph; save it as " + defaultName() + SUFFIX;
            } else {
                final ModelGraphFile.Read read = ModelGraphFile.read(library, text);
                file = absolute;
                recipe = null;
                leftOut =
                        (int)
                                read.problems().stream()
                                        .filter(p -> p.contains(GraphFile.UNKNOWN_TYPE))
                                        .count();
                looks.pickAll(read.preview());
                replace(read.graph());
                status =
                        read.problems().isEmpty()
                                ? ""
                                : read.problems().size()
                                        + " problems, left out: "
                                        + String.join("; ", read.problems());
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Could not open the model graph {}", path, e);
            status = "Can't open " + path.getFileName() + ": " + e.getMessage();
            report.accept(status);
            return false;
        }
        report.accept("Opened " + name);
        return true;
    }

    /**
     * Save the graph and its slot looks.
     *
     * @param path The file, which should end with {@link #SUFFIX}.
     * @return True if it was written.
     */
    public boolean save(@NonNull Path path) {
        final Path absolute = path.toAbsolutePath().normalize();
        if (leftOut > 0 && absolute.equals(file)) {
            status =
                    "Not saved over "
                            + absolute.getFileName()
                            + ": it had nodes of unknown types this would lose";
            report.accept(status);
            return false;
        }
        final Map<String, String> picks = new LinkedHashMap<>();
        final Path oldFolder = folder();
        for (Map.Entry<String, String> pick : looks.picks().entrySet()) {
            // Picks follow the file to a new folder
            final Path target =
                    oldFolder == null
                            ? Path.of(pick.getValue())
                            : oldFolder.resolve(pick.getValue()).normalize();
            picks.put(
                    pick.getKey(),
                    target.isAbsolute()
                            ? absolute.getParent().relativize(target).toString().replace('\\', '/')
                            : pick.getValue());
        }
        try {
            Files.writeString(
                    absolute,
                    ModelGraphFile.write(history.getGraph(), picks),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("Could not save the model graph {}", absolute, e);
            status = "Can't save " + absolute.getFileName() + ": " + e.getMessage();
            report.accept(status);
            return false;
        }
        file = absolute;
        recipe = null;
        leftOut = 0;
        looks.pickAll(picks);
        history.markSaved();
        // The picks are relative to the new folder
        showAgain = true;
        meshFor = -1;
        status = "";
        report.accept("Saved " + absolute.getFileName());
        return true;
    }

    /**
     * Save to the graph's own file.
     *
     * @return Whether it was written; false for a graph without a file.
     */
    public boolean saveInPlace() {
        if (file == null) {
            report.accept("Save the new model graph from its toolbar, to give it a file");
            return false;
        }
        return save(file);
    }

    /** Drop the edits, opening the file again, or starting over for a graph without one. */
    public void discard() {
        if (file != null) {
            open(file);
        } else {
            newGraph();
        }
    }

    /** Ask where to save. */
    private void askToSave() {
        final Path named = file != null ? file : recipe;
        ui.saveFile(
                "Save model graph",
                folder(),
                named == null ? "untitled" + SUFFIX : defaultName() + SUFFIX,
                chosen -> {
                    if (chosen != null) {
                        save(chosen);
                    }
                },
                "yml");
    }

    /**
     * Show another variant in the 3D view.
     *
     * @param index Its place in the list.
     */
    public void showVariant(int index) {
        if (index >= 0 && index < models.size()) {
            variant = index;
        }
    }

    /**
     * Draw every node's picture now, for checks; normally a few are drawn a frame.
     *
     * @return How many nodes have pictures.
     */
    public int drawAllSketches() {
        for (int i = 0; i < history.getGraph().nodes().size(); ++i) {
            drawSketches();
        }
        return atlas.keys().size();
    }

    /**
     * Each slot's preview pick.
     *
     * @return The picks by slot name, relative to the graph's file.
     */
    public Map<String, String> lookPicks() {
        return looks.picks();
    }

    /**
     * The last problem making a slot's look.
     *
     * @return It, or empty.
     */
    public String lookProblem() {
        return looks.problem();
    }

    /** Release the textures. */
    public void close() {
        atlas.close();
        looks.close();
    }
}
