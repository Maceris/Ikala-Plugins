package com.ikalagaming.converter;

import static com.ikalagaming.converter.ConverterScripts.GRAPH_ADDED;
import static com.ikalagaming.converter.ConverterScripts.SELECT;
import static com.ikalagaming.converter.ConverterScripts.onWorkbench;
import static com.ikalagaming.converter.ConverterScripts.rest;
import static com.ikalagaming.converter.ConverterScripts.showMenu;

import com.ikalagaming.converter.modelgraph.mesh.BuiltMesh;
import com.ikalagaming.converter.modelgraph.recipe.ModelEvaluator;
import com.ikalagaming.converter.workbench.GraphTool;
import com.ikalagaming.converter.workbench.ModelGraphTool;
import com.ikalagaming.graphics.ui.graph.GraphEditor;
import com.ikalagaming.graphics.ui.graph.model.Graph;

import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3d;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** What {@link ConverterScripts} does with the workbench's texture graph and model graph panels. */
@Slf4j
final class GraphScripts {
    /** Does {@link ConverterScripts#graph(String)}. */
    static void graph(String command) {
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
                        case "undo" -> workbench.getEdits().undo();
                        case "redo" -> workbench.getEdits().redo();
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

    /** Does {@link ConverterScripts#modelGraphIn(String, String)}. */
    static void modelGraphIn(String folder, String command) {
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
                        case "undo" -> workbench.getEdits().undo();
                        case "redo" -> workbench.getEdits().redo();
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

    private GraphScripts() {}
}
