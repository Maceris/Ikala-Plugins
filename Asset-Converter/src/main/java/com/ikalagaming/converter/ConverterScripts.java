package com.ikalagaming.converter;

import com.ikalagaming.converter.gui.window.MainMenu;
import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.modelgraph.mesh.BuiltMesh;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.scene.ImportedScene;
import com.ikalagaming.converter.scene.MeshExport;
import com.ikalagaming.converter.scene.SceneImporter;
import com.ikalagaming.converter.workbench.AssetBrowser;
import com.ikalagaming.converter.workbench.Comparison;
import com.ikalagaming.converter.workbench.ContainerViewer;
import com.ikalagaming.converter.workbench.DetailsPanel;
import com.ikalagaming.converter.workbench.FileChecks;
import com.ikalagaming.converter.workbench.GraphTool;
import com.ikalagaming.converter.workbench.LookEditor;
import com.ikalagaming.converter.workbench.ModelGraphTool;
import com.ikalagaming.converter.workbench.PreviewHost;
import com.ikalagaming.converter.workbench.ReferenceViewer;
import com.ikalagaming.converter.workbench.RenameDialog;
import com.ikalagaming.converter.workbench.Renames;
import com.ikalagaming.converter.workbench.SceneView;
import com.ikalagaming.converter.workbench.Swatch;
import com.ikalagaming.converter.workbench.TextureViewer;
import com.ikalagaming.converter.workbench.ValidationLog;
import com.ikalagaming.converter.workbench.Viewer;
import com.ikalagaming.converter.workbench.Workbench;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.PreviewView;
import com.ikalagaming.graphics.asset.MaterialSection;
import com.ikalagaming.graphics.asset.MeshSection;
import com.ikalagaming.graphics.scene.Camera;
import com.ikalagaming.graphics.ui.graph.GraphEditor;
import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.graphics.vulkan.FrameTimings;
import com.ikalagaming.plugins.PluginInfo;
import com.ikalagaming.plugins.PluginManager;

import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * What the converter's scripts can call, through the global {@code converter}, like {@code
 * converter.openWorkbench(file)}. Static methods only, so the global is the class and scripts hold
 * no plugin objects.
 *
 * <p>Scripts run on their own thread, so what changes the scene or the UI is posted to the render
 * thread, and done a frame or so later; scripts wait on what they need to see with {@code
 * ui.test()} steps.
 */
@Slf4j
public final class ConverterScripts {
    /** Splits a command into words. */
    private static final String SPACES = "\\s+";

    /** The name scripts use. */
    public static final String GLOBAL = "converter";

    /** The command word that selects things, in the graph, browser and references commands. */
    public static final String SELECT = "select";

    /** The log line for a node the graph command added. */
    public static final String GRAPH_ADDED = "Script: Graph added {}";

    /**
     * The converter's version.
     *
     * @return The version from its plugin.yml, or an empty string if it isn't loaded.
     */
    public static String version() {
        return PluginManager.getInstance()
                .getInfo(ConverterPlugin.PLUGIN_NAME)
                .map(PluginInfo::getVersion)
                .orElse("");
    }

    /**
     * Show or hide the main menu.
     *
     * @param visible Whether to show it.
     */
    public static void showMenu(boolean visible) {
        GraphicsManager.forPlugin(ConverterPlugin.PLUGIN_NAME)
                .ui()
                .setVisible(MainMenu.SURFACE_ID, visible);
    }

