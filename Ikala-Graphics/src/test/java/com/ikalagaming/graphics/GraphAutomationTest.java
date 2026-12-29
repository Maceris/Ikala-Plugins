package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.ui.Anchors;
import com.ikalagaming.graphics.ui.Sizing;
import com.ikalagaming.graphics.ui.Surface;
import com.ikalagaming.graphics.ui.graph.GraphEditor;
import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.graphics.ui.graph.model.GraphHistory;
import com.ikalagaming.graphics.ui.graph.model.TestGraphTypes;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The graph editor's menus, popups, tooltips and held keys, driven through UI automation steps at
 * the points the editor names, as scripts drive them.
 */
class GraphAutomationTest {

    /** A headless IkGui context and UI manager for each test. */
    @RegisterExtension final HeadlessUi ui = HeadlessUi.create();

    private static final String CANVAS = "graph//editor";

    private GraphEditor editor;
    private Graph graph;

    /** The ID of the constant node the graph starts with. */
    private String constant;

    /** The ID of the add node the graph starts with. */
    private String add;

    /** The ID of the output node the graph starts with. */
    private String output;

    @BeforeEach
    void setUp() {
        graph = new Graph(TestGraphTypes.nodes(), TestGraphTypes.pins());
        editor =
                new GraphEditor("editor", new GraphHistory(graph))
                        .validator(
                                g -> {
                                    Map<String, String> errors = new LinkedHashMap<>();
                                    if (g.node(add) != null && g.linkInto(add, "a") == null) {
                                        errors.put(add, "Input a isn't linked");
                                    }
                                    return errors;
                                });
        ui.manager()
                .add(
                        ui.owner(),
                        new Surface("graph")
                                .anchors(Anchors.topLeft())
                                .width(Sizing.fixed(900))
                                .height(Sizing.fixed(600))
                                .content(editor.getCanvas()));
        editor.getHistory().edit("Set up", g -> constant = g.add("math/constant", 0, 0).getId());
        editor.getHistory().edit("Set up", g -> add = g.add("math/add", 260, 0).getId());
        editor.getHistory().edit("Set up", g -> output = g.add("out/output", 520, 0).getId());
        editor.getHistory().clear();
        ui.frames(3);
    }

    @Test
    void theNodeMenuCollapsesAndComments() {
        ui.driver()
                .run(
                        steps ->
                                steps.mouseClickAt(CANVAS, "node " + add, MouseButton.RIGHT)
                                        .clickItem("*", "Collapse"));
        assertTrue(graph.node(add).isCollapsed());
        assertEquals("Collapse", editor.getHistory().nextUndo());

        ui.driver()
                .run(
                        steps ->
                                steps.mouseClickAt(CANVAS, "node " + add, MouseButton.RIGHT)
                                        .clickItem("*", "Comment...")
                                        .typeItem("*", "##comment", "Sums two", true));
        ui.frames(2);
        assertEquals("Sums two", graph.node(add).getComment());
    }

    @Test
    void framesAreMadeAndEditedFromTheirMenus() {
        ui.driver()
                .run(
                        steps ->
                                steps.mouseClickAt(CANVAS, "node " + add, MouseButton.LEFT)
                                        .mouseClickAt(CANVAS, "at 300 300", MouseButton.RIGHT)
                                        .clickItem("*", "Frame selection"));
        assertEquals(1, graph.frames().size());
        String frame = graph.frames().iterator().next().getId();

        ui.driver()
                .run(
                        steps ->
                                steps.mouseClickAt(CANVAS, "frame " + frame, MouseButton.RIGHT)
                                        .clickItem("*", "Edit...")
                                        .typeItem("*", "##frame", "Math", true));
        ui.frames(2);
        assertEquals("Math", graph.frame(frame).getText());
    }

    @Test
    void ctrlFFindsAndSelects() {
        ui.driver()
                .run(
                        steps ->
                                steps.mouseMoveTo(CANVAS, "at 300 300")
                                        .key(Key.F, Key.MOD_CTRL)
                                        .typeItem("*", "##find", "output", true));
        ui.frames(2);
        assertEquals(Set.of(output), editor.getSelection());
    }

    @Test
    void anErrorShowsInATooltip() {
        AtomicReference<String> shown = new AtomicReference<>();
        ui.driver()
                .run(
                        steps ->
                                steps.mouseMoveTo(CANVAS, "node " + add)
                                        .waitForTooltip("isn't linked")
                                        .tooltip(shown::set));
        assertEquals("Input a isn't linked", shown.get());

        ui.driver().run(steps -> steps.mouseMoveTo(CANVAS, "node " + constant).frames(3));
        AtomicReference<String> none = new AtomicReference<>("x");
        ui.driver().run(steps -> steps.tooltip(none::set));
        assertNull(none.get(), "No error, no tooltip");
    }

    @Test
    void aHeldKeyPlacesItsNode() {
        graph.getNodeTypes().bindKey('M', "math/add");
        ui.driver()
                .run(
                        steps ->
                                steps.mouseMoveTo(CANVAS, "at 100 300")
                                        .keyDown(Key.M)
                                        .mouseClickAt(CANVAS, "at 100 300", MouseButton.LEFT)
                                        .keyUp(Key.M));
        assertEquals(
                2,
                graph.nodes().stream().filter(n -> "math/add".equals(n.getType())).count(),
                "The held key's node was placed");
    }

    @Test
    void doubleClickingALinkAndDraggingAFrameByPoints() {
        editor.link(constant, "value", add, "a");
        ui.frames(2);
        ui.driver()
                .run(
                        steps ->
                                steps.mouseDoubleClickAt(
                                        CANVAS, "link " + constant + ".value " + add + ".a"));
        assertNotEquals(
                constant, graph.linkInto(add, "a").fromNode(), "The link selector found the link");

        editor.select(java.util.List.of(output));
        String frame = editor.frameSelection("Out", 0, 0);
        ui.frames(2);
        float before = graph.node(output).getY();
        ui.driver().run(steps -> steps.mouseDragAt(CANVAS, "frame " + frame, "at 640 200"));
        assertTrue(graph.node(output).getY() > before + 50, "The node moved with its frame");
    }
}
