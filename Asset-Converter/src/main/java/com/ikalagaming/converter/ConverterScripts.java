package com.ikalagaming.converter;

import com.ikalagaming.converter.gui.window.MainMenu;
import com.ikalagaming.converter.scene.ImportedScene;
import com.ikalagaming.converter.scene.MeshExport;
import com.ikalagaming.converter.scene.SceneImporter;
import com.ikalagaming.converter.workbench.PreviewHost;
import com.ikalagaming.converter.workbench.Workbench;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.PreviewView;
import com.ikalagaming.graphics.scene.Camera;
import com.ikalagaming.graphics.vulkan.FrameTimings;
import com.ikalagaming.plugins.PluginInfo;
import com.ikalagaming.plugins.PluginManager;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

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
    static final String SPACES = "\\s+";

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
                    workbench.getScenes().openNamed(what);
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
        ViewScripts.savePreviews(folder, label);
    }

    /**
     * Log what the workbench's viewer shows, as "Script: Viewer ..." with its kind and file; for a
     * container, also whether it is readable and how many sections it has.
     */
    public static void logViewer() {
        ViewScripts.logViewer();
    }

    /**
     * Measure the average linear albedo of the texture the workbench's viewer shows, logging
     * "Script: Measured ..." with red, green, blue and luminance.
     */
    public static void measureViewer() {
        ViewScripts.measureViewer();
    }

    /**
     * Show the texture in the workbench's viewer 3x3 times, or once.
     *
     * @param tiled Whether to tile it.
     */
    public static void tileViewer(boolean tiled) {
        ViewScripts.tileViewer(tiled);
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
        ViewScripts.lightScene(name);
    }

    /**
     * Show the lit scene in the workbench's 3D viewer, or what its pixels are lit with, as its
     * toolbar list does, and log "Script: Showing" with the mode, or that there is none by that
     * name.
     *
     * @param mode The mode, like "Lit", "Base color", "Roughness" or "Far flat color".
     */
    public static void showScene(String mode) {
        ViewScripts.showScene(mode);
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
        ViewScripts.overlayScene(name, on);
    }

    /**
     * Pin the workbench's 3D view as a live B, for A/B comparison, and show A and B a given way:
     * "side by side" or "split".
     *
     * @param mode How to show A and B.
     */
    public static void pinScene(String mode) {
        ViewScripts.pinScene(mode);
    }

    /**
     * Show the open container's mesh in the 3D viewer, or its material on a sphere, as the
     * container viewer's buttons do, and log "Script: Showing the container's" with which, or that
     * it can't.
     *
     * @param what "mesh" or "material".
     */
    public static void containerInThreeD(String what) {
        ViewScripts.containerInThreeD(what);
    }

    /**
     * Show a scene from the 3D view's list, as picking it does: a shape like "Sphere", "Shader
     * ball", "Particle stage", or a context scene like "Wall". Logs "Script: Picked" with the
     * scene, or that there is none by that name.
     *
     * @param name The scene's name.
     */
    public static void pickScene(String name) {
        ViewScripts.pickScene(name);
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
        GraphScripts.graph(command);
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
        GraphScripts.modelGraphIn(folder, command);
    }

    /**
     * The words from one on, joined by spaces.
     *
     * @param words The words.
     * @param from The first to keep.
     * @return The text, empty if there are none.
     */
    static String rest(String[] words, int from) {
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
        AssetScripts.index(command);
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
        AssetScripts.browser(command);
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
        AssetScripts.references(command);
    }

    /**
     * Drive the asset slots, logging "Script: Slots ..." with what they show: "log", or an action
     * on a slot by its label, done the next frame it draws, as if by hand.
     *
     * @param action "log".
     */
    public static void slot(String action) {
        EditScripts.slot(action);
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
        EditScripts.look(command);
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
        AssetScripts.validation(command);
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
        AssetScripts.rename(command);
    }

    /**
     * Do what a tile's menu does, logging "Script: Action ..." with the result: "copyName path"
     * (logs the clipboard after), "look path" (a look made from a texture), and "duplicate path" (a
     * variant or copy), each logging the file made and its text.
     *
     * @param command The command and the file's path.
     */
    public static void action(String command) {
        AssetScripts.action(command);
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
        EditScripts.edits(command);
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
        EditScripts.details(command);
    }

    /**
     * Log a text file's lines, joined by " | ", as "Script: File name: text", to check what was
     * saved.
     *
     * @param folder The folder.
     * @param name The file's path in it.
     */
    public static void logFile(String folder, String name) {
        EditScripts.logFile(folder, name);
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
        EditScripts.materialSave(folder, name);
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
    static void capture(PreviewHost host, String folder, String name) {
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
        ViewScripts.showSwatch(size);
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
     * Run something with the workbench on the render thread, if the plugin is enabled.
     *
     * @param action What to do.
     */
    static void onWorkbench(Consumer<Workbench> action) {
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
    static GraphicsContext graphics() {
        return GraphicsManager.forPlugin(ConverterPlugin.PLUGIN_NAME);
    }

    /** Static methods only. */
    private ConverterScripts() {}
}