    /**
     * Wait on the script's thread while frames go on, without a UI test run driving them, so a
     * check can measure the app at rest.
     *
     * @param milliseconds How long to wait.
     */
    public static void sleep(long milliseconds) {
        try {
            Thread.sleep(milliseconds);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Write a line to the log, for checks to report what they found.
     *
     * @param message The line, in plain ASCII.
     */
    public static void log(String message) {
        log.info("Script: {}", message);
    }

    /**
     * Export a model file's meshes as one mesh in an asset container, as the workbench's export
     * section does for the whole scene, without opening it. For re-exporting a game's models in one
     * go.
     *
     * @param source The model file, such as an OBJ or glTF file.
     * @param target The container to write.
     * @param bottomCenter Whether the file's origin is the middle of the model's bottom, as in
     *     Blockbench and Minecraft models, to be moved to the corner of the block's cell.
     * @return What was written, or why it couldn't be, which is also logged.
     */
    public static String exportMesh(String source, String target, boolean bottomCenter) {
        try {
            final ImportedScene scene = SceneImporter.read(Path.of(source), message -> {});
            final Path file = Path.of(target);
            final String done =
                    MeshExport.describe(
                            MeshExport.export(scene, scene.root(), bottomCenter, file), file);
            log.info("{} from {}", done, source);
            return done;
        } catch (IOException | RuntimeException e) {
            log.warn("Couldn't export {} to {}", source, target, e);
            return "Couldn't export: " + e.getMessage();
        }
    }

    /** Bytes in a kibibyte. */
    private static final double BYTES_PER_KIB = 1024.0;

    /** The render thread's allocated bytes at the last {@link #logAllocation}, -1 before any. */
    private static long lastAllocated = -1;

    /** The render thread's ID, or -1 before {@link #logAllocation} first looks for it. */
    private static long renderThreadID = -1;

    /** Every thread's allocated bytes at the last {@link #logAllocation}. */
    private static long lastEveryThread;

    /** The frame number at the last {@link #logAllocation}. */
    private static long lastFrame;

    /**
     * Write how much the render thread allocated per frame since the last call to the log, for
     * checks that look for per-frame garbage. The first call only starts counting.
     *
     * @param label What the line is about, in plain ASCII.
     */
    public static void logAllocation(String label) {
        final var renderer = GraphicsManager.getRenderInstance();
        if (renderer == null
                || !(ManagementFactory.getThreadMXBean()
                        instanceof com.sun.management.ThreadMXBean threads)) {
            log.info("Allocation {}: none", label);
            return;
        }
        // The render thread is the one that started the app. Found once: listing threads stops
        // each of them for a stack trace, which the render thread pays for in allocations
        long renderThread = renderThreadID;
        if (renderThread < 0) {
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if ("main".equals(thread.getName())) {
                    renderThread = thread.threadId();
                }
            }
            renderThreadID = renderThread;
        }
        final long allocated = threads.getThreadAllocatedBytes(renderThread);
        final long everyThread = threads.getTotalThreadAllocatedBytes();
        final long frame = renderer.getState().frameNumber;
        if (lastAllocated >= 0 && frame > lastFrame) {
            final long bytes = allocated - lastAllocated;
            log.info(
                    "Allocation {}: {} KiB per frame over {} frames ({} bytes in all; {} bytes on"
                            + " every thread, this check's own included)",
                    label,
                    String.format("%.2f", bytes / BYTES_PER_KIB / (frame - lastFrame)),
                    frame - lastFrame,
                    bytes,
                    everyThread - lastEveryThread);
        } else {
            log.info("Allocation {}: counting from frame {}", label, frame);
        }
        lastAllocated = allocated;
        lastEveryThread = everyThread;
        lastFrame = frame;
    }

    /**
     * Write how long each part of a frame takes to the log, averaged over the last couple of
     * seconds, for checks that measure.
     *
     * @param label What the line is about, in plain ASCII.
     */
    public static void logTimings(String label) {
        final var renderer = GraphicsManager.getRenderInstance();
        if (renderer == null || renderer.getState().frameTimings == null) {
            log.info("Timings {}: none", label);
            return;
        }
        final StringBuilder line = new StringBuilder();
        for (FrameTimings.Timing timing : renderer.getState().frameTimings.snapshot()) {
            line.append(
                    String.format(
                            "%n    %-28s %8.3f ms avg %8.3f ms p95 %8.3f ms max",
                            timing.name(), timing.average(), timing.p95(), timing.max()));
        }
        log.info("Timings {}:{}", label, line);
    }

    /**
     * Open the workbench on a file, or on a preview shape named as "preview:sphere", "preview:cube"
     * or "preview:plane", hiding the main menu.
     *
     * @param what The file or preview.
     */
    public static void openWorkbench(String what) {
        onWorkbench(
                workbench -> {
                    showMenu(false);
                    workbench.setVisible(true);
                    workbench.openNamed(what);
                });
    }

    /**
     * Open the workbench on a file in a folder, as {@link #openWorkbench(String)} does.
     *
     * @param folder The folder.
     * @param name The file's path in it.
     */
    public static void openWorkbench(String folder, String name) {
        openWorkbench(Path.of(folder, name).toString());
    }

    /**
     * Save the workbench's preview views to PNG files once they settle, logging "Script: Saved the
     * previews" when done, for checks of preview rendering.
     *
     * @param folder Where to save them.
     * @param label The folder inside it to save them in, made if missing, like "before".
     */
    public static void savePreviews(String folder, String label) {
        onWorkbench(
                workbench -> {
                    final Path target = Path.of(folder, label);
                    try {
                        Files.createDirectories(target);
                    } catch (IOException e) {
                        log.warn("Script: can't make {}: {}", target, e.getMessage());
                        return;
                    }
                    workbench
                            .getPreviewPanel()
                            .save(target)
                            .whenComplete(
                                    (done, error) -> {
                                        if (error == null) {
                                            log.info("Script: Saved the previews to {}", target);
                                        } else {
                                            log.warn(
                                                    "Script: saving the previews failed: {}",
                                                    error.getMessage());
                                        }
                                    });
                });
    }

    /**
     * Log what the workbench's viewer shows, as "Script: Viewer ..." with its kind and file; for a
     * container, also whether it is readable and how many sections it has.
     */
    public static void logViewer() {
        onWorkbench(
                workbench -> {
                    final Viewer viewer = workbench.getHost().getViewer();
                    if (viewer == null) {
                        log.info("Script: Viewer shows nothing");
                        return;
                    }
                    final Path file = viewer.file();
                    final String name = file == null ? "" : " " + file.getFileName();
                    if (viewer instanceof ContainerViewer container) {
                        log.info(
                                "Script: Viewer {}{}: {}, {} sections",
                                viewer.kind(),
                                name,
                                container.getContainer().status(),
                                container.getContainer().inspection().entries().size());
                    } else {
                        log.info("Script: Viewer {}{}", viewer.kind(), name);
                    }
                });
    }

    /**
     * Measure the average linear albedo of the texture the workbench's viewer shows, logging
     * "Script: Measured ..." with red, green, blue and luminance.
     */
    public static void measureViewer() {
        onWorkbench(
                workbench -> {
                    final TextureViewer viewer = textureViewer(workbench);
                    if (viewer == null) {
                        log.warn("Script: no texture is shown to measure");
                        return;
                    }
                    viewer.measure();
                    final float[] measured = viewer.getMeasured();
                    if (measured == null) {
                        log.warn("Script: the texture can't be measured");
                        return;
                    }
                    log.info(
                            String.format(
                                    "Script: Measured %s: R %.4f G %.4f B %.4f luminance %.4f",
                                    viewer.getImage().path().getFileName(),
                                    measured[0],
                                    measured[1],
                                    measured[2],
                                    measured[3]));
                });
    }

    /**
     * Show the texture in the workbench's viewer 3x3 times, or once.
     *
     * @param tiled Whether to tile it.
     */
    public static void tileViewer(boolean tiled) {
        onWorkbench(
                workbench -> {
                    final TextureViewer viewer = textureViewer(workbench);
                    if (viewer != null) {
                        viewer.setTiled(tiled);
                    }
                });
    }

    /**
     * Save what the workbench's viewer shows to a PNG file, logging "Script: Captured ..." when
     * done.
     *
     * @param folder The folder to save it in, made if missing.
     * @param name The file's name, like "texture.png".
     */
    public static void captureViewer(String folder, String name) {
        onWorkbench(workbench -> capture(workbench.getHost(), folder, name));
    }

    /**
     * Light the workbench's 3D viewer by a lighting preset, as its toolbar list does, and log
     * "Script: Lit by" with the preset, or that there is none by that name.
     *
     * @param name The preset's name, like "Noon" or "Torch cave".
     */
    public static void lightScene(String name) {
        onWorkbench(
                workbench -> {
                    if (workbench.getSceneView().usePreset(name)) {
                        log.info("Script: Lit by {}", name);
                    } else {
                        log.warn("Script: no scene, or no lighting preset called {}", name);
                    }
                });
    }

    /**
     * Show the lit scene in the workbench's 3D viewer, or what its pixels are lit with, as its
     * toolbar list does, and log "Script: Showing" with the mode, or that there is none by that
     * name.
     *
     * @param mode The mode, like "Lit", "Base color", "Roughness" or "Far flat color".
     */
    public static void showScene(String mode) {
        onWorkbench(
                workbench -> {
                    if (workbench.getSceneView().useViewMode(mode)) {
                        log.info("Script: Showing {}", mode);
                    } else {
                        log.warn("Script: no scene, or no view mode called {}", mode);
                    }
                });
    }

    /**
     * Supersample the workbench's 3D viewer, with temporal anti-aliasing off, or go back to it.
     *
     * @param on Whether to supersample.
     */
    public static void supersampleScene(boolean on) {
        onWorkbench(
                workbench -> {
                    workbench.getSceneView().setSupersampled(on);
                    log.info("Script: Supersampling {}", on ? "on" : "off");
                });
    }

    /**
     * Draw one of the workbench's 3D viewer overlays, or stop: "grid", "bounds", "offgrid",
     * "normals" or "wireframe". Logs "Script: Overlay" with the overlay, and for "offgrid" the
     * count of vertices off the grid a frame later.
     *
     * @param name The overlay.
     * @param on Whether to draw it.
     */
    public static void overlayScene(String name, boolean on) {
        onWorkbench(
                workbench -> {
                    final SceneView view = workbench.getSceneView();
                    final PreviewView preview = view.getPreview();
                    switch (name) {
                        case "grid" -> view.getOverlays().setGrid(on);
                        case "bounds" -> view.getOverlays().setBounds(on);
                        case "offgrid" -> view.getOverlays().setOffGrid(on);
                        case "normals", "wireframe" -> {
                            if (preview == null) {
                                log.warn("Script: no scene for the {} overlay", name);
                                return;
                            }
                            if ("normals".equals(name)) {
                                preview.getScene().getDebugVisualizers().setNormals(on);
                            } else {
                                preview.getScene().getDebugVisualizers().setWireframe(on);
                            }
                        }
                        default -> {
                            log.warn("Script: no overlay called {}", name);
                            return;
                        }
                    }
                    log.info("Script: Overlay {} {}", name, on ? "on" : "off");
                    if ("offgrid".equals(name) && on) {
                        // Checked now rather than on the next frame the view is drawn
                        view.getOverlays().update(view.getPlacement(), preview);
                        log.info(
                                "Script: {} vertices off the grid",
                                view.getOverlays().getOffGridCount());
                    }
                });
    }

    /**
     * Pin the workbench's 3D view as a live B, for A/B comparison, and show A and B a given way:
     * "side by side" or "split".
     *
     * @param mode How to show A and B.
     */
    public static void pinScene(String mode) {
        onWorkbench(
                workbench -> {
                    final SceneView view = workbench.getSceneView();
                    if (view.getPreview() == null) {
                        log.warn("Script: no scene to pin");
                        return;
                    }
                    if (!view.pinLive()) {
                        view.getComparison().pin(view.getPreview());
                    }
                    view.getComparison()
                            .setMode(
                                    "split".equalsIgnoreCase(mode)
                                            ? Comparison.Mode.SPLIT
                                            : Comparison.Mode.SIDE_BY_SIDE);
                    log.info("Script: Pinning as B, {}", mode);
                });
    }

    /**
     * Show the open container's mesh in the 3D viewer, or its material on a sphere, as the
     * container viewer's buttons do, and log "Script: Showing the container's" with which, or that
     * it can't.
     *
     * @param what "mesh" or "material".
     */
    public static void containerInThreeD(String what) {
        onWorkbench(
                workbench -> {
                    final ContainerViewer viewer =
                            workbench.getHost().viewer(ContainerViewer.class);
                    final int tag = "material".equals(what) ? MaterialSection.TAG : MeshSection.TAG;
                    if (viewer != null && viewer.showInThreeD(tag)) {
                        log.info("Script: Showing the container's {}", what);
                    } else {
                        log.warn("Script: no container with a {} is open", what);
                    }
                });
    }

    /**
     * Show a scene from the 3D view's list, as picking it does: a shape like "Sphere", "Shader
     * ball", "Particle stage", or a context scene like "Wall". Logs "Script: Picked" with the
     * scene, or that there is none by that name.
     *
     * @param name The scene's name.
     */
    public static void pickScene(String name) {
        onWorkbench(
                workbench -> {
                    showMenu(false);
                    workbench.setVisible(true);
                    if (workbench.pickScene(name)) {
                        log.info("Script: Picked {}", name);
                    } else {
                        log.warn("Script: no scene called {}", name);
                    }
                });
    }

    /**
     * Change the workbench's graph as the editor does, for checks, and log "Script: Graph" with
     * what happened: "new"; "add type x y"; "link fromNode.pin toNode.pin"; "select id id...";
     * "delete"; "duplicate"; "undo"; "redo"; "set node param value"; "save path"; "log"; "reroute
     * fromNode.pin toNode.pin x y"; "frame title"; "collapse id..."; "expand id..."; "hide id...";
     * "show id..."; "comment id text"; "align left|right|top|middle"; "straighten id"; "upstream
     * id"; "downstream id"; "unused"; "find text"; "focus id"; "minimap on|off"; "value id
     * setting", which logs a node's setting; "describe id", which logs a node's or frame's state
     * and the selection; "setting width|height|seed|data|texture|model|maps value", a texture graph
     * setting; "bake", which bakes the saved graph and logs what it wrote and shipped; "users
     * file", which bakes and ships every graph and instance reading a shared parameter file;
     * "display id|none", which shows a node in the Viewer; "measure id"; "pin node pin in|out",
     * which logs its tooltip; "seeds on|off|other|pick n"; "map name", which map a shown Output
     * shows; "shape on|off", the Output on the 3D shape; "previews", which logs the swatches, the
     * shown node and each node's cost; "swatches on|off"; "starter name", opening a starter graph
     * as a new one; "view x y zoom", centering the canvas; "where", logging the view's middle;
     * "param add name kind", "param set name value" and "param shared file...", which change the
     * graph's parameters and log them; "subgraph make file id...", making a subgraph file (in the
     * graph's folder) of nodes; "subgraph open id", opening the subgraph a node places; "subgraph
     * back"; "subgraph check", reading changed subgraph files now; "instance new file [texture]",
     * making an instance of the open graph beside it; "instance parent", opening the open
     * instance's parent; "instances", logging each instance's swatch near the open graph, measured.
     *
     * @param command The command and its words, separated by spaces.
     */
    public static void graph(String command) {
        onWorkbench(
                workbench -> {
                    showMenu(false);
                    workbench.setVisible(true);
                    final GraphTool tool = workbench.getGraphTool();
                    final GraphEditor editor = tool.getEditor();
                    final String[] words = command.trim().split("\\s+");
                    switch (words[0]) {
                        case "new" -> tool.newGraph();
                        case "add" ->
                                log.info(
                                        GRAPH_ADDED,
                                        editor.addNode(
                                                words[1],
                                                Float.parseFloat(words[2]),
                                                Float.parseFloat(words[3])));
                        case "link" -> {
                            final String[] from = words[1].split("\\.");
                            final String[] to = words[2].split("\\.");
                            log.info(
                                    "Script: Graph link {}",
                                    editor.link(from[0], from[1], to[0], to[1]));
                        }
                        case SELECT -> editor.select(List.of(words).subList(1, words.length));
                        case "delete" -> editor.deleteSelection();
                        case "duplicate" ->
                                log.info(
                                        "Script: Graph duplicated {}", editor.duplicateSelection());
                            // Through the workbench's stack, which holds the graph's edits
                        case "undo" -> workbench.undo();
                        case "redo" -> workbench.redo();
                        case "set" -> editor.setParam(words[1], words[2], words[3]);
                        case "save" -> tool.save(Path.of(words[1]));
                        case "reroute" -> {
                            final String[] from = words[1].split("\\.");
                            final String[] to = words[2].split("\\.");
                            final Graph.Link link =
                                    tool.getHistory().getGraph().linkInto(to[0], to[1]);
                            if (link == null
                                    || !link.fromNode().equals(from[0])
                                    || !link.fromPin().equals(from[1])) {
                                log.warn("Script: no graph link {} > {}", words[1], words[2]);
                            } else {
                                log.info(
                                        GRAPH_ADDED,
                                        editor.insertReroute(
                                                link,
                                                Float.parseFloat(words[3]),
                                                Float.parseFloat(words[4])));
                            }
                        }
                        case "frame" ->
                                log.info(GRAPH_ADDED, editor.frameSelection(rest(words, 1), 0, 0));
                        case "collapse", "expand" ->
                                editor.setCollapsed(
                                        List.of(words).subList(1, words.length),
                                        "collapse".equals(words[0]));
                        case "hide", "show" ->
                                editor.setHideUnused(
                                        List.of(words).subList(1, words.length),
                                        "hide".equals(words[0]));
                        case "comment" -> editor.setComment(words[1], rest(words, 2));
                        case "align" ->
                                editor.align(
                                        GraphEditor.Align.valueOf(
                                                words[1].toUpperCase(java.util.Locale.ROOT)));
                        case "straighten" ->
                                log.info(
                                        "Script: Graph straightened {}",
                                        editor.straighten(words[1]));
                        case "upstream" -> {
                            editor.selectUpstream(words[1]);
                            log.info("Script: Graph selected {}", editor.getSelection());
                        }
                        case "downstream" -> {
                            editor.selectDownstream(words[1]);
                            log.info("Script: Graph selected {}", editor.getSelection());
                        }
                        case "unused" ->
                                log.info("Script: Graph removed {} unused", editor.removeUnused());
                        case "find" ->
                                log.info("Script: Graph found {}", editor.find(rest(words, 1)));
                        case "focus" -> editor.focus(words[1]);
                        case "minimap" -> editor.setMinimap("on".equals(words[1]));
                        case "setting" -> {
                            final var texture = tool.getTexture();
                            final String value = rest(words, 2);
                            switch (words[1]) {
                                case "width" -> texture.setWidth(Integer.parseInt(value));
                                case "height" -> texture.setHeight(Integer.parseInt(value));
                                case "seed" -> texture.setSeed(Long.parseLong(value));
                                case "data" -> texture.setData(value);
                                case "texture" -> texture.setTexture(value);
                                case "model" -> texture.setModel(value);
                                case "maps" -> texture.setMaps(value);
                                default -> log.warn("Script: no graph setting {}", words[1]);
                            }
                            tool.getHistory().markDirty();
                        }
                        case "bake" -> {
                            final var result = tool.bake();
                            log.info(
                                    "Script: Graph baked {}, {} written, {} unchanged, problems {}",
                                    result.ok(),
                                    result.written().stream()
                                            .map(file -> file.getFileName().toString())
                                            .toList(),
                                    result.unchanged().size(),
                                    result.problems());
                            log.info("Script: Graph status {}", tool.getStatus());
                        }
                        case "users" -> {
                            final int baked = tool.bakeUsers(Path.of(rest(words, 1)));
                            log.info("Script: Graph baked {} users: {}", baked, tool.getStatus());
                        }
                        case "display" -> {
                            tool.getPreviews().show("none".equals(words[1]) ? null : words[1]);
                            log.info("Script: Graph shows {}", tool.getPreviews().getShown());
                        }
                        case "measure" ->
                                log.info(
                                        "Script: Graph measured {}",
                                        tool.getPreviews().measure(words[1]));
                        case "pin" ->
                                log.info(
                                        "Script: Graph pin {}",
                                        tool.getPreviews()
                                                .describePin(
                                                        words[1], words[2], "in".equals(words[3])));
                        case "seeds" -> {
                            final var previews = tool.getPreviews();
                            switch (words[1]) {
                                case "on" -> previews.setSeedGrid(true);
                                case "off" -> previews.setSeedGrid(false);
                                case "other" -> previews.otherSeeds();
                                case "pick" ->
                                        previews.pickSeed(
                                                previews.seedOf(Integer.parseInt(words[2])));
                                default -> log.warn("Script: no seeds command {}", words[1]);
                            }
                            log.info("Script: Graph seed {}", tool.getTexture().getSeed());
                        }
                        case "map" -> tool.getPreviews().showMap(words[1]);
                        case "shape" -> tool.getPreviews().setOnShape("on".equals(words[1]));
                        case "param" -> {
                            final var texture = tool.getTexture();
                            switch (words[1]) {
                                case "add" ->
                                        tool.getParameterPanel()
                                                .add(
                                                        words[2],
                                                        com.ikalagaming.converter.texgraph
                                                                .GraphParameter.Kind.valueOf(
                                                                words[3].toUpperCase(
                                                                        java.util.Locale.ROOT)));
                                case "set" -> {
                                    final var parameter = texture.parameter(words[2]);
                                    if (parameter == null) {
                                        log.warn("Script: no graph parameter {}", words[2]);
                                    } else {
                                        texture.putParameter(parameter.withValue(rest(words, 3)));
                                        tool.getHistory().markDirty();
                                    }
                                }
                                case "shared" -> {
                                    texture.setShared(List.of(words).subList(2, words.length));
                                    tool.getHistory().markDirty();
                                }
                                default -> log.warn("Script: no param command {}", words[1]);
                            }
                            log.info(
                                    "Script: Graph parameters {}",
                                    texture.getParameters().stream()
                                            .map(p -> p.name() + "=" + p.value())
                                            .toList());
                        }
                        case "view" ->
                                editor.setView(
                                        Float.parseFloat(words[1]),
                                        Float.parseFloat(words[2]),
                                        Float.parseFloat(words[3]));
                        case "where" ->
                                log.info(
                                        "Script: Graph view at {}, zoom {}, canvas {} x {}",
                                        editor.getViewCenter(),
                                        editor.getCanvas().getZoom(),
                                        editor.getCanvas().getRect().getWidth(),
                                        editor.getCanvas().getRect().getHeight());
                        case "starter" ->
                                tool.starters().stream()
                                        .filter(
                                                f ->
                                                        GraphTool.starterName(f)
                                                                .equals(rest(words, 1)))
                                        .findFirst()
                                        .ifPresentOrElse(
                                                f ->
                                                        log.info(
                                                                "Script: Graph from starter {}",
                                                                tool.openStarter(f)),
                                                () ->
                                                        log.warn(
                                                                "Script: no starter {} among {}",
                                                                rest(words, 1),
                                                                tool.starters().size()));
                        case "swatches" -> tool.setSwatches("on".equals(words[1]));
                        case "instance" -> {
                            switch (words[1]) {
                                case "new" -> {
                                    final Path graphFile = tool.getFile();
                                    log.info(
                                            "Script: Graph instance made {}",
                                            graphFile != null
                                                    && tool.newInstance(
                                                            graphFile.resolveSibling(words[2]),
                                                            words.length > 3 ? words[3] : null));
                                }
                                case "parent" -> {
                                    tool.openParent();
                                    log.info("Script: Graph opened the parent {}", tool.getFile());
                                }
                                case "show" -> {
                                    final Path graphFile = tool.getFile();
                                    try {
                                        log.info(
                                                "Script: Graph instance file {}: {}",
                                                words[2],
                                                Files.readString(graphFile.resolveSibling(words[2]))
                                                        .strip()
                                                        .replace('\n', '|'));
                                    } catch (IOException | RuntimeException e) {
                                        log.warn(
                                                "Script: can't read {}: {}",
                                                words[2],
                                                e.getMessage());
                                    }
                                }
                                default -> log.warn("Script: no instance command {}", words[1]);
                            }
                        }
                        case "instances" -> {
                            tool.refreshInstances();
                            final List<String> lines = new java.util.ArrayList<>();
                            tool.getInstanceSwatches()
                                    .forEach(
                                            (file, plane) -> {
                                                final float[] average =
                                                        com.ikalagaming.converter.texgraph
                                                                .PlaneViews.average(plane);
                                                lines.add(
                                                        String.format(
                                                                java.util.Locale.ROOT,
                                                                "%s r %.3f g %.3f b %.3f",
                                                                file.getFileName(),
                                                                average[0],
                                                                average[1],
                                                                average[2]));
                                            });
                            java.util.Collections.sort(lines);
                            log.info("Script: Graph instances {}", lines);
                        }
                        case "subgraph" -> {
                            switch (words[1]) {
                                case "make" -> {
                                    final Path graphFile = tool.getFile();
                                    final String made =
                                            graphFile == null
                                                    ? null
                                                    : tool.makeSubgraph(
                                                            new java.util.LinkedHashSet<>(
                                                                    List.of(words)
                                                                            .subList(
                                                                                    3,
                                                                                    words.length)),
                                                            graphFile.resolveSibling(words[2]));
                                    log.info("Script: Graph subgraph made {}", made);
                                }
                                case "open" ->
                                        log.info(
                                                "Script: Graph subgraph opened {}",
                                                tool.openSubgraphOf(words[2]));
                                case "back" -> {
                                    tool.back();
                                    log.info("Script: Graph back to {}", tool.getFile());
                                }
                                case "check" -> tool.refreshSubgraphs();
                                default -> log.warn("Script: no subgraph command {}", words[1]);
                            }
                        }
                        case "previews" ->
                                log.info(
                                        "Script: Graph previews {}", tool.getPreviews().describe());
                        case "overlaps" -> {
                            // Pairs of nodes whose boxes, as last drawn, overlap
                            final var graph = tool.getHistory().getGraph();
                            final List<String> pairs = new java.util.ArrayList<>();
                            final List<Graph.Node> nodes = List.copyOf(graph.nodes());
                            int sized = 0;
                            for (int i = 0; i < nodes.size(); ++i) {
                                final Graph.Node a = nodes.get(i);
                                final float[] as = editor.sizeOf(a.getId());
                                if (as == null) {
                                    continue;
                                }
                                ++sized;
                                for (int j = i + 1; j < nodes.size(); ++j) {
                                    final Graph.Node b = nodes.get(j);
                                    final float[] bs = editor.sizeOf(b.getId());
                                    if (bs != null
                                            && a.getX() < b.getX() + bs[0]
                                            && b.getX() < a.getX() + as[0]
                                            && a.getY() < b.getY() + bs[1]
                                            && b.getY() < a.getY() + as[1]) {
                                        pairs.add(a.getId() + "/" + b.getId());
                                    }
                                }
                            }
                            log.info(
                                    "Script: Graph overlaps {} of {} nodes drawn: {}",
                                    pairs.size(),
                                    sized,
                                    pairs);
                        }
                        case "sizes" -> {
                            final var graph = tool.getHistory().getGraph();
                            final List<String> sizes = new java.util.ArrayList<>();
                            for (Graph.Node node : graph.nodes()) {
                                final float[] size = editor.sizeOf(node.getId());
                                sizes.add(
                                        node.getId()
                                                + (size == null
                                                        ? " ?"
                                                        : String.format(
                                                                " %.0fx%.0f", size[0], size[1])));
                            }
                            log.info("Script: Graph sizes {}", sizes);
                        }
                        case "value" ->
                                log.info(
                                        "Script: Graph value {}.{} = {}",
                                        words[1],
                                        words[2],
                                        tool.getHistory().getGraph().param(words[1], words[2]));
                        case "describe" -> {
                            final var graph = tool.getHistory().getGraph();
                            final Graph.Node node = graph.node(words[1]);
                            final Graph.Frame frame = graph.frame(words[1]);
                            if (node != null) {
                                log.info(
                                        "Script: Graph {} at {}, {} collapsed {}, hide unused {},"
                                                + " comment '{}', error '{}', selected {}",
                                        words[1],
                                        Math.round(node.getX()),
                                        Math.round(node.getY()),
                                        node.isCollapsed(),
                                        node.isHideUnused(),
                                        node.getComment(),
                                        editor.errorOf(words[1]),
                                        editor.getSelection());
                            } else if (frame != null) {
                                log.info(
                                        "Script: Graph {} '{}' at {}, {} holds {}",
                                        words[1],
                                        frame.getText(),
                                        Math.round(frame.getX()),
                                        Math.round(frame.getY()),
                                        graph.nodesIn(words[1]));
                            } else {
                                log.info(
                                        "Script: Graph has no {}, selected {}",
                                        words[1],
                                        editor.getSelection());
                            }
                        }
                        case "log" -> {
                            final var graph = tool.getHistory().getGraph();
                            log.info(
                                    "Script: Graph has {} nodes, {} links, {} errors",
                                    graph.nodes().size(),
                                    graph.links().size(),
                                    graph.nodes().stream()
                                            .filter(node -> editor.errorOf(node.getId()) != null)
                                            .count());
                        }
                        default -> log.warn("Script: no graph command {}", words[0]);
                    }
                });
    }

    /**
     * Drive the workbench's model graph panel, logging "Script: Model graph ..." with what it did:
     * "new"; "add type x y"; "delete id..."; "view", bringing the 3D view to the front; "open
     * path"; "set node param value", where the value is the rest; "variant n", the variant shown,
     * from 0; "look slot file|none", a slot's preview, relative to the graph's file; "sketches
     * on|off"; "save path"; "undo"; "redo"; "select id..."; "full on|off", whether a part graph is
     * meshed at full detail; "drag n x y z", dragging the selected node's nth point in the 3D view
     * there and letting go; "send", sending the part to partgen; "log", which draws every node's
     * picture and logs the graph, its errors, the models, the mesh shown and how many were built,
     * the pictures and the looks, and for a part graph the part.
     *
     * @param command The command and its words, separated by spaces.
     */
    public static void modelGraph(String command) {
        modelGraphIn(null, command);
    }

    /**
     * Drive the workbench's model graph panel as {@link #modelGraph(String)} does, with the files
     * "open" and "save" name taken in a folder, as scripts can't join text.
     *
     * @param folder The folder, or null for paths as given.
     * @param command The command and its words, separated by spaces.
     */
    public static void modelGraphIn(String folder, String command) {
        onWorkbench(
                workbench -> {
                    showMenu(false);
                    workbench.setVisible(true);
                    final ModelGraphTool tool = workbench.getModelGraphTool();
                    final GraphEditor editor = tool.getEditor();
                    final String[] words = command.trim().split("\\s+");
                    switch (words[0]) {
                        case "new" -> tool.newGraph();
                        case "add" ->
                                log.info(
                                        "Script: Model graph added {}",
                                        editor.addNode(
                                                words[1],
                                                Float.parseFloat(words[2]),
                                                Float.parseFloat(words[3])));
                        case "delete" -> {
                            editor.select(List.of(words).subList(1, words.length));
                            editor.deleteSelection();
                        }
                        case "view" -> tool.showView();
                        case "open" -> workbench.open(inFolder(folder, rest(words, 1)));
                        case "set" -> editor.setParam(words[1], words[2], rest(words, 3));
                        case "variant" -> tool.showVariant(Integer.parseInt(words[1]));
                        case "look" ->
                                tool.pickLook(words[1], "none".equals(words[2]) ? null : words[2]);
                        case "sketches" -> tool.setSketches("on".equals(words[1]));
                        case "save" ->
                                log.info(
                                        "Script: Model graph saved {}: {}",
                                        rest(words, 1),
                                        tool.save(inFolder(folder, rest(words, 1))));
                        case "undo" -> workbench.undo();
                        case "redo" -> workbench.redo();
                        case "select" -> editor.select(List.of(words).subList(1, words.length));
                        case "full" -> tool.setFullDetail("on".equals(words[1]));
                        case "send" -> tool.sendToPartgen();
                        case "drag" -> {
                            final var handles = workbench.getSceneView().getHandles();
                            if (handles == null) {
                                log.warn("Script: Model graph has no points to drag");
                            } else {
                                handles.moved(
                                        Integer.parseInt(words[1]),
                                        new Vector3d(
                                                Double.parseDouble(words[2]),
                                                Double.parseDouble(words[3]),
                                                Double.parseDouble(words[4])),
                                        true);
                            }
                        }
                        case "log" -> {
                            final var graph = tool.getHistory().getGraph();
                            final BuiltMesh mesh = tool.getMesh();
                            final var made = tool.getPartResult();
                            if (tool.isPartGraph()) {
                                log.info(
                                        "Script: Model graph part {} triangles, slots {}, full {},"
                                                + " {} ms, guides {}, problem '{}', handles {}",
                                        made == null || made.part() == null
                                                ? -1
                                                : made.part().mesh().triangles(),
                                        made == null || made.part() == null
                                                ? List.of()
                                                : made.part().slots(),
                                        made != null && made.full(),
                                        made == null ? -1 : made.millis(),
                                        made == null || made.guides() == null
                                                ? 0
                                                : made.guides().colors().length,
                                        tool.getProblem(),
                                        workbench.getSceneView().getHandles() == null
                                                ? 0
                                                : workbench.getSceneView().getHandles().count());
                            }
                            log.info(
                                    "Script: Model graph has nodes {}, {} links, errors {}, models"
                                            + " {}, variant {}, mesh {} triangles, {} built,"
                                            + " pictures {}, looks {}, problem '{}', looks problem"
                                            + " '{}', dirty {}, panel shown {}",
                                    graph.nodes().stream().map(Graph.Node::getId).toList(),
                                    graph.links().size(),
                                    graph.nodes().stream()
                                            .filter(node -> editor.errorOf(node.getId()) != null)
                                            .map(
                                                    node ->
                                                            node.getId()
                                                                    + ": "
                                                                    + editor.errorOf(node.getId()))
                                            .toList(),
                                    tool.getModels().stream()
                                            .map(ModelEvaluator.Model::name)
                                            .toList(),
                                    tool.getVariant(),
                                    mesh == null ? -1 : mesh.triangles(),
                                    tool.getMeshBuilds(),
                                    tool.drawAllSketches(),
                                    tool.lookPicks(),
                                    tool.getProblem(),
                                    tool.lookProblem(),
                                    tool.getHistory().isDirty(),
                                    workbench.isModelGraphShown());
                        }
                        default -> log.warn("Script: no model graph command {}", words[0]);
                    }
                });
    }

    /**
     * A path in a folder.
     *
     * @param folder The folder, or null for the path as given.
     * @param path The path.
     * @return The path.
     */
    private static Path inFolder(String folder, String path) {
        return folder == null ? Path.of(path) : Path.of(folder, path);
    }

    /**
     * The words from one on, joined by spaces.
     *
     * @param words The words.
     * @param from The first to keep.
     * @return The text, empty if there are none.
     */
    private static String rest(String[] words, int from) {
        return from >= words.length
                ? ""
                : String.join(" ", List.of(words).subList(from, words.length));
    }

    /**
     * Drive the workbench's asset index, logging "Script: Index ..." with what it did: "roots",
     * listing them; "add folder" and "remove folder", changing them; "scan", reading them now and
     * waiting; "uses file" and "usedby file", listing a file's references; "problems"; "go n",
     * showing the n-th root, from 0, in the file list.
     *
     * @param command The command and its words, separated by spaces; a path is the rest.
     */
    public static void index(String command) {
        onWorkbench(
                workbench -> {
                    final var assets = workbench.getAssets();
                    assets.start();
                    final String[] words = command.trim().split("\\s+");
                    final String rest = rest(words, 1);
                    switch (words[0]) {
                        case "roots" -> log.info("Script: Index roots {}", assets.getRoots());
                        case "add" ->
                                log.info("Script: Index added {}", assets.addRoot(Path.of(rest)));
                        case "remove" ->
                                log.info(
                                        "Script: Index removed {}",
                                        assets.removeRoot(Path.of(rest)));
                        case "scan" -> {
                            final var snapshot = assets.scan().join();
                            log.info(
                                    "Script: Index read {} files, {} problems",
                                    snapshot.entries().size(),
                                    snapshot.problems().size());
                        }
                        case "uses" ->
                                log.info(
                                        "Script: Index {} uses {}",
                                        Path.of(rest).getFileName(),
                                        assets.getSnapshot().uses(Path.of(rest)).stream()
                                                .map(
                                                        link ->
                                                                link.label()
                                                                        + " "
                                                                        + link.name()
                                                                        + (link.file() == null
                                                                                ? " (missing)"
                                                                                : ""))
                                                .toList());
                        case "usedby" ->
                                log.info(
                                        "Script: Index {} is used by {}",
                                        Path.of(rest).getFileName(),
                                        assets.getSnapshot().usedBy(Path.of(rest)).stream()
                                                .map(link -> link.file().getFileName().toString())
                                                .sorted()
                                                .toList());
                        case "problems" ->
                                log.info(
                                        "Script: Index problems {}",
                                        assets.getSnapshot().problems().stream()
                                                .map(
                                                        problem ->
                                                                problem.file().getFileName()
                                                                        + ": "
                                                                        + problem.label()
                                                                        + " "
                                                                        + problem.name())
                                                .toList());
                        case "go" -> {
                            workbench.showRoot(Integer.parseInt(words[1]));
                            log.info(
                                    "Script: Index showing {}",
                                    workbench.getBrowser().getDirectory());
                        }
                        default -> log.warn("Script: no index command {}", words[0]);
                    }
                });
    }

    /**
     * Drive the workbench's Assets panel, logging "Script: Browser ..." with what it did: "search
     * text", "type name|any", "folder path|all", "collection name|none", "mode list|tiles", "select
     * file name", "save name" (the search shown as a collection), "pick name" (the selected file
     * into a set), "list" (what is shown), "cached file name" (whether its thumbnail is in the
     * cache), "renders label" (how many shown files have thumbnails and how many renders wait),
     * "thumbnails" (waits for the shown files' thumbnails), "uploaded file name" (whether its
     * thumbnail is shown).
     *
     * @param command The command and its words, separated by spaces; a name or path is the rest.
     */
    public static void browser(String command) {
        onWorkbench(
                workbench -> {
                    workbench.getAssets().start();
                    final AssetBrowser assets = workbench.getAssetBrowser();
                    final String[] words = command.trim().split("\\s+");
                    final String rest = rest(words, 1);
                    switch (words[0]) {
                        case "search" -> assets.search(rest);
                        case "type" -> assets.setType("any".equals(rest) ? null : rest);
                        case "folder" ->
                                assets.setFolder("all".equals(rest) ? null : Path.of(rest));
                        case "collection" ->
                                assets.showCollection("none".equals(rest) ? null : rest);
                        case "mode" -> assets.setListed("list".equals(rest));
                        case SELECT -> {
                            final Path file = shownNamed(assets, rest);
                            assets.select(file);
                            log.info("Script: Browser selected {}", file);
                        }
                        case "save" -> assets.saveSearch(rest);
                        case "also" -> {
                            final Path file = shownNamed(assets, rest);
                            if (file != null) {
                                assets.toggle(file);
                            }
                            log.info("Script: Browser selection {}", assets.getSelection().size());
                        }
                        case "pick" -> {
                            if (assets.getSelected() != null) {
                                assets.pick(rest, assets.getSelected());
                            }
                        }
                        case "list" ->
                                log.info(
                                        "Script: Browser shows {} files: {}",
                                        assets.getShown().size(),
                                        assets.getShown().stream()
                                                .limit(12)
                                                .map(entry -> entry.file().getFileName().toString())
                                                .toList());
                        case "thumbnails" ->
                                log.info(
                                        "Script: Browser has {} thumbnails, {} made this run",
                                        assets.awaitThumbnails(),
                                        assets.thumbnailsMade());
                        case "renders" ->
                                log.info(
                                        "Script: Browser {} {} files: {} cached, {} renders"
                                                + " left",
                                        rest,
                                        assets.getShown().size(),
                                        assets.cachedCount(),
                                        assets.rendersLeft());
                        case "cached" -> {
                            final Path file = shownNamed(assets, rest);
                            log.info(
                                    "Script: Browser thumbnail of {} cached {}",
                                    rest,
                                    file != null && assets.isCached(file));
                        }
                        case "uploaded" -> {
                            final Path file = shownNamed(assets, rest);
                            log.info(
                                    "Script: Browser thumbnail of {} shown {}",
                                    rest,
                                    file != null && assets.hasThumbnail(file));
                        }
                        default -> log.warn("Script: no browser command {}", words[0]);
                    }
                });
    }

    /**
     * Drive the workbench's References panel, logging "Script: References ..." with what it shows:
     * "show path" (a file in the middle, the panel in front), "select title" (a node, as a click
     * would, so its file becomes the middle), "back", "log label" (the middle, its users and uses,
     * missing names and bubbles), "grep" (whether the looks using the middle are the looks whose
     * text names its ID).
     *
     * @param command The command and its words, separated by spaces; a name or path is the rest.
     */
    public static void references(String command) {
        onWorkbench(
                workbench -> {
                    workbench.getAssets().start();
                    final ReferenceViewer viewer = workbench.getReferenceViewer();
                    final String[] words = command.trim().split("\\s+");
                    final String rest = rest(words, 1);
                    switch (words[0]) {
                        case "show" -> workbench.showReferences(Path.of(rest));
                        case SELECT ->
                                log.info(
                                        "Script: References selected {} {}",
                                        rest,
                                        viewer.selectTitled(rest));
                        case "back" -> viewer.goBack();
                        case "log" -> logReferences(viewer, rest);
                        case "grep" -> grepLooks(workbench, viewer);
                        default -> log.warn("Script: no references command {}", words[0]);
                    }
                });
    }

    /**
     * Drive the asset slots, logging "Script: Slots ..." with what they show: "log", or an action
     * on a slot by its label, done the next frame it draws, as if by hand.
     *
     * @param action "log".
     */
    public static void slot(String action) {
        onWorkbench(
                workbench -> {
                    if (!"log".equals(action)) {
                        log.warn("Script: no slot command {}", action);
                        return;
                    }
                    log.info(
                            "Script: Slots {}",
                            workbench.getAssetSlots().shown().stream()
                                    .map(
                                            shown ->
                                                    shown.label()
                                                            + "="
                                                            + (shown.file() == null
                                                                    ? (shown.filled()
                                                                            ? "no file"
                                                                            : "empty")
                                                                    : shown.file().getFileName()
                                                                            + (shown.missing()
                                                                                    ? " (missing)"
                                                                                    : "")))
                                    .toList());
                });
    }

    /**
     * Drive the look editor, logging "Script: Look ..." with what it did: "log label" (the look as
     * edited, what changed, and its material's roughness), "choose model|texture|material" (the
     * piece whose details show), "roughness value" (on the live material, as its slider does),
     * "files" (the look's text and its material's roughness as saved), "save" or "revert".
     *
     * @param command The command and its words, separated by spaces.
     */
    public static void look(String command) {
        onWorkbench(
                workbench -> {
                    final LookEditor editor = workbench.getLookEditor();
                    final String[] words = command.trim().split("\\s+");
                    final String rest = rest(words, 1);
                    switch (words[0]) {
                        case "log" -> {
                            final var look = editor.getEdited();
                            final var live = editor.getLive();
                            log.info(
                                    "Script: Look {}: {} showing {}, model {}, texture {},"
                                            + " material {}, changed {}, roughness {}",
                                    rest,
                                    look == null ? "none" : look.id(),
                                    editor.isShowing(),
                                    look == null ? null : look.model(),
                                    look == null ? null : look.texture(),
                                    look == null ? null : look.material(),
                                    editor.isDirty(),
                                    live == null ? null : live.getRoughness());
                        }
                        case "choose" ->
                                editor.choose(
                                        LookEditor.Piece.valueOf(
                                                rest.toUpperCase(java.util.Locale.ROOT)));
                        case "roughness" -> {
                            final var live = editor.getLive();
                            if (live != null) {
                                live.setRoughness(Float.parseFloat(rest));
                            }
                        }
                        case "save" -> log.info("Script: Look saved {}", editor.save());
                        case "files" -> logLookFiles(editor);
                        case "revert" -> editor.revert();
                        default -> log.warn("Script: no look command {}", words[0]);
                    }
                });
    }

    /**
     * Drive the validation log, logging "Script: Validation ..." with what it shows: "log label"
     * (whether it is checking, the counts, and each entry listed, up to 20), "filter errors
     * warnings query" (true or false for each, then the search text), and "pick n" (open the n-th
     * entry listed, from 0, as a click does, and log the field Details marks).
     *
     * @param command The command and its words, separated by spaces.
     */
    public static void validation(String command) {
        onWorkbench(
                workbench -> {
                    final ValidationLog validation = workbench.getValidationLog();
                    final String[] words = command.trim().split(SPACES);
                    switch (words[0]) {
                        case "log" -> {
                            final List<FileChecks.Finding> all = validation.findings();
                            final List<FileChecks.Finding> listed = validation.listed(all);
                            log.info(
                                    "Script: Validation {}: running {}, {} errors, {} warnings,"
                                            + " {} listed",
                                    rest(words, 1),
                                    validation.isRunning(),
                                    all.stream().filter(FileChecks.Finding::error).count(),
                                    all.stream().filter(finding -> !finding.error()).count(),
                                    listed.size());
                            listed.stream()
                                    .limit(20)
                                    .forEach(
                                            finding ->
                                                    log.info(
                                                            "Script: Validation   {} {} {}",
                                                            finding.error() ? "error" : "warning",
                                                            finding.check(),
                                                            ValidationLog.line(finding)));
                        }
                        case "filter" ->
                                validation.filter(
                                        words.length > 1 && Boolean.parseBoolean(words[1]),
                                        words.length > 2 && Boolean.parseBoolean(words[2]),
                                        rest(words, 3));
                        case "pick" -> {
                            final FileChecks.Finding finding =
                                    validation.pick(
                                            words.length > 1 ? Integer.parseInt(words[1]) : 0);
                            log.info(
                                    "Script: Validation picked {}, Details marks {}",
                                    finding == null ? null : ValidationLog.line(finding),
                                    workbench.getDetailsPanel().getFocusField());
                        }
                        default -> log.warn("Script: no validation command {}", words[0]);
                    }
                });
    }

    /**
     * Drive the rename dialog, logging "Script: Rename ..." with what it shows: "start path" (ask
     * to rename that file, as F2 does), "name path" (type its new path, relative to its root), "log
     * label" (whether it can be done, then each refusal, warning, move and rewrite, up to 20 of
     * each), "confirm" (rename, as the button does) and "cancel".
     *
     * @param command The command and its words, separated by spaces.
     */
    public static void rename(String command) {
        onWorkbench(
                workbench -> {
                    final RenameDialog dialog = workbench.getRenameDialog();
                    final String[] words = command.trim().split(SPACES);
                    switch (words[0]) {
                        case "start" -> dialog.start(Path.of(rest(words, 1)));
                        case "name" -> dialog.setName(rest(words, 1));
                        case "log" -> {
                            final Renames.Plan plan = dialog.currentPlan();
                            if (plan == null) {
                                log.info("Script: Rename {}: closed", rest(words, 1));
                                return;
                            }
                            log.info(
                                    "Script: Rename {}: can {}, {} moves, {} rewrites",
                                    rest(words, 1),
                                    plan.canApply(),
                                    plan.moves().size(),
                                    plan.changes().size());
                            plan.refusals().stream()
                                    .limit(20)
                                    .forEach(r -> log.info("Script: Rename   refused: {}", r));
                            plan.warnings().stream()
                                    .limit(20)
                                    .forEach(w -> log.info("Script: Rename   warning: {}", w));
                            plan.moves().stream()
                                    .limit(20)
                                    .forEach(
                                            m ->
                                                    log.info(
                                                            "Script: Rename   move {} to {}",
                                                            m.from().getFileName(),
                                                            m.to().getFileName()));
                            plan.changes().stream()
                                    .limit(20)
                                    .forEach(
                                            c ->
                                                    log.info(
                                                            "Script: Rename   rewrite {}: {}",
                                                            c.file().getFileName(),
                                                            String.join("; ", c.what())));
                        }
                        case "confirm" -> log.info("Script: Rename confirmed {}", dialog.confirm());
                        case "cancel" -> dialog.cancel();
                        default -> log.warn("Script: no rename command {}", words[0]);
                    }
                });
    }

    /**
     * Do what a tile's menu does, logging "Script: Action ..." with the result: "copyName path"
     * (logs the clipboard after), "look path" (a look made from a texture), and "duplicate path" (a
     * variant or copy), each logging the file made and its text.
     *
     * @param command The command and the file's path.
     */
    public static void action(String command) {
        onWorkbench(
                workbench -> {
                    final String[] words = command.trim().split(SPACES);
                    final Path file = Path.of(rest(words, 1));
                    switch (words[0]) {
                        case "copyName" ->
                                log.info(
                                        "Script: Action copied {}, clipboard {}",
                                        workbench.copyName(file),
                                        com.ikalagaming.graphics.gui.IkGui.getClipboardText());
                        case "look", "duplicate" -> {
                            final Path made =
                                    "look".equals(words[0])
                                            ? workbench.makeLook(file)
                                            : workbench.duplicate(file);
                            String text = null;
                            try {
                                text = made == null ? null : Files.readString(made);
                            } catch (IOException e) {
                                text = e.getMessage();
                            }
                            log.info(
                                    "Script: Action {} made {}: {}",
                                    words[0],
                                    made == null ? null : made.getFileName(),
                                    text == null ? null : text.replace('\n', ' ').trim());
                        }
                        default -> log.warn("Script: no action {}", words[0]);
                    }
                });
    }

    /**
     * Do what a tile's menu does on a file in a folder, as {@link #action(String)} does.
     *
     * @param command The command.
     * @param folder The folder.
     * @param name The file's path in it.
     */
    public static void action(String command, String folder, String name) {
        action(command + " " + Path.of(folder, name));
    }

    /**
     * Change the workbench's graph with a file in a folder, as {@link #graph(String)} does with the
     * command and the file's path.
     *
     * @param command The command.
     * @param folder The folder.
     * @param name The file's path in it.
     */
    public static void graph(String command, String folder, String name) {
        graph(command + " " + Path.of(folder, name));
    }

    /**
     * Drive the rename dialog with a file in a folder, as {@link #rename(String)} does with the
     * command and the file's path.
     *
     * @param command The command.
     * @param folder The folder.
     * @param name The file's path in it.
     */
    public static void rename(String command, String folder, String name) {
        rename(command + " " + Path.of(folder, name));
    }

    /**
     * Drive the workbench's undo stack and saving, logging "Script: Edits ..." with what it did:
     * "undo" and "redo" (the last edit in any editor), "saveAll", "back" (as the Back button: asks
     * when files are unsaved), "discard" (drop every edit not saved), "stay", "open save", "open
     * discard" and "open cancel" (answers to the question an open asks when it would drop edits),
     * and "log label" (what undo and redo would do, the files not saved, whether Back is asking,
     * and what an open is asking about).
     *
     * @param command The command and its words, separated by spaces.
     */
    public static void edits(String command) {
        onWorkbench(
                workbench -> {
                    final String[] words = command.trim().split(SPACES);
                    switch (words[0]) {
                        case "undo" -> log.info("Script: Edits undid {}", workbench.undo());
                        case "redo" -> log.info("Script: Edits redid {}", workbench.redo());
                        case "saveAll" ->
                                log.info("Script: Edits saved all {}", workbench.saveAll());
                        case "back" -> workbench.goBack();
                        case "discard" -> workbench.discardAll();
                        case "stay" -> workbench.stay();
                        case "open" ->
                                workbench.answerReplacing(
                                        switch (words.length > 1 ? words[1] : "") {
                                            case "save" -> Boolean.TRUE;
                                            case "discard" -> Boolean.FALSE;
                                            default -> null;
                                        });
                        case "log" ->
                                log.info(
                                        "Script: Edits {}: undo {}, redo {}, unsaved {}, asking {},"
                                                + " opening over {}",
                                        rest(words, 1),
                                        workbench.getEditHistory().nextUndo(),
                                        workbench.getEditHistory().nextRedo(),
                                        workbench.unsaved().stream()
                                                .map(file -> file.getFileName().toString())
                                                .toList(),
                                        workbench.isLeaving(),
                                        workbench.getReplacing());
                        default -> log.warn("Script: no edits command {}", words[0]);
                    }
                });
    }

    /**
     * Drive the Details panel, logging "Script: Details ..." with what it shows: "log label" (the
     * files shown, their kind, each field's value, mixed ones marked, and whether they changed),
     * "path path value" and "append path value" (a nested value of the one file shown, as in {@code
     * density.args[0].points[1].y}, or an entry added to a list; a value is a number, true or
     * false, "none", {@code x=2, y=100} for an object, or text), "set field value" (on every file
     * shown, as its control does: a number, true or false, a list as comma separated words), "reset
     * field" (back to its default), "show" (the panel in front), "save" or "revert".
     *
     * @param command The command and its words, separated by spaces.
     */
    public static void details(String command) {
        onWorkbench(
                workbench -> {
                    final DetailsPanel panel = workbench.getDetailsPanel();
                    final String[] words = command.trim().split(SPACES);
                    final var shown = panel.shown();
                    switch (words[0]) {
                        case "log" -> logDetails(rest(words, 1), shown);
                        case "set" -> {
                            if (shown.isEmpty() || words.length < 3) {
                                log.info("Script: Details set nothing");
                                return;
                            }
                            final var field = shown.getFirst().format().schema().field(words[1]);
                            log.info(
                                    "Script: Details set {} {}",
                                    words[1],
                                    field != null
                                            && panel.set(
                                                    words[1], parseValue(field, rest(words, 2))));
                        }
                        case "reset" -> panel.set(rest(words, 1), null);
                        case "show" -> workbench.showDetails();
                        case "path", "append" ->
                                log.info(
                                        "Script: Details {} {} {}",
                                        words[0],
                                        words[1],
                                        panel.setPath(
                                                words[1],
                                                guessValue(rest(words, 2)),
                                                "append".equals(words[0])));
                        case "save" -> log.info("Script: Details saved {}", panel.save(shown));
                        case "revert" -> panel.revert(shown);
                        default -> log.warn("Script: no details command {}", words[0]);
                    }
                });
    }

    /**
     * Log a text file's lines, joined by " | ", as "Script: File name: text", to check what was
     * saved.
     *
     * @param folder The folder.
     * @param name The file's path in it.
     */
    public static void logFile(String folder, String name) {
        // In turn with the workbench's steps, so it sees what they saved
        onWorkbench(
                workbench -> {
                    try {
                        log.info(
                                "Script: File {}: {}",
                                name,
                                String.join(" | ", Files.readAllLines(Path.of(folder, name))));
                    } catch (IOException e) {
                        log.info("Script: File {} unreadable: {}", name, e.getMessage());
                    }
                });
    }

    /**
     * Log what the Details panel shows.
     *
     * @param label What to call this point in the log.
     * @param shown The files shown.
     */
    private static void logDetails(String label, java.util.List<DetailsPanel.Edited> shown) {
        if (shown.isEmpty()) {
            log.info("Script: Details {} shows nothing", label);
            return;
        }
        final var schema = shown.getFirst().format().schema();
        final java.util.List<String> fields = new java.util.ArrayList<>();
        for (var field : schema.fields()) {
            final Object first = shown.getFirst().value(field);
            final boolean mixed =
                    shown.stream()
                            .anyMatch(
                                    state ->
                                            !String.valueOf(state.value(field))
                                                    .equals(String.valueOf(first)));
            fields.add(field.name() + "=" + (mixed ? "mixed" : first));
        }
        log.info(
                "Script: Details {}: {} {} files, changed {}: {}",
                label,
                shown.size(),
                schema.name(),
                shown.stream().anyMatch(DetailsPanel.Edited::dirty),
                fields);
    }

    /**
     * A nested value from a script's text, by its look: "none" for none, true or false, a number,
     * {@code x=2, y=100} for an object of numbers, else text.
     *
     * @param text The text.
     * @return The value.
     */
    private static Object guessValue(String text) {
        if ("none".equals(text)) {
            return null;
        }
        if ("true".equals(text) || "false".equals(text)) {
            return Boolean.parseBoolean(text);
        }
        if (text.contains("=")) {
            final java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
            for (String pair : text.split(",")) {
                final String[] parts = pair.split("=", 2);
                map.put(parts[0].trim(), guessValue(parts[1].trim()));
            }
            return map;
        }
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException e) {
            return text;
        }
    }

