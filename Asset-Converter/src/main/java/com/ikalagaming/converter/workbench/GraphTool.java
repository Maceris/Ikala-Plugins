package com.ikalagaming.converter.workbench;

import com.ikalagaming.converter.texgraph.Baker;
import com.ikalagaming.converter.texgraph.CoreNodes;
import com.ikalagaming.converter.texgraph.Evaluator;
import com.ikalagaming.converter.texgraph.GraphParameter;
import com.ikalagaming.converter.texgraph.OutputNodes;
import com.ikalagaming.converter.texgraph.Plane;
import com.ikalagaming.converter.texgraph.SubgraphMaker;
import com.ikalagaming.converter.texgraph.SubgraphNodes;
import com.ikalagaming.converter.texgraph.TextureGraph;
import com.ikalagaming.converter.texgraph.TextureHelp;
import com.ikalagaming.converter.texgraph.TextureInstance;
import com.ikalagaming.converter.texgraph.TextureLibraries;
import com.ikalagaming.converter.texgraph.TextureLibrary;
import com.ikalagaming.converter.texgraph.TexturePins;
import com.ikalagaming.converter.texture.BuildTextures;
import com.ikalagaming.graphics.Textures;
import com.ikalagaming.graphics.UI;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.flags.ColorEditFlags;
import com.ikalagaming.graphics.gui.flags.InputTextFlags;
import com.ikalagaming.graphics.gui.flags.TableFlags;
import com.ikalagaming.graphics.ui.Column;
import com.ikalagaming.graphics.ui.Immediate;
import com.ikalagaming.graphics.ui.Node;
import com.ikalagaming.graphics.ui.SavedState;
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
import org.joml.Vector2f;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * The workbench's graph panel: the graph editor on texture graphs, opening and saving {@code
 * *.texgraph.yml} files and baking them to the maps the game reads. Node errors come from
 * evaluating the graph, and each node shows a swatch of what it makes. D over a node shows it in
 * the Viewer, live. Holding 1, A, M or L and clicking places a constant, add, multiply or lerp. The
 * view's pan, zoom and shown node are kept per graph file in the GUI's saved state, never in the
 * graph. Render thread only.
 */
@Slf4j
public class GraphTool {
    /** What a texture graph file's name ends with. */
    public static final String SUFFIX = TextureGraph.SUFFIX;

    /** The toolbar's height. */
    private static final float TOOLBAR_HEIGHT = 30;

    /** The start of the report after a file is saved; the file's name follows it. */
    public static final String SAVED_REPORT = "Saved ";

    /** The node types and what they do. */
    private final TextureLibrary library = TextureLibraries.standard();

    /** The UI, for the file dialogs. */
    private final UI ui;

    /**
     * The texture graph: its nodes and its size, seed and bake target. -- GETTER -- The texture
     * graph.
     *
     * @return The texture graph.
     */
    @Getter private final TextureGraph texture;

    /**
     * The graph's history, through which every edit goes. -- GETTER -- The history.
     *
     * @return The history.
     */
    @Getter private final GraphHistory history;

    /** The workbench's undo stack, if the graph's edits go on it, else null. */
    private @Nullable EditHistory shared;

    /**
     * The editor. -- GETTER -- The editor.
     *
     * @return The editor.
     */
    @Getter private final GraphEditor editor;

    /**
     * Evaluates the graph, keeping each node's outputs until something upstream changes. -- GETTER
     * -- The evaluator.
     *
     * @return The evaluator.
     */
    @Getter private final Evaluator evaluator = new Evaluator(library);

    /**
     * The file the graph was opened from or saved to. -- GETTER -- The file.
     *
     * @return The file, or null for a new graph.
     */
    @Getter private @Nullable Path file;

    /**
     * The asset index, which names a shared parameter file's users, or null to search folders. --
     * SETTER -- Set where the index comes from.
     *
     * @param index The index.
     */
    @lombok.Setter
    private @Nullable java.util.function.Supplier<
                    com.ikalagaming.converter.index.AssetIndex.Snapshot>
            index;

    /** What happened last, for the toolbar. */
    @Getter private String status = "";

    /** Brings the graph panel to the front when it opens another file itself. */
    private final GraphPreviews.Host host;

    /** Reports what happened, to the workbench's status line. */
    private final Consumer<String> report;

    /** Shows a baked texture, in the viewer. */
    private final Consumer<Path> show;

    /** The parameter fields, by node and parameter, while a node is selected. */
    private final Map<String, IkString> fields = new HashMap<>();

    /** The field being typed in, which keeps its text until left, or null. */
    private String activeField;

    /** How long a color's text is: #RRGGBB. */
    private static final int HEX_LENGTH = 7;

    /** The color a picker shows, as sRGB 0 to 1. */
    private final float[] pickerColor = new float[3];

    /**
     * The graph before a color picker's drag began, applied as the mouse moves and recorded as one
     * edit once it is let go, or null when no color is being picked.
     */
    private @Nullable Graph pickingFrom;

    /**
     * Swatches, the shown node, the seed grid, Measure and pin ranges. -- GETTER -- The previews.
     *
     * @return The previews.
     */
    @Getter private final GraphPreviews previews;

    /** What the saved view state names this tool's entries with. */
    private static final String SAVED = "Texture graph ";

    /** The saved view's key for the x at its middle. */
    private static final String VIEW_X = "x";

    /** The saved view's key for the y at its middle. */
    private static final String VIEW_Y = "y";

    /** The saved view's key for its zoom. */
    private static final String VIEW_ZOOM = "zoom";

    /** The saved view's key for the shown node. */
    private static final String VIEW_SHOWN = "shown";

    /** Frames left before the view is saved, so a view just restored isn't overwritten first. */
    private int viewSettles;

    /** The folder in the converter's data holding the starter graphs. */
    static final String STARTERS = "starters";

    /** The starter graphs, found when first asked for. */
    private @Nullable List<Path> starterFiles;

    /** How often subgraph files are checked for changes, in nanoseconds. */
    private static final long SUBGRAPH_CHECK_NANOS = 1_000_000_000L;

    /** The graphs a subgraph was opened from, the latest first, for going back. */
    private final Deque<Path> parents = new ArrayDeque<>();

    /** Each subgraph type registered, with its file's version when registered. */
    private final Map<String, String> subgraphVersions = new HashMap<>();

    /** When subgraph files were last checked. */
    private long subgraphsChecked;

    /** The index snapshot subgraphs and instances were last looked for in, or null. */
    @Nullable private com.ikalagaming.converter.index.AssetIndex.Snapshot checkedIndex;

    /** The side of an instance's swatch in the graph settings, in pixels. */
    private static final float INSTANCE_SWATCH = 48;

    /** How deep the instances near a graph are looked for under its folder. */
    private static final int INSTANCE_DEPTH = 4;

    /**
     * The instance open, shown as its graph with its values, or null while a graph is open. --
     * GETTER -- The instance file.
     *
     * @return The file, or null.
     */
    @Getter private @Nullable Path instanceFile;

    /** The open instance's way to its graph. */
    private @Nullable TextureInstance.Chain instanceChain;

    /** The open instance's graph with its parents' values, which it is saved against. */
    private @Nullable TextureGraph instanceBase;

    /** The instances near the open graph whose graph it is, sorted. */
    private List<Path> nearInstances = List.of();

    /** Evaluates each nearby instance's swatch. */
    private final Map<Path, Evaluator> instanceEvaluators = new HashMap<>();

    /**
     * What each nearby instance's swatch shows, its Output's color. -- GETTER -- The swatches.
     *
     * @return The planes, by instance file.
     */
    @Getter private final Map<Path, Plane> instanceSwatches = new HashMap<>();

    /** What the instance swatches were made for, to make them again when the graph changes. */
    private long instancesFor = Long.MIN_VALUE;