    /**
     * A field's value from a script's text.
     *
     * @param field The field.
     * @param text The text.
     * @return The value, of the field's Java type.
     */
    private static Object parseValue(com.ikalagaming.util.schema.Field field, String text) {
        return switch (field.kind()) {
            case NUMBER -> Double.parseDouble(text);
            case INTEGER -> Long.parseLong(text);
            case FLAG -> Boolean.parseBoolean(text);
            case TEXT_LIST -> java.util.Arrays.stream(text.split(",")).map(String::trim).toList();
            case NUMBER_LIST ->
                    java.util.Arrays.stream(text.split(","))
                            .map(String::trim)
                            .map(Double::parseDouble)
                            .toList();
            default -> text;
        };
    }

    /**
     * Log the look file's text and its render material file's roughness, as saved.
     *
     * @param editor The look editor.
     */
    private static void logLookFiles(LookEditor editor) {
        final Path file = editor.getFile();
        final var look = editor.getEdited();
        if (file == null || look == null) {
            log.info("Script: Look files: none open");
            return;
        }
        try {
            final Path material =
                    com.ikalagaming.converter.content.BlockContent.materialFile(look).orElse(null);
            log.info(
                    "Script: Look files: {} | material roughness {}",
                    Files.readString(file).strip(),
                    material == null
                            ? null
                            : AssetConvert.readMaterial(material).material().getRoughness());
        } catch (IOException | RuntimeException e) {
            log.info("Script: Look files unreadable: {}", e.getMessage());
        }
    }

    /**
     * Act on a slot by its label: "pick text" takes the picker's first match, "use" the Assets
     * panel's selection, "clear" empties it.
     *
     * @param action The action.
     * @param label The slot's label.
     * @param argument The search text for "pick"; ignored otherwise.
     */
    public static void slot(String action, String label, String argument) {
        onWorkbench(workbench -> workbench.getAssetSlots().request(label, action, argument));
    }

    /**
     * Act on a slot by its label: "use" the Assets panel's selection, or "clear".
     *
     * @param action The action.
     * @param label The slot's label.
     */
    public static void slot(String action, String label) {
        slot(action, label, "");
    }

    /**
     * Drop a file in a folder on a slot, as a drag from the Assets panel does, if the slot takes
     * it.
     *
     * @param label The slot's label.
     * @param folder The folder.
     * @param name The file's path in it.
     */
    public static void slotDrop(String label, String folder, String name) {
        slot("drop", label, Path.of(folder, name).toString());
    }

    /**
     * Save the material the 3D view's material editor edits to a file, and log its text, as
     * "Script: Material saved ...".
     *
     * @param folder The folder.
     * @param name The file name, ending in .material.yml for text.
     */
    public static void materialSave(String folder, String name) {
        onWorkbench(
                workbench -> {
                    final SceneView view = workbench.getSceneView();
                    final var placement = view.getPlacement();
                    final Path file = Path.of(folder, name);
                    if (placement == null || !view.getMaterials().saveSelected(placement, file)) {
                        log.info("Script: Material saved nothing, as none is edited");
                        return;
                    }
                    try {
                        log.info(
                                "Script: Material saved {}: {}",
                                name,
                                java.nio.file.Files.readString(file)
                                        .replace("\r", "")
                                        .replace('\n', '|'));
                    } catch (java.io.IOException e) {
                        log.info("Script: Material saved {}, unreadable: {}", name, e.getMessage());
                    }
                });
    }