    /** Counts evaluations asked for that the history doesn't count, like shared values. */
    private long revalidations;

    /**
     * The graph's parameters and the shared files it reads. -- GETTER -- The parameter section.
     *
     * @return The section.
     */
    @Getter private final ParameterPanel parameterPanel;

    /**
     * Runs an action that replaces the open graph, once its edits are saved or dropped, or at once
     * if there are none. -- SETTER -- Set what asks first.
     *
     * @param beforeReplacing What runs it.
     */
    @Setter private Consumer<Runnable> beforeReplacing = Runnable::run;

    /**
     * How many nodes of unknown types were left out when the graph was opened: saving over its file
     * would lose them for good.
     */
    private int leftOut;

    /** The saved state entry for choices that hold for every graph. */
    private static final String SAVED_ALL = "Texture graphs";

    /** The saved choice of whether nodes show swatches. */
    private static final String SWATCHES = "swatches";

    /**
     * Whether nodes show swatches; they make nodes taller, so a graph laid out without them can
     * overlap. -- GETTER -- Whether nodes show swatches.
     *
     * @return True if they do.
     */
    @Getter private boolean swatches = true;

    /**
     * Show swatches on the nodes or not, remembered between runs.
     *
     * @param show Whether to show them.
     */
    public void setSwatches(boolean show) {
        swatches = show;
        SavedState.put(SAVED_ALL, Map.of(SWATCHES, Boolean.toString(show)));
    }

    /**
     * Set up the tool with an empty graph.
     *
     * @param ui The UI, for the file dialogs.
     * @param textures Uploads swatches and maps.
     * @param background Where captures are written.
     * @param report Shows what happened in the workbench's status line.
     * @param show Shows a baked texture.
     * @param host Shows nodes in the Viewer and maps on the 3D view's shape.
     */
    public GraphTool(
            @NonNull UI ui,
            @NonNull Textures textures,
            @NonNull Executor background,
            @NonNull Consumer<String> report,
            @NonNull Consumer<Path> show,
            @NonNull GraphPreviews.Host host) {
        this.ui = ui;
        this.report = report;
        this.show = show;
        this.host = host;
        library.getNodeTypes()
                .bindKey('1', CoreNodes.CONSTANT)
                .bindKey('A', "math/add")
                .bindKey('M', "math/multiply")
                .bindKey('L', "math/lerp");
        texture = new TextureGraph(library);
        history = new GraphHistory(texture.getGraph());
        parameterPanel =
                new ParameterPanel(
                        texture,
                        this::folder,
                        this::settingsChanged,
                        this::revalidate,
                        this::bakeUsers,
                        report);
        previews =
                new GraphPreviews(
                        textures, background, host, library, texture, evaluator, this::folder);
        previews.onSeedPicked(
                seed -> {
                    texture.setSeed(seed);
                    settingsChanged();
                });
        final Map<String, String> saved = SavedState.get(SAVED_ALL);
        swatches = saved == null || !"false".equals(saved.get(SWATCHES));
        editor =
                new GraphEditor("graph-canvas", history)
                        .validator(this::validate)
                        .previews(id -> swatches ? previews.preview(id) : null)
                        .pinTooltips(previews::describePin)
                        .typeTooltips(TextureHelp::node)
                        .nodeKey(Key.D, previews::toggleShown)
                        .nodeMenuItems(this::nodeMenuItems);
    }

    /**
     * The graph panel's items in a node's menu: showing it in the Viewer, and measuring it.
     *
     * @param id The node.
     */
    private void nodeMenuItems(String id) {
        final boolean isShown = id.equals(previews.getShown());
        if (IkGui.menuItem(isShown ? "Stop showing in the Viewer" : "Show in the Viewer", "D")) {
            previews.toggleShown(id);
        }
        if (IkGui.menuItem("Measure")) {
            final String result = previews.measure(id);
            report.accept(
                    result == null ? id + " has nothing to measure yet" : "Measured " + result);
        }
        final Graph.Node node = history.getGraph().node(id);
        if (node != null && node.getType().startsWith(SubgraphNodes.TYPE_PREFIX)) {
            IkGui.separator();
            if (IkGui.menuItem("Open subgraph")) {
                openSubgraph(node.getType());
            }
        }
        if (IkGui.menuItem("Make subgraph from selection...", null, false, file != null)) {
            askToMakeSubgraph();
        }
    }

    /**
     * Open the subgraph a node places, remembering this graph to go back to.
     *
     * @param id The node.
     * @return True if it was opened.
     */
    public boolean openSubgraphOf(@NonNull String id) {
        final Graph.Node node = history.getGraph().node(id);
        if (node == null || !node.getType().startsWith(SubgraphNodes.TYPE_PREFIX)) {
            return false;
        }
        openSubgraph(node.getType());
        return !parents.isEmpty();
    }

    /**
     * Open the subgraph a node type places, remembering this graph to go back to.
     *
     * @param type The node's type.
     */
    private void openSubgraph(String type) {
        final Path subgraph = SubgraphNodes.fileOf(folder(), type);
        if (subgraph == null || file == null) {
            return;
        }
        if (history.isDirty()) {
            report.accept("Save the graph before opening one of its subgraphs");
            return;
        }
        final Path parent = file;
        if (open(subgraph)) {
            parents.push(parent);
        }
    }

    /** Go back to the graph the open subgraph was opened from. */
    public void back() {
        if (parents.isEmpty()) {
            return;
        }
        if (history.isDirty()) {
            report.accept("Save the subgraph before going back");
            return;
        }
        open(parents.pop());
    }

    /** Ask where to save a subgraph made from the selection, then make it. */
    private void askToMakeSubgraph() {
        final Set<String> chosen = new HashSet<>(editor.getSelection());
        if (chosen.isEmpty() || file == null) {
            report.accept("Select the nodes to make a subgraph of, in a saved graph");
            return;
        }
        ui.saveFile(
                "Save subgraph",
                file.getParent(),
                "subgraph" + SUFFIX,
                target -> {
                    if (target != null) {
                        makeSubgraph(chosen, target);
                    }
                },
                "yml");
    }

    /**
     * Make a subgraph from nodes and put it in their place, as one step to undo.
     *
     * @param chosen The nodes.
     * @param target The subgraph file to write.
     * @return The node placing it, or null if it couldn't be made.
     */
    public @Nullable String makeSubgraph(@NonNull Set<String> chosen, @NonNull Path target) {
        final Path folder = folder();
        if (folder == null) {
            report.accept("Save the graph before making a subgraph");
            return null;
        }
        final SubgraphMaker.Made made;
        try {
            made = SubgraphMaker.make(texture, folder, chosen, target.toAbsolutePath());
        } catch (IOException | IllegalArgumentException e) {
            status = "Can't make the subgraph: " + e.getMessage();
            report.accept(status);
            return null;
        }
        SubgraphNodes.refresh(made.type(), folder, library, history.getGraph());
        subgraphVersions.put(
                made.type(), SubgraphNodes.version(SubgraphNodes.fileOf(folder, made.type())));
        final String[] placed = new String[1];
        history.edit("Make subgraph", graph -> placed[0] = SubgraphMaker.replace(graph, made));
        editor.select(List.of(placed[0]));
        editor.revalidate();
        status = "";
        report.accept("Made " + target.getFileName() + " from " + made.nodes().size() + " nodes");
        return placed[0];
    }