    /**
     * Log what the References panel shows.
     *
     * @param viewer The panel.
     * @param label What to call this point in the log.
     */
    private static void logReferences(ReferenceViewer viewer, String label) {
        final ReferenceViewer.Around around = viewer.getAround();
        final ReferenceViewer.Built built = viewer.getBuilt();
        if (around == null || built == null) {
            log.info("Script: References {} shows nothing", label);
            return;
        }
        final java.util.List<String> comments = new java.util.ArrayList<>();
        for (var node : built.graph().nodes()) {
            if (node.getComment() != null) {
                comments.add(node.getComment());
            }
        }
        log.info(
                "Script: References {} of {}: used by {}, uses {}, missing {}, bubbles {}, canvas"
                        + " {}",
                label,
                around.center().getFileName(),
                names(around.users()),
                names(around.uses()),
                built.errors().values(),
                comments,
                rectText(viewer.getEditor().getCanvas().getRect()));
    }

    /**
     * A rectangle as text, its corners in pixels.
     *
     * @param rect The rectangle.
     * @return The text.
     */
    private static String rectText(com.ikalagaming.graphics.gui.util.RectFloat rect) {
        return String.format(
                java.util.Locale.ROOT,
                "(%.0f, %.0f)-(%.0f, %.0f)",
                rect.getLeft(),
                rect.getTop(),
                rect.getRight(),
                rect.getBottom());
    }

    /**
     * The names of the files beside the middle, or what a missing one names.
     *
     * @param sides The files.
     * @return The names.
     */
    private static java.util.List<String> names(java.util.List<ReferenceViewer.Side> sides) {
        return sides.stream()
                .map(
                        side ->
                                side.file() == null
                                        ? side.name()
                                        : side.file().getFileName().toString())
                .toList();
    }

    /**
     * Log whether the looks shown using the middle file are the looks, under the asset roots, whose
     * text names its ID: a search of the looks, as by hand.
     *
     * @param workbench The workbench.
     * @param viewer The References panel.
     */
    private static void grepLooks(Workbench workbench, ReferenceViewer viewer) {
        final ReferenceViewer.Around around = viewer.getAround();
        final var snapshot = workbench.getAssets().getSnapshot();
        final var entry = around == null ? null : snapshot.entry(around.center());
        if (entry == null || entry.id() == null) {
            log.info("Script: References grep has no ID to search for");
            return;
        }
        final java.util.Set<Path> grep = new java.util.TreeSet<>();
        for (var other : snapshot.entries()) {
            if (!other.file().toString().endsWith(".kvt")
                    || !other.file().toString().replace('\\', '/').contains("/looks/")) {
                continue;
            }
            try {
                final String text = java.nio.file.Files.readString(other.file());
                if (text.contains("\"" + entry.id() + "\"")
                        || text.contains("\"" + entry.id() + "#")) {
                    grep.add(other.file());
                }
            } catch (java.io.IOException e) {
                log.warn("Script: References grep can't read {}", other.file());
            }
        }
        final java.util.Set<Path> shown = new java.util.TreeSet<>();
        for (ReferenceViewer.Side side : around.users()) {
            if (side.file() != null && grep.contains(side.file())) {
                shown.add(side.file());
            } else if (side.file() != null
                    && side.file().toString().replace('\\', '/').contains("/looks/")) {
                shown.add(side.file());
            }
        }
        log.info(
                "Script: References grep of {}: {} looks name it, {} shown, same {}",
                entry.id(),
                grep.size(),
                shown.size(),
                grep.equals(shown));
    }