    /**
     * Keep the subgraph node types up to date: those the graph places and those the search offers,
     * registered again when their files change, so their pins, parameters and every swatch reading
     * them follow; those no longer near the graph leave the search. Done every second on its own.
     */
    public void refreshSubgraphs() {
        final Path folder = folder();
        final Graph graph = history.getGraph();
        final Set<String> wanted = new HashSet<>();
        for (Graph.Node node : graph.nodes()) {
            if (node.getType().startsWith(SubgraphNodes.TYPE_PREFIX)) {
                wanted.add(node.getType());
            }
        }
        if (folder != null) {
            for (Path near : SubgraphNodes.near(folder, file)) {
                wanted.add(SubgraphNodes.typeFor(folder, near));
            }
        }
        boolean changed = false;
        for (String type : wanted) {
            final Path subgraph = SubgraphNodes.fileOf(folder, type);
            final String version = subgraph == null ? "" : SubgraphNodes.version(subgraph);
            if (!version.equals(subgraphVersions.get(type))
                    || library.getNodeTypes().get(type) == null) {
                SubgraphNodes.refresh(type, folder, library, graph);
                subgraphVersions.put(type, version);
                changed = true;
            }
        }
        for (NodeTypes.NodeType type : List.copyOf(library.getNodeTypes().all())) {
            if (type.id().startsWith(SubgraphNodes.TYPE_PREFIX) && !wanted.contains(type.id())) {
                library.unregister(type.id());
                subgraphVersions.remove(type.id());
            }
        }
        if (changed) {
            editor.revalidate();
        }
        subgraphsChecked = System.nanoTime();
    }

    /** Keep the swatches up to date, and save the view while it changes. */
    private void updatePreviews() {
        // Files are read again when the index sees a change, else now and then without one
        final var indexed = index == null ? null : index.get();
        if (indexed != null
                ? indexed != checkedIndex
                : System.nanoTime() - subgraphsChecked > SUBGRAPH_CHECK_NANOS) {
            checkedIndex = indexed;
            refreshSubgraphs();
            refreshInstances();
        }
        previews.update();
        updateInstanceSwatches();
        if (file == null) {
            return;
        }
        if (viewSettles > 0) {
            --viewSettles;
            return;
        }
        final Vector2f center = editor.getViewCenter();
        final Map<String, String> view = new LinkedHashMap<>();
        view.put(VIEW_X, Integer.toString(Math.round(center.x)));
        view.put(VIEW_Y, Integer.toString(Math.round(center.y)));
        view.put(VIEW_ZOOM, String.format(Locale.ROOT, "%.3f", editor.getCanvas().getZoom()));
        if (previews.getShown() != null) {
            view.put(VIEW_SHOWN, previews.getShown());
        }
        SavedState.put(SAVED + file, view);
    }

    /** Show the view saved for the graph's file: its pan, zoom and shown node. */
    private void restoreView() {
        viewSettles = 3;
        final Map<String, String> view = file == null ? null : SavedState.get(SAVED + file);
        if (view == null) {
            return;
        }
        try {
            editor.setView(
                    Float.parseFloat(view.getOrDefault(VIEW_X, "0")),
                    Float.parseFloat(view.getOrDefault(VIEW_Y, "0")),
                    Float.parseFloat(view.getOrDefault(VIEW_ZOOM, "1")));
        } catch (NumberFormatException e) {
            log.debug("Ignoring a broken saved view for {}", file);
        }
        final String shownNode = view.get(VIEW_SHOWN);
        if (shownNode != null && history.getGraph().node(shownNode) != null) {
            previews.show(shownNode);
        }
    }

    /**
     * The graph's problems by node: what evaluation reports, and Outputs beyond the first.
     *
     * @param graph The graph.
     * @return Each node's problem.
     */
    Map<String, String> validate(@NonNull Graph graph) {
        final Map<String, String> errors = new LinkedHashMap<>();
        final Evaluator.Settings settings = texture.settings(folder());
        int outputs = 0;
        for (Graph.Node node : graph.nodes()) {
            final NodeTypes.NodeType type = graph.typeOf(node.getId());
            if (type == null) {
                continue;
            }
            if (type.id().startsWith(SubgraphNodes.OUTPUT_PREFIX)) {
                evaluator.input(graph, settings, node.getId(), SubgraphNodes.OUTPUT_IN);
                continue;
            }
            if (OutputNodes.isOutput(type.id())) {
                if (++outputs > 1) {
                    errors.put(node.getId(), "A graph has one Output");
                }
                for (NodeTypes.Pin pin : type.inputs()) {
                    evaluator.input(graph, settings, node.getId(), pin.name());
                }
                continue;
            }
            if (!type.outputs().isEmpty() && !NodeTypes.isEditorType(type.id())) {
                evaluator.output(graph, settings, node.getId(), type.outputs().getFirst().name());
            }
        }
        for (Map.Entry<String, String> error : evaluator.getErrors().entrySet()) {
            if (graph.node(error.getKey()) != null) {
                errors.putIfAbsent(error.getKey(), error.getValue());
            }
        }
        return errors;
    }

    /**
     * The folder relative file names start from: the graph file's.
     *
     * @return The folder, or null for a graph not saved yet.
     */
    private @Nullable Path folder() {
        return file == null ? null : file.getParent();
    }

    /**
     * The panel's content: a toolbar, then the editor filling the rest.
     *
     * @return The content.
     */
    public Node<?> content() {
        // Grows to the panel, so the canvas is laid out as tall as it is drawn and centers right
        return new Column("graph-root")
                .gap(4)
                .height(Sizing.grow())
                .add(
                        new Immediate("graph-toolbar", this::drawToolbar)
                                .height(Sizing.fixed(TOOLBAR_HEIGHT)),
                        editor.getCanvas());
    }