    /**
     * A shown file with a name.
     *
     * @param assets The Assets panel.
     * @param name The file's name.
     * @return The file, or null if none shown has it.
     */
    private static @Nullable Path shownNamed(AssetBrowser assets, String name) {
        return assets.getShown().stream()
                .map(AssetIndex.Entry::file)
                .filter(file -> file.getFileName().toString().equals(name))
                .findFirst()
                .orElse(null);
    }

    /**
     * Drive the workbench's asset index with a folder, as {@link #index(String)} does with the
     * command and the folder.
     *
     * @param command The command.
     * @param folder The folder.
     */
    public static void index(String command, String folder) {
        index(command + " " + folder);
    }

    /**
     * Drive the workbench's asset index with a file in a folder, as {@link #index(String)} does
     * with the command and the file's path.
     *
     * @param command The command.
     * @param folder The folder.
     * @param name The file's path in it.
     */
    public static void index(String command, String folder, String name) {
        index(command + " " + Path.of(folder, name));
    }

    /**
     * Drive the workbench's References panel with a file in a folder, as {@link
     * #references(String)} does with the command and the file's path.
     *
     * @param command The command.
     * @param folder The folder.
     * @param name The file's path in it.
     */
    public static void references(String command, String folder, String name) {
        references(command + " " + Path.of(folder, name));
    }

    /**
     * Save the workbench's graph to a file, logging "Script: Graph saved" with it.
     *
     * @param folder The folder.
     * @param name The file name.
     */
    public static void graphSave(String folder, String name) {
        onWorkbench(
                workbench -> {
                    if (workbench.getGraphTool().save(Path.of(folder, name))) {
                        log.info("Script: Graph saved {}", name);
                    }
                });
    }

    /**
     * Open a graph file in the workbench's graph panel, logging "Script: Graph opened" with it.
     *
     * @param folder The folder.
     * @param name The file name.
     */
    public static void graphOpen(String folder, String name) {
        onWorkbench(
                workbench -> {
                    showMenu(false);
                    workbench.setVisible(true);
                    workbench.open(Path.of(folder, name));
                    log.info("Script: Graph opened {}", name);
                });
    }

    /**
     * Save what the workbench's 3D viewer shows to a PNG file, once its preview has settled, and
     * log "Script: Captured" with the file, or why it failed.
     *
     * @param folder The folder to save in.
     * @param name The file name.
     */
    public static void captureScene(String folder, String name) {
        onWorkbench(workbench -> capture(workbench.getSceneHost(), folder, name));
    }

    /**
     * Save what a host shows to a PNG file, logging how it went.
     *
     * @param host The host.
     * @param folder The folder to save in.
     * @param name The file name.
     */
    private static void capture(PreviewHost host, String folder, String name) {
        host.capture(Path.of(folder, name))
                .whenComplete(
                        (saved, error) -> {
                            if (error == null) {
                                log.info("Script: Captured {}", saved);
                            } else {
                                log.warn("Script: capture failed: {}", error.getMessage());
                            }
                        });
    }

    /**
     * Open one of the sample containers in the workbench, writing them first, as the Files panel's
     * Write samples button does.
     *
     * @param name The sample's file name, like "valid.ika" or "bad-checksum.ika".
     */
    public static void openSample(String name) {
        onWorkbench(
                workbench -> {
                    showMenu(false);
                    workbench.setVisible(true);
                    workbench.openSample(name);
                });
    }

    /**
     * Show a swatch in the workbench's viewer: a square of linear red rising across and green
     * rising down, for checks of swatches.
     *
     * @param size The width and height in pixels.
     */
    public static void showSwatch(int size) {
        final float[] rgba = new float[size * size * 4];
        for (int y = 0; y < size; ++y) {
            for (int x = 0; x < size; ++x) {
                final int first = (y * size + x) * 4;
                rgba[first] = (x + 0.5f) / size;
                rgba[first + 1] = (y + 0.5f) / size;
                rgba[first + 3] = 1;
            }
        }
        onWorkbench(
                workbench -> {
                    showMenu(false);
                    workbench.setVisible(true);
                    workbench.showSwatch("gradient", rgba, size, size);
                });
    }

    /**
     * Open a tool another plugin offers, as the main menu's button for it does, for checks that
     * can't click the menu.
     *
     * @param id The tool's ID, like "characters/editor".
     */
    public static void openTool(String id) {
        final var ui = graphics().ui();
        ui.post(
                () -> {
                    final var tool =
                            ui.tools().get().stream()
                                    .filter(offered -> offered.id().equals(id))
                                    .findFirst();
                    if (tool.isEmpty()) {
                        log.warn("Script: no tool {}", id);
                        return;
                    }
                    showMenu(false);
                    tool.get().open().accept(() -> showMenu(true));
                });
    }

    /**
     * Put the camera somewhere, for checks to look at a scene from a known place: the workbench's
     * 3D viewer's, while it shows a scene, else the world's. The viewer's orbit follows it.
     *
     * @param x Where it is.
     * @param y Where it is.
     * @param z Where it is.
     * @param pitch How far it looks down, in radians.
     * @param yaw How far it turns, in radians.
     */
    public static void placeCamera(double x, double y, double z, double pitch, double yaw) {
        graphics()
                .ui()
                .post(
                        () -> {
                            final var camera = camera();
                            camera.setPosition(x, y, z);
                            camera.setRotation((float) pitch, (float) yaw);
                        });
    }

    /**
     * Set how small a coverage volume must be on screen to be drawn as its shell, for checks that
     * compare shells with volumes.
     *
     * @param pixels The sphere's radius on screen, in pixels; 0 never draws shells.
     */
    public static void setShellPixels(double pixels) {
        graphics().ui().post(() -> GraphicsManager.getSettings().lodShellPixels = (float) pixels);
    }

    /**
     * Move the camera by some amount, for checks that fly through a scene a frame at a time: the
     * workbench's 3D viewer's, while it shows a scene, else the world's.
     *
     * @param dx How far along x.
     * @param dy How far along y.
     * @param dz How far along z.
     */
    public static void moveCamera(double dx, double dy, double dz) {
        graphics()
                .ui()
                .post(
                        () -> {
                            final var camera = camera();
                            final var at = camera.getPosition();
                            camera.setPosition(at.x + dx, at.y + dy, at.z + dz);
                        });
    }

    /**
     * The camera checks move: the workbench's 3D viewer's, while it has a preview, else the
     * world's. Render thread.
     *
     * @return The camera.
     */
    private static Camera camera() {
        final PreviewView preview =
                PluginManager.getInstance()
                        .getPlugin(ConverterPlugin.PLUGIN_NAME)
                        .filter(ConverterPlugin.class::isInstance)
                        .map(plugin -> ((ConverterPlugin) plugin).getWorkbench())
                        .map(workbench -> workbench.getSceneView().getPreview())
                        .orElse(null);
        return preview != null
                ? preview.getScene().getCamera()
                : GraphicsManager.getScene().getCamera();
    }

    /**
     * The texture viewer the workbench's viewer panel shows, on its own or inside a swatch.
     *
     * @param workbench The workbench.
     * @return The viewer, or null if neither is shown.
     */
    private static TextureViewer textureViewer(Workbench workbench) {
        final Swatch swatch = workbench.getHost().viewer(Swatch.class);
        return swatch != null
                ? swatch.getViewer()
                : workbench.getHost().viewer(TextureViewer.class);
    }

    /**
     * Run something with the workbench on the render thread, if the plugin is enabled.
     *
     * @param action What to do.
     */
    private static void onWorkbench(Consumer<Workbench> action) {
        graphics()
                .ui()
                .post(
                        () ->
                                PluginManager.getInstance()
                                        .getPlugin(ConverterPlugin.PLUGIN_NAME)
                                        .filter(ConverterPlugin.class::isInstance)
                                        .map(plugin -> ((ConverterPlugin) plugin).getWorkbench())
                                        .ifPresent(action));
    }

    /**
     * The converter's graphics context.
     *
     * @return The context.
     */
    private static GraphicsContext graphics() {
        return GraphicsManager.forPlugin(ConverterPlugin.PLUGIN_NAME);
    }

    /** Static methods only. */
    private ConverterScripts() {}
}