    /**
     * Draw the toolbar: new, open, save, bake, undo and redo, and the file.
     *
     * @param frame The current frame.
     */
    private void drawToolbar(UiFrame frame) {
        updatePreviews();
        if (instanceFile != null) {
            if (IkGui.button("Open parent")) {
                frame.fire(this::openParent);
            }
            IkGui.sameLine();
        }
        if (!parents.isEmpty()) {
            if (IkGui.button(
                    "Back to " + SubgraphNodes.titleOf(parents.peek().getFileName().toString()))) {
                frame.fire(this::back);
            }
            IkGui.sameLine();
        }
        if (IkGui.button("New")) {
            frame.fire(
                    () ->
                            beforeReplacing.accept(
                                    () -> {
                                        parents.clear();
                                        newGraph();
                                    }));
        }
        IkGui.sameLine();
        if (IkGui.button("Open...")) {
            frame.fire(
                    () ->
                            ui.openFile(
                                    "Open texture graph",
                                    file == null ? null : file.toAbsolutePath().getParent(),
                                    chosen -> {
                                        if (chosen != null) {
                                            beforeReplacing.accept(
                                                    () -> {
                                                        parents.clear();
                                                        open(chosen);
                                                    });
                                        }
                                    },
                                    "yml"));
        }
        IkGui.sameLine();
        if (IkGui.button("Save...")) {
            frame.fire(this::askToSave);
        }
        IkGui.sameLine();
        if (IkGui.button("Bake")) {
            frame.fire(this::bake);
        }
        IkGui.sameLine();
        IkGui.setNextItemWidth(150);
        if (IkGui.beginCombo("##starter", "From a starter")) {
            for (Path starter : starters()) {
                if (IkGui.selectable(starterName(starter))) {
                    frame.fire(
                            () ->
                                    beforeReplacing.accept(
                                            () -> {
                                                parents.clear();
                                                openStarter(starter);
                                            }));
                }
            }
            IkGui.endCombo();
        }
        IkGui.sameLine();
        if (IkGui.checkbox("Swatches", swatches)) {
            frame.fire(() -> setSwatches(!swatches));
        }
        IkGui.sameLine();
        // With the workbench's stack, the last edit in any editor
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
                (instanceFile != null
                                ? instanceFile.getFileName()
                                        + " (an instance of "
                                        + file.getFileName()
                                        + ")"
                                : file == null
                                        ? "New texture graph"
                                        : file.getFileName().toString())
                        + (history.isDirty() ? " *" : "")
                        + (status.isEmpty() ? "" : "  " + status));
    }

    /**
     * Draw the selected node's details and parameters, or the graph's settings when no node is
     * selected, for the properties panel.
     *
     * @param frame The current frame.
     */
    public void drawProperties(@NonNull UiFrame frame) {
        finishPicking(frame);
        final Graph graph = history.getGraph();
        IkGui.textWrapped(
                String.format(
                        "%d nodes, %d links. Drag from a pin to link; Tab or a drop on empty"
                                + " space adds a node; hold 1, A, M or L and click to place one."
                                + " Right-click for more.",
                        graph.nodes().size(), graph.links().size()));
        if (editor.getSelection().size() != 1) {
            if (editor.getSelection().isEmpty()) {
                drawGraphSettings(frame);
            } else {
                IkGui.textDisabled(editor.getSelection().size() + " nodes selected");
            }
            previews.drawProperties(frame);
            return;
        }
        final String id = editor.getSelection().iterator().next();
        final NodeTypes.NodeType type = graph.typeOf(id);
        if (type == null) {
            return;
        }
        IkGui.separator();
        IkGui.textWrapped(type.title() + "  (" + id + ", " + type.id() + ")");
        final String about = TextureHelp.node(type.id());
        if (about != null) {
            // Wrapped at the panel's edge, gray
            IkGui.pushTextWrapPos();
            IkGui.textDisabled(about);
            IkGui.popTextWrapPos();
        }
        final String error = editor.errorOf(id);
        if (error != null) {
            IkGui.textWrapped(error);
        }
        if (type.params().isEmpty()) {
            IkGui.textDisabled("No parameters");
            previews.drawProperties(frame);
            return;
        }
        if (IkGui.beginTable("params", 2, TableFlags.ROW_BACKGROUND)) {
            for (NodeTypes.Param param : type.params()) {
                final String value = graph.param(id, param.name());
                field(
                        id + "/" + param.name(),
                        param.name(),
                        TextureHelp.param(type.id(), param.name()),
                        value,
                        edited -> frame.fire(() -> editor.setParam(id, param.name(), edited)),
                        picked -> frame.fire(() -> pickParam(id, param.name(), picked)));
            }
            IkGui.endTable();
        }
        if (type.params().stream().anyMatch(p -> Evaluator.SEED.equals(p.name()))) {
            if (IkGui.button("New seed")) {
                final String seed =
                        Long.toString(
                                java.util.concurrent.ThreadLocalRandom.current()
                                        .nextInt(1, 100_000));
                frame.fire(() -> editor.setParam(id, Evaluator.SEED, seed));
            }
            if (IkGui.isItemHovered()) {
                IkGui.setTooltip(
                        "Give this node a seed of its own, leaving the others as they are. An"
                                + " empty seed is the graph's seed mixed with the node's ID;"
                                + " $name reads a seed parameter, so instances can set it.");
            }
        }
        previews.drawProperties(frame);
    }

    /**
     * Draw the graph's own settings: tile size, seed and what it bakes to.
     *
     * @param frame The current frame.
     */
    private void drawGraphSettings(UiFrame frame) {
        IkGui.separator();
        IkGui.textUnformatted("Texture graph");
        if (instanceFile != null) {
            IkGui.textWrapped(
                    "An instance: the graph is shown read-only, and its settings and parameters"
                            + " below are the instance's. Saving writes only what differs from"
                            + " its parent.");
        }
        if (!IkGui.beginTable("graph-settings", 2, TableFlags.ROW_BACKGROUND)) {
            return;
        }
        if (instanceFile == null) {
            field(
                    "graph/width",
                    "Width",
                    "How wide the tile is, in pixels.",
                    Integer.toString(texture.getWidth()),
                    edited -> frame.fire(() -> setSize(edited, true)));
            field(
                    "graph/height",
                    "Height",
                    "How tall the tile is, in pixels.",
                    Integer.toString(texture.getHeight()),
                    edited -> frame.fire(() -> setSize(edited, false)));
        }
        field(
                "graph/seed",
                "Seed",
                "The graph's seed, mixed into every node's; the seed grid tries others side"
                        + " by side.",
                Long.toString(texture.getSeed()),
                edited ->
                        frame.fire(
                                () -> {
                                    try {
                                        texture.setSeed(Long.parseLong(edited.trim()));
                                        settingsChanged();
                                    } catch (NumberFormatException e) {
                                        report.accept("A seed is a whole number");
                                    }
                                }));
        field(
                "graph/data",
                "Content folder",
                "The content (data) folder models are read from and textures baked into,"
                        + " relative to the graph.",
                texture.getData() == null ? "" : texture.getData(),
                edited ->
                        frame.fire(
                                () -> {
                                    texture.setData(edited.isBlank() ? null : edited.trim());
                                    settingsChanged();
                                }));
        field(
                "graph/texture",
                "Texture",
                "The texture it bakes to under the content folder, like block/oak_planks.",
                texture.getTexture() == null ? "" : texture.getTexture(),
                edited ->
                        frame.fire(
                                () -> {
                                    texture.setTexture(edited.isBlank() ? null : edited.trim());
                                    settingsChanged();
                                }));
        field(
                "graph/model",
                "Model",
                "The model whose UVs place each face's tile, like block/cube_all; the 3D"
                        + " view shows the maps on it.",
                texture.getModel() == null ? "" : texture.getModel(),
                edited ->
                        frame.fire(
                                () -> {
                                    texture.setModel(edited.isBlank() ? null : edited.trim());
                                    settingsChanged();
                                }));
        field(
                "graph/maps",
                "Maps folder",
                "Where the maps are also written as PNGs, relative to the graph; empty for"
                        + " none.",
                texture.getMaps() == null ? "" : texture.getMaps(),
                edited ->
                        frame.fire(
                                () -> {
                                    texture.setMaps(edited.isBlank() ? null : edited.trim());
                                    settingsChanged();
                                }));
        IkGui.endTable();
        parameterPanel.draw(frame);
        if (instanceFile == null && file != null) {
            drawInstances(frame);
        }
    }

    /**
     * Draw the instances near the graph, each a swatch of its Output's color made with the graph as
     * it is now, and a button making a new one.
     *
     * @param frame The current frame.
     */
    private void drawInstances(UiFrame frame) {
        IkGui.separator();
        IkGui.textUnformatted("Instances");
        boolean first = true;
        for (Path instance : nearInstances) {
            if (!first) {
                IkGui.sameLine();
            }
            first = false;
            if (previews.drawSwatch(instance.toString(), INSTANCE_SWATCH)) {
                frame.fire(() -> beforeReplacing.accept(() -> openInstance(instance)));
            }
            if (IkGui.isItemHovered()) {
                IkGui.setTooltip(instance.getFileName() + "; click to open it");
            }
        }
        if (IkGui.button("New instance...")) {
            frame.fire(this::askNewInstance);
        }
    }

    /** Ask where to save a new instance of the graph, then make it. */
    private void askNewInstance() {
        if (file == null) {
            return;
        }
        final String stem = SubgraphNodes.titleOf(file.getFileName().toString());
        ui.saveFile(
                "New texture instance",
                file.getParent(),
                stem + "_variant" + TextureInstance.SUFFIX,
                chosen -> {
                    if (chosen != null) {
                        newInstance(chosen, null);
                    }
                },
                "yml");
    }

    /**
     * Make an instance of the open graph, changing nothing yet but its texture's name.
     *
     * @param target The instance file.
     * @param textureName Its texture's name, or null for the graph's folder of textures and the
     *     file's name.
     * @return True if it was written.
     */
    public boolean newInstance(@NonNull Path target, @Nullable String textureName) {
        if (file == null || instanceFile != null) {
            report.accept("Open a saved graph to make an instance of it");
            return false;
        }
        final Path absolute = target.toAbsolutePath().normalize();
        final TextureInstance instance = new TextureInstance();
        instance.setParent(
                TextureInstance.rebase(
                        absolute.getParent(), file.getParent(), file.getFileName().toString()));
        String name = textureName;
        if (name == null && texture.getTexture() != null) {
            final String stem = absolute.getFileName().toString();
            final String own = stem.substring(0, stem.length() - TextureInstance.SUFFIX.length());
            final int slash = texture.getTexture().lastIndexOf('/');
            name = (slash < 0 ? "" : texture.getTexture().substring(0, slash + 1)) + own;
        }
        instance.setTexture(name);
        try {
            Files.writeString(absolute, instance.write());
        } catch (IOException e) {
            report.accept("Can't write " + absolute.getFileName() + ": " + e.getMessage());
            return false;
        }
        refreshInstances();
        report.accept("Made the instance " + absolute.getFileName());
        return true;
    }

    /** Find the instances near the open graph whose graph it is. */
    public void refreshInstances() {
        if (file == null || instanceFile != null) {
            setNearInstances(List.of());
            return;
        }
        final List<Path> found = new java.util.ArrayList<>();
        try (java.util.stream.Stream<Path> files = Files.walk(file.getParent(), INSTANCE_DEPTH)) {
            for (Path candidate :
                    files.filter(f -> f.toString().endsWith(TextureInstance.SUFFIX))
                            .sorted()
                            .toList()) {
                final TextureInstance.Chain chain = TextureInstance.chain(candidate);
                if (file.equals(chain.graph())) {
                    found.add(candidate.toAbsolutePath().normalize());
                }
            }
        } catch (IOException | java.io.UncheckedIOException e) {
            log.debug("Can't look for instances of {}", file, e);
        }
        setNearInstances(found);
    }

    /**
     * Keep a new list of nearby instances, dropping the swatches of those gone.
     *
     * @param found The instances.
     */
    private void setNearInstances(List<Path> found) {
        for (Path old : nearInstances) {
            if (!found.contains(old)) {
                previews.removeSwatch(old.toString());
                instanceEvaluators.remove(old);
                instanceSwatches.remove(old);
            }
        }
        if (!found.equals(nearInstances)) {
            instancesFor = Long.MIN_VALUE;
        }
        nearInstances = List.copyOf(found);
    }

    /** Make the nearby instances' swatches again once the graph or what it reads changed. */
    private void updateInstanceSwatches() {
        final Path folder = folder();
        if (nearInstances.isEmpty() || folder == null) {
            return;
        }
        final long stamp = history.getChanges() * 31 + revalidations;
        if (stamp == instancesFor) {
            return;
        }
        instancesFor = stamp;
        for (Path instance : nearInstances) {
            final TextureInstance.Chain chain = TextureInstance.chain(instance);
            final List<String> problems = new java.util.ArrayList<>(chain.problems());
            final TextureGraph applied =
                    TextureInstance.resolve(chain, texture, chain.instances().size(), problems);
            final Graph graph = applied.getGraph();
            final Graph.Node output =
                    graph.nodes().stream()
                            .filter(node -> OutputNodes.isOutput(node.getType()))
                            .findFirst()
                            .orElse(null);
            final Plane plane =
                    output == null
                            ? null
                            : instanceEvaluators
                                    .computeIfAbsent(instance, i -> new Evaluator(library))
                                    .input(
                                            graph,
                                            applied.settings(folder),
                                            output.getId(),
                                            "color");
            if (plane == null) {
                previews.removeSwatch(instance.toString());
                instanceSwatches.remove(instance);
            } else {
                previews.putSwatch(instance.toString(), plane, TexturePins.COLOR);
                instanceSwatches.put(instance, plane);
            }
        }
    }

    /**
     * Open an instance: its graph, read-only, with its values, which its settings and parameters
     * then edit.
     *
     * @param path The instance file.
     * @return True if it was opened.
     */
    public boolean openInstance(@NonNull Path path) {
        final Path absolute = path.toAbsolutePath().normalize();
        final TextureInstance.Chain chain = TextureInstance.chain(absolute);
        if (chain.graph() == null) {
            status =
                    "Can't open "
                            + absolute.getFileName()
                            + ": "
                            + String.join("; ", chain.problems());
            report.accept(status);
            return false;
        }
        if (!open(chain.graph())) {
            return false;
        }
        final List<String> problems = new java.util.ArrayList<>(chain.problems());
        final int count = chain.instances().size();
        final TextureGraph base = TextureInstance.resolve(chain, texture, count - 1, problems);
        final TextureGraph edited = TextureInstance.resolve(chain, texture, count, problems);
        texture.setSeed(edited.getSeed());
        texture.setData(edited.getData());
        texture.setMaps(edited.getMaps());
        texture.setTexture(edited.getTexture());
        texture.setModel(edited.getModel());
        for (GraphParameter parameter : edited.getParameters()) {
            texture.putParameter(parameter);
        }
        texture.setSharedOverrides(edited.getSharedOverrides());
        final Map<String, String> parentValues = new LinkedHashMap<>();
        base.resolveParameters(folder(), new java.util.ArrayList<>())
                .forEach((name, parameter) -> parentValues.put(name, parameter.value()));
        parameterPanel.setParentValues(parentValues);
        instanceFile = absolute;
        instanceChain = chain;
        instanceBase = base;
        history.setLocked(true);
        history.markSaved();
        setNearInstances(List.of());
        evaluator.clear();
        previews.clear();
        editor.revalidate();
        status = problems.isEmpty() ? "" : String.join("; ", problems);
        report.accept(
                "Opened the instance "
                        + absolute.getFileName()
                        + " of "
                        + chain.graph().getFileName()
                        + (problems.isEmpty() ? "" : " with " + problems.size() + " problems"));
        return true;
    }

    /** Leave an instance, back to editing graphs. */
    private void leaveInstance() {
        instanceFile = null;
        instanceChain = null;
        instanceBase = null;
        history.setLocked(false);
        parameterPanel.setParentValues(null);
    }

    /** Open the open instance's parent: the graph, or the instance it changes. */
    public void openParent() {
        if (instanceFile == null || instanceChain == null) {
            return;
        }
        if (history.isDirty()) {
            report.accept("Save the instance before opening its parent");
            return;
        }
        final Path parent =
                instanceFile
                        .getParent()
                        .resolve(instanceChain.last().instance().getParent())
                        .toAbsolutePath()
                        .normalize();
        if (parent.toString().endsWith(TextureInstance.SUFFIX)) {
            openInstance(parent);
        } else {
            open(parent);
        }
    }

    /**
     * Save the open instance: only what differs from its parent, and values for parameters the
     * graph doesn't have, which are kept as they were.
     *
     * @param path The file.
     * @return True if it was written.
     */
    private boolean saveInstance(Path path) {
        final Path absolute = path.toAbsolutePath().normalize();
        final TextureInstance was = instanceChain.last().instance();
        final TextureInstance saved =
                TextureInstance.between(
                        TextureInstance.rebase(
                                absolute.getParent(), instanceFile.getParent(), was.getParent()),
                        absolute.getParent(),
                        file.getParent(),
                        instanceBase,
                        texture);
        final Map<String, GraphParameter> readable =
                texture.resolveParameters(folder(), new java.util.ArrayList<>());
        was.getValues()
                .forEach(
                        (name, value) -> {
                            if (!readable.containsKey(name)) {
                                saved.setValue(name, value);
                            }
                        });
        try {
            Files.writeString(absolute, saved.write());
        } catch (IOException e) {
            status = "Can't save: " + e.getMessage();
            report.accept(status);
            return false;
        }
        instanceFile = absolute;
        instanceChain = TextureInstance.chain(absolute);
        history.markSaved();
        status = "";
        report.accept(SAVED_REPORT + absolute.getFileName());
        return true;
    }

    /**
     * Bake again every graph that reads a shared parameter file just saved, and every instance of
     * those graphs, shipping each as {@code bin/buildTextures} would. The asset index names them
     * when it knows the file; otherwise graphs in the folder above the open graph's, and below it,
     * are searched, as {@code art/textures/*} graphs share files there.
     *
     * @param shared The shared file.
     * @return How many graphs and instances baked.
     */
    public int bakeUsers(@NonNull Path shared) {
        editor.revalidate();
        final Path sharedFile = shared.toAbsolutePath().normalize();
        final List<String> problems = new java.util.ArrayList<>();
        final List<Path> graphs = new java.util.ArrayList<>();
        final List<Path> instances = new java.util.ArrayList<>();
        final com.ikalagaming.converter.index.AssetIndex.Snapshot snapshot =
                index == null ? null : index.get();
        if (snapshot != null && snapshot.entry(sharedFile) != null) {
            for (com.ikalagaming.converter.index.AssetIndex.Link link :
                    snapshot.usedBy(sharedFile)) {
                if (link.file() != null && link.file().toString().endsWith(SUFFIX)) {
                    graphs.add(link.file());
                }
            }
            // Instances of those graphs, and of those instances, down the chain
            final java.util.Deque<Path> parents = new java.util.ArrayDeque<>(graphs);
            while (!parents.isEmpty()) {
                for (com.ikalagaming.converter.index.AssetIndex.Link link :
                        snapshot.usedBy(parents.pop())) {
                    if ("parent".equals(link.label())
                            && link.file() != null
                            && !instances.contains(link.file())) {
                        instances.add(link.file());
                        parents.add(link.file());
                    }
                }
            }
        } else if (file != null) {
            final Path root =
                    file.getParent().getParent() == null
                            ? file.getParent()
                            : file.getParent().getParent();
            try (java.util.stream.Stream<Path> files = Files.walk(root)) {
                for (Path graphFile :
                        files.filter(f -> f.toString().endsWith(SUFFIX)).sorted().toList()) {
                    if (readsShared(graphFile, sharedFile)) {
                        graphs.add(graphFile.toAbsolutePath().normalize());
                    }
                }
            } catch (IOException e) {
                problems.add(e.getMessage());
            }
        }
        int baked = 0;
        for (Path graphFile : graphs.stream().sorted().toList()) {
            baked += bakeUser(graphFile, problems);
        }
        for (Path instance : instances.stream().sorted().toList()) {
            final TextureInstance.Chain chain = TextureInstance.chain(instance);
            final List<String> read = new java.util.ArrayList<>();
            final TextureGraph graph = TextureInstance.readGraph(chain, read);
            if (graph == null || chain.graph() == null) {
                problems.add(instance.getFileName() + ": " + String.join("; ", read));
                continue;
            }
            final TextureGraph resolved =
                    TextureInstance.resolve(chain, graph, chain.instances().size(), read);
            baked +=
                    shipped(
                            instance,
                            TextureInstance.bake(instance),
                            resolved,
                            chain.graph().getParent(),
                            problems);
        }
        status =
                SAVED_REPORT
                        + shared.getFileName()
                        + "; baked "
                        + baked
                        + " graphs and instances reading it"
                        + (problems.isEmpty() ? "" : ", problems: " + String.join("; ", problems));
        report.accept(status);
        return baked;
    }

    /**
     * Bake a graph file and ship what it made. A graph that can't all be read isn't baked, since
     * what is missing would be missing from its maps too.
     *
     * @param graphFile The graph.
     * @param problems Gets what went wrong.
     * @return 1 if it baked and shipped, else 0.
     */
    static int bakeUser(@NonNull Path graphFile, @NonNull List<String> problems) {
        final TextureGraph graph = new TextureGraph(TextureLibraries.standard());
        try {
            final List<String> unread =
                    graph.read(Files.readString(graphFile), graphFile.getParent());
            if (!unread.isEmpty()) {
                problems.add(graphFile.getFileName() + ": " + String.join("; ", unread));
                return 0;
            }
        } catch (IOException | RuntimeException e) {
            problems.add(graphFile.getFileName() + ": " + e.getMessage());
            return 0;
        }
        final Baker.Result result =
                Baker.bake(graph, new Evaluator(graph.getLibrary()), graphFile.getParent(), null);
        return shipped(graphFile, result, graph, graphFile.getParent(), problems);
    }

    /**
     * Whether a graph file lists a shared parameter file.
     *
     * @param graphFile The graph.
     * @param shared The shared file, absolute.
     * @return True if it reads it.
     */
    private static boolean readsShared(Path graphFile, Path shared) {
        final TextureGraph other = new TextureGraph(TextureLibraries.standard());
        try {
            other.read(Files.readString(graphFile), graphFile.getParent());
        } catch (IOException | RuntimeException e) {
            return false;
        }
        return other.getShared().stream()
                .anyMatch(
                        name ->
                                graphFile
                                        .getParent()
                                        .resolve(name)
                                        .toAbsolutePath()
                                        .normalize()
                                        .equals(shared));
    }

    /**
     * Ship what a bake made, noting problems.
     *
     * @param source The graph or instance baked.
     * @param result The bake.
     * @param texture The graph with its values, for where it ships.
     * @param graphFolder The graph's folder.
     * @param problems Gets what went wrong, and maps left over from earlier bakes.
     * @return 1 if it baked and shipped, else 0.
     */
    private static int shipped(
            Path source,
            Baker.Result result,
            TextureGraph texture,
            Path graphFolder,
            List<String> problems) {
        if (!result.ok()) {
            problems.add(source.getFileName() + ": " + String.join("; ", result.problems()));
            return 0;
        }
        for (String leftOver : BuildTextures.leftOver(result)) {
            problems.add(source.getFileName() + ": " + leftOver);
        }
        final List<Path> maps = new java.util.ArrayList<>(result.written());
        maps.addAll(result.unchanged());
        final String shipping = ship(texture, graphFolder, baseOf(maps), maps);
        if (shipping.startsWith("; can't")) {
            problems.add(source.getFileName() + shipping);
            return 0;
        }
        return 1;
    }

    /**
     * The base color map among baked maps: the PNG whose name has no map suffix.
     *
     * @param maps The maps.
     * @return It, or null.
     */
    private static @Nullable Path baseOf(List<Path> maps) {
        return maps.stream()
                .filter(f -> !f.getFileName().toString().matches(".*\\.[a-z]+\\.png"))
                .findFirst()
                .orElse(null);
    }

    /**
     * Set the tile's width or height.
     *
     * @param text The size, in pixels.
     * @param width Whether it is the width.
     */
    private void setSize(String text, boolean width) {
        try {
            final int size = Math.clamp(Integer.parseInt(text.trim()), 1, TextureGraph.MAX_SIZE);
            if (width) {
                texture.setWidth(size);
            } else {
                texture.setHeight(size);
            }
            settingsChanged();
        } catch (NumberFormatException e) {
            report.accept("A size is a whole number of pixels");
        }
    }

    /** The graph's settings changed: they are saved with it, so it is now unsaved. */
    private void settingsChanged() {
        history.markDirty();
    }

    /** Something the graph reads from outside changed, so evaluate it again. */
    private void revalidate() {
        ++revalidations;
        editor.revalidate();
    }

    /**
     * One editable row of a two column table, keeping its text while it is typed in.
     *
     * @param key Which field, unique in the panel.
     * @param label The row's label.
     * @param help What it is for, shown as a tooltip on its label and field, or null for none.
     * @param value The value now.
     * @param edited Gets the new text once the field is left or Enter is pressed.
     */
    private void field(
            String key,
            String label,
            @Nullable String help,
            String value,
            Consumer<String> edited) {
        field(key, label, help, value, edited, null);
    }

    /**
     * One editable row of a two column table, keeping its text while it is typed in, with a swatch
     * opening a color picker when it holds a color.
     *
     * @param key Which field, unique in the panel.
     * @param label The row's label.
     * @param help What it is for, shown as a tooltip on its label and field, or null for none.
     * @param value The value now.
     * @param edited Gets the new text once the field is left or Enter is pressed.
     * @param picked Gets each color picked as the picker is dragged, or null for no picker.
     */
    private void field(
            String key,
            String label,
            @Nullable String help,
            String value,
            Consumer<String> edited,
            @Nullable Consumer<String> picked) {
        IkGui.tableNextRow();
        IkGui.tableNextColumn();
        IkGui.textUnformatted(label);
        GraphEditor.itemTooltip(help);
        IkGui.tableNextColumn();
        if (picked != null && isHexColor(value)) {
            final String hex = value.trim();
            for (int c = 0; c < 3; ++c) {
                pickerColor[c] = Integer.parseInt(hex.substring(1 + 2 * c, 3 + 2 * c), 16) / 255f;
            }
            if (IkGui.colorEdit3(
                    "##pick-" + key,
                    pickerColor,
                    ColorEditFlags.NO_INPUTS | ColorEditFlags.NO_LABEL)) {
                picked.accept(hexOf(pickerColor));
            }
            GraphEditor.itemTooltip("Click to pick the color");
            IkGui.sameLine();
        }
        final IkString text = fields.computeIfAbsent(key, k -> new IkString(256));
        if (!key.equals(activeField) && !text.get().equals(value)) {
            // Undo, or another edit, changed it while it wasn't being typed in
            text.set(value, true);
        }
        IkGui.setNextItemWidth(-1);
        final boolean entered =
                IkGui.inputText("##" + key, text, InputTextFlags.ENTER_RETURNS_TRUE);
        GraphEditor.itemTooltip(help);
        if (IkGui.isItemActive()) {
            activeField = key;
        } else if (key.equals(activeField)) {
            activeField = null;
        }
        if ((entered || IkGui.isItemDeactivatedAfterEdit()) && !text.get().equals(value)) {
            edited.accept(text.get());
        }
    }

    /**
     * Whether a setting's text is one color, #RRGGBB, so it gets a picker.
     *
     * @param value The text.
     * @return True if a color.
     */
    static boolean isHexColor(@Nullable String value) {
        if (value == null) {
            return false;
        }
        final String hex = value.trim();
        if (hex.length() != HEX_LENGTH || hex.charAt(0) != '#') {
            return false;
        }
        for (int i = 1; i < HEX_LENGTH; ++i) {
            if (Character.digit(hex.charAt(i), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * A color as #RRGGBB.
     *
     * @param rgb Red, green and blue, 0 to 1.
     * @return The text.
     */
    static String hexOf(float[] rgb) {
        final StringBuilder out = new StringBuilder("#");
        for (int c = 0; c < 3; ++c) {
            out.append(
                    String.format(Locale.ROOT, "%02x", Math.round(Math.clamp(rgb[c], 0, 1) * 255)));
        }
        return out.toString();
    }

    /**
     * Set a node's color as its picker is dragged, so its swatch and what reads it follow, keeping
     * the graph from before so the whole drag is undone as one edit.
     *
     * @param node The node.
     * @param name The setting.
     * @param color The color, as #RRGGBB.
     */
    void pickParam(@NonNull String node, @NonNull String name, @NonNull String color) {
        if (history.isLocked()) {
            return;
        }
        final Graph graph = history.getGraph();
        if (pickingFrom == null) {
            pickingFrom = graph.copy();
        }
        graph.setParam(node, name, color);
        editor.revalidate();
    }

    /**
     * Record a color picked as one edit once the picker is let go.
     *
     * @param frame The current frame.
     */
    private void finishPicking(UiFrame frame) {
        if (pickingFrom == null || IkGui.isMouseDown(MouseButton.LEFT) || IkGui.isAnyItemActive()) {
            return;
        }
        final Graph before = pickingFrom;
        pickingFrom = null;
        frame.fire(() -> history.record("Set color", before));
    }

    /**
     * Put the graph's edits on the workbench's undo stack among other editors', undone through it,
     * with Ctrl+Z and Ctrl+Y handled by the workbench.
     *
     * @param shared The workbench's undo stack.
     */
    public void useHistory(@NonNull EditHistory shared) {
        this.shared = shared;
        parameterPanel.setHistory(shared);
        history.setOnRecord(name -> shared.push(new GraphStep(name, editor), null, false));
        editor.setUndoKeys(false);
    }

    /**
     * An edit of the graph, undone through its own history, which keeps the graphs.
     *
     * @param name What it is called.
     * @param editor The graph editor.
     */
    private record GraphStep(String name, GraphEditor editor) implements EditHistory.Step {
        @Override
        public void undo() {
            editor.undo();
        }

        @Override
        public void redo() {
            editor.redo();
        }
    }

    /** Forget the graph's edits, as when another graph is opened. */
    private void clearHistory() {
        history.clear();
        if (shared != null) {
            shared.forget(GraphStep.class::isInstance);
        }
    }

    /**
     * The file edits here are saved to: the open instance, else the graph.
     *
     * @return The file, or null for a new graph not saved yet.
     */
    public @Nullable Path editedFile() {
        return instanceFile != null ? instanceFile : file;
    }

    /**
     * Save the graph, or the open instance, to its own file.
     *
     * @return Whether it was written; false for a new graph without a file.
     */
    public boolean saveInPlace() {
        final Path target = editedFile();
        if (target == null) {
            report.accept("Save the new texture graph from its toolbar, to give it a file");
            return false;
        }
        return save(target);
    }

    /** Drop the edits not saved: open the instance or graph again, or start a new one. */
    public void discard() {
        final Path instance = instanceFile;
        final Path graph = file;
        if (instance != null) {
            openInstance(instance);
        } else if (graph != null) {
            open(graph);
        } else {
            newGraph();
        }
    }

    /** Start a new, empty graph. */
    public void newGraph() {
        leaveInstance();
        history.getGraph().restore(library.newGraph());
        clearHistory();
        editor.select(List.of());
        editor.getCanvas().forgetPanned();
        texture.setWidth(TextureGraph.DEFAULT_SIZE);
        texture.setHeight(TextureGraph.DEFAULT_SIZE);
        texture.setSeed(1);
        texture.setData(null);
        texture.setTexture(null);
        texture.setModel(null);
        texture.setMaps(null);
        texture.setShared(List.of());
        for (GraphParameter parameter : texture.getParameters()) {
            texture.removeParameter(parameter.name());
        }
        parameterPanel.clear();
        evaluator.clear();
        previews.clear();
        file = null;
        leftOut = 0;
        status = "";
        fields.clear();
    }

    /**
     * The starter graphs in the converter's data folder, made from nodes alone, to begin a texture
     * from.
     *
     * @return Their files, by name.
     */
    public List<Path> starters() {
        if (starterFiles == null) {
            final java.io.File folder =
                    com.ikalagaming.launcher.PluginFolder.getResource(
                            com.ikalagaming.converter.ConverterPlugin.PLUGIN_NAME,
                            com.ikalagaming.launcher.PluginFolder.ResourceType.DATA,
                            STARTERS);
            try (java.util.stream.Stream<Path> list = Files.list(folder.toPath())) {
                starterFiles = list.filter(f -> f.toString().endsWith(SUFFIX)).sorted().toList();
            } catch (IOException | RuntimeException e) {
                log.debug("No starter graphs at {}", folder, e);
                starterFiles = List.of();
            }
        }
        return starterFiles;
    }

    /**
     * A starter graph's name.
     *
     * @param file Its file.
     * @return The name without the suffix, with spaces for underscores.
     */
    public static String starterName(@NonNull Path file) {
        final String name = file.getFileName().toString();
        return name.substring(0, name.length() - SUFFIX.length()).replace('_', ' ');
    }

    /**
     * Open a starter graph as a new graph, not yet saved anywhere.
     *
     * @param starter The starter's file.
     * @return True if it was read.
     */
    public boolean openStarter(@NonNull Path starter) {
        if (!open(starter)) {
            return false;
        }
        file = null;
        history.markDirty();
        status = "From the " + starterName(starter) + " starter; save it to bake it";
        report.accept(status);
        return true;
    }

    /**
     * Open a texture graph file.
     *
     * @param path The file.
     * @return True if it was read.
     */
    public boolean open(@NonNull Path path) {
        leaveInstance();
        final TextureGraph read = new TextureGraph(library);
        final List<String> problems;
        try {
            problems = read.read(Files.readString(path), path.toAbsolutePath().getParent());
        } catch (IOException | RuntimeException e) {
            log.warn("Could not open the texture graph {}", path, e);
            status = "Can't open " + path.getFileName() + ": " + e.getMessage();
            report.accept(status);
            return false;
        }
        history.getGraph().restore(read.getGraph());
        clearHistory();
        editor.getCanvas().forgetPanned();
        texture.setWidth(read.getWidth());
        texture.setHeight(read.getHeight());
        texture.setSeed(read.getSeed());
        texture.setData(read.getData());
        texture.setTexture(read.getTexture());
        texture.setModel(read.getModel());
        texture.setMaps(read.getMaps());
        texture.setShared(read.getShared());
        for (GraphParameter parameter : texture.getParameters()) {
            texture.removeParameter(parameter.name());
        }
        for (GraphParameter parameter : read.getParameters()) {
            texture.putParameter(parameter);
        }
        parameterPanel.clear();
        evaluator.clear();
        previews.clear();
        editor.select(List.of());
        fields.clear();
        file = path.toAbsolutePath();
        leftOut =
                (int)
                        problems.stream()
                                .filter(problem -> problem.contains(GraphFile.UNKNOWN_TYPE))
                                .count();
        subgraphVersions.clear();
        refreshSubgraphs();
        refreshInstances();
        // The history starts over, so its change count can't tell the editor to check again
        editor.revalidate();
        host.showGraph();
        restoreView();
        status =
                problems.isEmpty()
                        ? ""
                        : problems.size() + " problems, left out: " + String.join("; ", problems);
        report.accept(
                "Opened "
                        + path.getFileName()
                        + (problems.isEmpty() ? "" : " with " + problems.size() + " problems"));
        return true;
    }

    /**
     * Save the graph to a file.
     *
     * @param path The file.
     * @return True if it was written.
     */
    public boolean save(@NonNull Path path) {
        if (instanceFile != null) {
            return saveInstance(path);
        }
        if (leftOut > 0 && path.toAbsolutePath().equals(file)) {
            status =
                    "Not saved: "
                            + leftOut
                            + " nodes of unknown types were left out when it opened, and saving"
                            + " over it would lose them. Bring their types back and open it"
                            + " again, or save it as another file";
            report.accept(status);
            return false;
        }
        final Path oldFolder = folder();
        final Path newFolder = path.toAbsolutePath().getParent();
        String text = texture.write();
        boolean rebased = false;
        if (oldFolder != null && !oldFolder.equals(newFolder)) {
            // Subgraphs are named from the graph's folder, each type once
            final java.util.Map<String, String> renamed = new java.util.HashMap<>();
            for (Graph.Node node : history.getGraph().nodes()) {
                final Path placed = SubgraphNodes.fileOf(oldFolder, node.getType());
                if (placed != null) {
                    renamed.put(node.getType(), SubgraphNodes.typeFor(newFolder, placed));
                }
            }
            if (!renamed.isEmpty()) {
                text = SubgraphMaker.renameTypes(text, renamed);
                rebased = true;
            }
        }
        try {
            Files.writeString(path, text);
        } catch (IOException e) {
            log.warn("Could not save the texture graph to {}", path, e);
            status = "Can't save: " + e.getMessage();
            report.accept(status);
            return false;
        }
        final boolean moved = file == null || !file.equals(path.toAbsolutePath());
        file = path.toAbsolutePath();
        if (moved) {
            // Relative file names now start somewhere else
            evaluator.clear();
        }
        history.markSaved();
        if (rebased) {
            // Read back, so the nodes have the types their new folder names them by
            open(path);
        }
        refreshSubgraphs();
        status = "";
        report.accept(SAVED_REPORT + path.getFileName());
        return true;
    }

    /**
     * After a bake, do what {@code bin/buildTextures} does for this texture: list its maps as baked
     * in their folder's {@code .gitignore}, and convert them to the shipped {@code .ika}.
     *
     * @param texture The graph with its values.
     * @param folder The graph's folder, or null if it isn't saved.
     * @param base The base color map baked, or null.
     * @param maps Every map baked or left as it was.
     * @return What happened, for the status, starting with a separator, or empty.
     */
    private static String ship(
            TextureGraph texture, @Nullable Path folder, @Nullable Path base, List<Path> maps) {
        try {
            BuildTextures.ignoreBaked(maps);
        } catch (IOException e) {
            return "; can't list the baked maps to ignore: " + e.getMessage();
        }
        final Path target = base == null || folder == null ? null : Baker.shipped(texture, folder);
        if (target == null) {
            return "; set the content folder and texture to ship it as .ika";
        }
        try {
            final com.ikalagaming.converter.texture.TextureConvert.Converted converted =
                    com.ikalagaming.converter.texture.TextureConvert.convert(
                            base, target, com.ikalagaming.converter.AssetConvert.version());
            return (converted.written() ? "; shipped " : "; unchanged ")
                    + target.getParent().getFileName()
                    + "/"
                    + target.getFileName();
        } catch (IOException | RuntimeException e) {
            return "; can't ship " + target.getFileName() + ": " + e.getMessage();
        }
    }

    /**
     * Bake the graph to its maps, and show the baked texture.
     *
     * @return What the bake did.
     */
    public Baker.Result bake() {
        if (file == null) {
            final Baker.Result result =
                    new Baker.Result(
                            List.of(), List.of(), List.of("Save the graph before baking it"));
            status = result.problems().getFirst();
            report.accept(status);
            return result;
        }
        if (instanceFile != null
                && (texture.getTexture() == null
                        || texture.getTexture().equals(instanceBase.getTexture()))) {
            status = "An instance names its own texture, so it doesn't bake over its parent's";
            report.accept(status);
            return new Baker.Result(List.of(), List.of(), List.of(status));
        }
        // Image files may have changed on disk since they were read
        evaluator.clear();
        final Baker.Result result = Baker.bake(texture, evaluator, file.getParent(), null);
        if (!result.ok()) {
            status = "Can't bake: " + String.join("; ", result.problems());
            report.accept(status);
            return result;
        }
        final List<Path> files = new java.util.ArrayList<>(result.written());
        files.addAll(result.unchanged());
        final Path base = baseOf(files);
        // Asked before shipping, which starts the list of baked maps it goes by
        final List<String> leftOver = BuildTextures.leftOver(result);
        status =
                "Baked: "
                        + result.written().size()
                        + " written, "
                        + result.unchanged().size()
                        + " unchanged"
                        + ship(texture, file.getParent(), base, files)
                        + (leftOver.isEmpty() ? "" : "; " + String.join("; ", leftOver));
        report.accept(status);
        if (base != null) {
            show.accept(base);
        }
        return result;
    }

    /** Ask where to save, then save. */
    private void askToSave() {
        if (instanceFile != null) {
            ui.saveFile(
                    "Save texture instance",
                    instanceFile.getParent(),
                    instanceFile.getFileName().toString(),
                    chosen -> {
                        if (chosen != null) {
                            save(chosen);
                        }
                    },
                    "yml");
            return;
        }
        ui.saveFile(
                "Save texture graph",
                file == null ? null : file.getParent(),
                file == null ? "untitled" + SUFFIX : file.getFileName().toString(),
                chosen -> {
                    if (chosen != null) {
                        save(chosen);
                    }
                },
                "yml");
    }
}
