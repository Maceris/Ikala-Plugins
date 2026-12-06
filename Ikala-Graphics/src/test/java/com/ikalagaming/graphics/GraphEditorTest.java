package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.Context;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.util.RectFloat;
import com.ikalagaming.graphics.ui.Anchors;
import com.ikalagaming.graphics.ui.Sizing;
import com.ikalagaming.graphics.ui.Surface;
import com.ikalagaming.graphics.ui.UiManager;
import com.ikalagaming.graphics.ui.graph.GraphEditor;
import com.ikalagaming.graphics.ui.graph.model.Graph;
import com.ikalagaming.graphics.ui.graph.model.GraphHistory;
import com.ikalagaming.graphics.ui.graph.model.NodeTypes;
import com.ikalagaming.graphics.ui.graph.model.TestGraphTypes;

import org.joml.Vector2f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Set;

/** The graph editor with real mouse and key input, on a headless IkGui context. */
class GraphEditorTest {

    /** A headless IkGui context and UI manager for each test. */
    @RegisterExtension final HeadlessUi ui = HeadlessUi.create().keyboardNavigation();

    private Context context;
    private UiManager manager;
    private GraphicsContext owner;
    private GraphEditor editor;
    private Graph graph;

    @BeforeEach
    void setUp() {
        context = ui.context();
        manager = ui.manager();
        owner = ui.owner();
        graph = new Graph(TestGraphTypes.nodes(), TestGraphTypes.pins());
        editor = new GraphEditor("editor", new GraphHistory(graph));
        manager.add(
                owner,
                new Surface("graph")
                        .anchors(Anchors.topLeft())
                        .width(Sizing.fixed(900))
                        .height(Sizing.fixed(600))
                        .content(editor.getCanvas()));
    }

    private void drag(Vector2f from, Vector2f to) {
        ui.drag(MouseButton.LEFT, from.x, from.y, to.x, to.y, 6);
    }

    private void click(Vector2f at) {
        ui.click(at.x, at.y);
    }

    private static Vector2f middle(RectFloat rect) {
        return new Vector2f(
                (rect.getLeft() + rect.getRight()) / 2, (rect.getTop() + rect.getBottom()) / 2);
    }

    /** The ID of the constant node {@link #threeNodes} adds. */
    private String constant;

    /** The ID of the add node {@link #threeNodes} adds. */
    private String add;

    /** The ID of the output node {@link #threeNodes} adds. */
    private String output;

    /** Add a constant, an add and an output node in a row, keeping the IDs the graph gave them. */
    private void threeNodes() {
        editor.getHistory().edit("Set up", g -> constant = g.add("math/constant", 0, 0).getId());
        editor.getHistory().edit("Set up", g -> add = g.add("math/add", 260, 0).getId());
        editor.getHistory().edit("Set up", g -> output = g.add("out/output", 520, 0).getId());
        editor.getHistory().clear();
        ui.frames(3);
    }

    /**
     * The one node of a type the test didn't add itself, made by the editor.
     *
     * @param type The node type.
     * @param known The IDs of the nodes of that type already known.
     * @return The new node's ID.
     */
    private String newNode(String type, String... known) {
        List<String> found =
                graph.nodes().stream()
                        .filter(n -> type.equals(n.getType()))
                        .map(n -> n.getId())
                        .filter(id -> !List.of(known).contains(id))
                        .toList();
        assertEquals(1, found.size(), "One new " + type + " node: " + found);
        return found.getFirst();
    }

    @Test
    void draggingFromAnOutputToAnInputLinks() {
        threeNodes();
        drag(editor.pinOnScreen(constant, "value", false), editor.pinOnScreen(add, "a", true));
        assertEquals(1, graph.links().size());
        assertEquals(constant, graph.linkInto(add, "a").fromNode());
        assertEquals("Link", editor.getHistory().nextUndo());
    }

    @Test
    void aDraggedLinkIsDrawnFromThePinPressed() {
        threeNodes();
        String[] below = new String[1];
        editor.getHistory().edit("Set up", g -> below[0] = g.add("math/constant", 0, 110).getId());
        ui.frames(3);
        // The pressed node isn't the last the editor checks for a pin under the mouse
        Vector2f pin = editor.pinOnScreen(constant, "value", false);
        Vector2f target = editor.pinOnScreen(add, "a", true);
        context.io.addMousePosEvent(pin.x, pin.y);
        ui.frame();
        context.io.addMouseButtonEvent(MouseButton.LEFT, true);
        ui.frame();
        context.io.addMousePosEvent((pin.x + target.x) / 2, (pin.y + target.y) / 2);
        ui.frames(2);
        // Drawn from the pin pressed, not the last pin the editor looked under the mouse at
        Vector2f start = editor.draggedLinkStart();
        assertEquals(pin.x, start.x, 0.5f, "Drawn from " + start + ", not the pin at " + pin);
        assertEquals(pin.y, start.y, 0.5f, "Drawn from " + start + ", not the pin at " + pin);
        context.io.addMousePosEvent(target.x, target.y);
        ui.frame();
        context.io.addMouseButtonEvent(MouseButton.LEFT, false);
        ui.frame();
        assertEquals(constant, graph.linkInto(add, "a").fromNode(), "Linked from the pin pressed");
    }

    @Test
    void linkingAcrossTypesAddsTheConversionNode() {
        threeNodes();
        drag(editor.pinOnScreen(add, "sum", false), editor.pinOnScreen(output, "color", true));
        String gray = newNode("math/gray");
        assertEquals(gray, graph.linkInto(output, "color").fromNode(), "Through gray");
    }

    @Test
    void aRefusedLinkChangesNothing() {
        threeNodes();
        drag(editor.pinOnScreen(output, "color", true), editor.pinOnScreen(add, "a", true));
        assertTrue(graph.links().isEmpty(), "Two inputs don't link");
        assertNull(editor.getHistory().nextUndo());
    }

    @Test
    void aLinkedInputPicksItsLinkUp() {
        threeNodes();
        editor.link(constant, "value", add, "a");
        ui.frames(2);
        drag(editor.pinOnScreen(add, "a", true), editor.pinOnScreen(add, "b", true));
        assertNull(graph.linkInto(add, "a"));
        assertEquals(constant, graph.linkInto(add, "b").fromNode(), "Moved to b");

        Vector2f empty = editor.getCanvas().toScreen(300, 300);
        drag(editor.pinOnScreen(add, "b", true), empty);
        assertTrue(graph.links().isEmpty(), "Dropped on nothing, it is gone");
    }

    @Test
    void droppingOnEmptyCanvasOpensTheSearch() {
        threeNodes();
        drag(editor.pinOnScreen(constant, "value", false), editor.getCanvas().toScreen(100, 300));
        ui.frames(2);
        assertTrue(editor.isSearchOpen());
        ui.press(Key.ESCAPE);
        ui.frames(2);
        assertFalse(editor.isSearchOpen());

        String added =
                editor.placeFirst(
                        "add",
                        new Vector2f(100, 300),
                        new GraphEditor.PinRef(constant, "value", false, "scalar"));
        assertEquals(newNode("math/add", add), added);
        assertEquals(
                constant, graph.linkInto(added, "a").fromNode(), "Linked to its first fitting pin");
    }

    @Test
    void clicksAndTheBoxSelect() {
        threeNodes();
        click(middle(editor.viewOf(add).getRect()));
        assertEquals(Set.of(add), editor.getSelection());

        context.io.addKeyEvent(Key.MOD_CTRL, true);
        click(middle(editor.viewOf(output).getRect()));
        context.io.addKeyEvent(Key.MOD_CTRL, false);
        ui.frame();
        assertEquals(Set.of(add, output), editor.getSelection());

        Vector2f from = editor.getCanvas().toScreen(-40, -40);
        Vector2f to = editor.getCanvas().toScreen(300, 100);
        drag(from, to);
        assertEquals(Set.of(constant, add), editor.getSelection());
    }

    @Test
    void draggingMovesTheSelectionAsOneEdit() {
        threeNodes();
        editor.select(List.of(constant, add));
        ui.frames(2);
        RectFloat rect = editor.viewOf(add).getRect();
        Vector2f start = middle(rect);
        float unit = editor.getCanvas().getUnit();
        drag(start, new Vector2f(start.x + 80 * unit, start.y + 40 * unit));
        assertEquals(80, graph.node(constant).getX(), 1);
        assertEquals(40, graph.node(constant).getY(), 1);
        assertEquals(340, graph.node(add).getX(), 1);
        assertEquals(520, graph.node(output).getX(), 0.01, "Unselected nodes stay");
        assertEquals("Move nodes", editor.getHistory().nextUndo());
        ui.pressWithCtrl(Key.Z);
        assertEquals(0, graph.node(constant).getX(), 0.01, "Undone in one step");
    }

    @Test
    void deleteUndoAndRedoFromTheKeyboard() {
        threeNodes();
        editor.link(constant, "value", add, "a");
        ui.frames(2);
        click(middle(editor.viewOf(add).getRect()));
        ui.press(Key.DELETE);
        assertNull(graph.node(add));
        assertTrue(graph.links().isEmpty());
        ui.pressWithCtrl(Key.Z);
        assertNotNull(graph.node(add));
        assertEquals(1, graph.links().size());
        ui.pressWithCtrl(Key.Y);
        assertNull(graph.node(add));
    }

    @Test
    void copyPasteAndDuplicate() {
        threeNodes();
        editor.link(constant, "value", add, "a");
        editor.select(List.of(constant, add));
        String text = editor.copySelection();
        assertTrue(text.startsWith(GraphEditor.CLIPBOARD_HEADER));
        List<String> pasted = editor.paste(text, 0, 200);
        String pastedAdd = newNode("math/add", add);
        String pastedConstant = newNode("math/constant", constant);
        assertEquals(List.of(pastedAdd, pastedConstant), pasted);
        assertEquals(pastedConstant, graph.linkInto(pastedAdd, "a").fromNode());
        assertEquals(200, graph.node(pastedConstant).getY(), 0.01);
        assertEquals(Set.of(pastedAdd, pastedConstant), editor.getSelection());

        List<String> duplicated = editor.duplicateSelection();
        assertEquals(2, duplicated.size());
        assertTrue(editor.paste("not a graph", 0, 0).isEmpty());
    }

    @Test
    void doubleClickingALinkAddsAReroute() {
        threeNodes();
        editor.link(constant, "value", add, "a");
        ui.frames(2);
        Vector2f from = editor.pinOnScreen(constant, "value", false);
        Vector2f to = editor.pinOnScreen(add, "a", true);
        Vector2f mid = new Vector2f(from).add(to).mul(0.5f);
        click(mid);
        click(mid);
        ui.frames(2);
        String reroute = newNode(NodeTypes.REROUTE);
        assertEquals(reroute, graph.linkInto(add, "a").fromNode());
        assertEquals(constant, graph.linkInto(reroute, "in").fromNode());
        assertEquals("scalar", graph.effectiveType(reroute, "out", false));
        assertEquals("Add reroute", editor.getHistory().nextUndo());
        Vector2f dot = middle(editor.viewOf(reroute).getRect());
        assertEquals(mid.x, dot.x, 2, "The dot sits where the link was clicked");
        assertEquals(mid.y, dot.y, 2);
    }

    @Test
    void framesCarryTheirNodesAndSizeByTheirCorner() {
        threeNodes();
        editor.select(List.of(constant, add));
        String id = editor.frameSelection("Inputs", 0, 0);
        ui.frames(2);
        Graph.Frame made = graph.frame(id);
        assertEquals(List.of(constant, add), graph.nodesIn(id));
        float unit = editor.getCanvas().getUnit();

        Vector2f title = editor.getCanvas().toScreen(made.getX() + 40, made.getY() + 8);
        drag(title, new Vector2f(title.x, title.y + 100 * unit));
        assertEquals(100, graph.node(constant).getY(), 1, "The nodes in it come along");
        assertEquals(100, graph.node(add).getY(), 1);
        assertEquals(0, graph.node(output).getY(), 0.01, "Outside, it stays");
        assertEquals("Move frame", editor.getHistory().nextUndo());

        Graph.Frame moved = graph.frame(id);
        float width = moved.getWidth();
        Vector2f corner =
                editor.getCanvas()
                        .toScreen(
                                moved.getX() + moved.getWidth() - 3,
                                moved.getY() + moved.getHeight() - 3);
        drag(corner, new Vector2f(corner.x + 50 * unit, corner.y));
        assertEquals(width + 50, graph.frame(id).getWidth(), 1);
        assertEquals("Size frame", editor.getHistory().nextUndo());
        editor.undo();
        editor.undo();
        assertEquals(0, graph.node(constant).getY(), 0.01, "Each drag is one edit");
    }

    @Test
    void collapsedAndTrimmedNodesShrink() {
        threeNodes();
        editor.link(constant, "value", add, "a");
        ui.frames(2);
        float full = editor.viewOf(add).getRect().getHeight();
        editor.setHideUnused(List.of(add), true);
        ui.frames(2);
        assertTrue(editor.viewOf(add).getRect().getHeight() < full, "Unlinked b is hidden");
        assertNull(editor.pinOnScreen(add, "b", true));
        assertNotNull(editor.pinOnScreen(add, "a", true));

        editor.setCollapsed(List.of(add), true);
        ui.frames(2);
        Vector2f a = editor.pinOnScreen(add, "a", true);
        assertNotNull(a, "A collapsed node's links meet its side");
        assertEquals(1, graph.links().size(), "Collapsing keeps the links");
        editor.undo();
        editor.undo();
        ui.frames(2);
        assertEquals(full, editor.viewOf(add).getRect().getHeight(), 0.01);
    }

    @Test
    void holdingABoundKeyAndClickingPlacesANode() {
        threeNodes();
        graph.getNodeTypes().bindKey('m', "math/add");
        context.io.addKeyEvent(Key.M, true);
        ui.frame();
        click(editor.getCanvas().toScreen(100, 300));
        context.io.addKeyEvent(Key.M, false);
        ui.frame();
        assertEquals(100, graph.node(newNode("math/add", add)).getX(), 8);
        assertEquals(
                2,
                graph.nodes().stream().filter(n -> "math/add".equals(n.getType())).count(),
                "One add node was placed beside the first");
    }

    @Test
    void aNodePlacedHalfInsideAFrameGrowsIt() {
        threeNodes();
        editor.select(List.of(constant));
        String id = editor.frameSelection("Inputs", 0, 0);
        ui.frames(2);
        Graph.Frame frame = graph.frame(id);
        float right = frame.getX() + frame.getWidth();
        float bottom = frame.getY() + frame.getHeight();
        // Its corner just inside the frame's, so most of it hangs out
        String added = editor.addNode("math/constant", right - 10, bottom - 10);
        float[] size = editor.sizeOf(added);
        assertNotNull(size, "Sized the frame it is added, before it is drawn");
        Graph.Frame grown = graph.frame(id);
        assertTrue(
                grown.getX() + grown.getWidth() >= right - 10 + size[0],
                "The frame grew to hold it across");
        assertTrue(grown.getY() + grown.getHeight() >= bottom - 10 + size[1], "and down");
        assertTrue(graph.nodesIn(id).contains(added));
        editor.undo();
        assertEquals(
                right,
                graph.frame(id).getX() + graph.frame(id).getWidth(),
                0.01,
                "Adding and growing are one edit");
    }

    @Test
    void alignAndStraightenWorkOnANodeAddedTheSameFrame() {
        threeNodes();
        // No frames between adding and lining up, as a script does
        String added = editor.addNode("math/add", 260, 200);
        editor.link(constant, "value", added, "b");
        assertTrue(editor.straighten(added), "Its pins are known before it is drawn");
        ui.frames(2);
        assertEquals(
                editor.pinOnScreen(constant, "value", false).y,
                editor.pinOnScreen(added, "b", true).y,
                0.5f,
                "The link is level");
        String other = editor.addNode("math/constant", 600, 400);
        editor.select(List.of(constant, other));
        editor.align(GraphEditor.Align.TOP);
        assertEquals(0, graph.node(other).getY(), 0.01);
    }

    @Test
    void aSelectedFrameIsDuplicatedMovedAndDeleted() {
        threeNodes();
        editor.select(List.of());
        final String frame = editor.frameSelection("Notes", 600, 400);
        assertEquals(List.of(frame), List.copyOf(editor.getSelectedAll()));
        assertTrue(editor.getSelection().isEmpty(), "The selection's nodes are only nodes");
        final List<String> copies = editor.duplicateSelection();
        assertEquals(1, copies.size());
        assertEquals(2, graph.frames().size(), "The frame was copied");
        editor.deleteSelection();
        assertEquals(1, graph.frames().size(), "The selected copy is gone");
        assertNotNull(graph.frame(frame));
        ui.frames(2);
    }

    @Test
    void aLockedGraphRefusesAddingQuietly() {
        threeNodes();
        editor.link(constant, "value", add, "a");
        final int nodes = graph.nodes().size();
        editor.getHistory().setLocked(true);
        // As an instance's graph is: nothing added, and nothing thrown
        assertNull(editor.addNode("math/constant", 10, 10));
        assertNull(editor.insertReroute(graph.links().iterator().next(), 50, 50));
        assertNull(editor.frameSelection("Comment", 0, 0));
        assertEquals(nodes, graph.nodes().size());
        ui.frames(2);
    }

    @Test
    void panningPastTheNodesKeepsGoing() {
        threeNodes();
        Vector2f before = editor.getCanvas().toScreen(0, 0);
        // Drag after drag across the view, far more than its width and the nodes' together
        for (int drag = 0; drag < 8; ++drag) {
            context.io.addMousePosEvent(100, 300);
            ui.frame();
            context.io.addMouseButtonEvent(MouseButton.MIDDLE, true);
            ui.frame();
            for (int step = 1; step <= 8; ++step) {
                context.io.addMousePosEvent(100 + step * 50, 300);
                ui.frame();
            }
            context.io.addMouseButtonEvent(MouseButton.MIDDLE, false);
            ui.frame();
        }
        ui.frames(2);
        Vector2f after = editor.getCanvas().toScreen(0, 0);
        assertEquals(before.x + 3200, after.x, 60, "The view followed every drag");
    }

    @Test
    void findSelectsAndAlignLinesUp() {
        threeNodes();
        editor.setComment(output, "The final color");
        assertEquals(List.of(output), editor.find("final"));
        assertEquals(List.of(add), editor.find("ADD"));
        editor.focus(add);
        ui.frames(2);
        assertEquals(Set.of(add), editor.getSelection());

        editor.getHistory().edit("Set up", g -> g.move(add, 260, 70));
        ui.frames(2);
        editor.select(List.of(constant, add, output));
        editor.align(GraphEditor.Align.TOP);
        assertEquals(0, graph.node(add).getY(), 0.01);
        editor.align(GraphEditor.Align.LEFT);
        assertEquals(0, graph.node(output).getX(), 0.01);
    }

    @Test
    void straightenLevelsTheLinkAndRemoveUnusedTrims() {
        threeNodes();
        editor.getHistory().edit("Set up", g -> g.move(add, 260, 55));
        editor.link(constant, "value", add, "a");
        editor.link(add, "sum", output, "color");
        ui.frames(2);
        assertTrue(editor.straighten(add));
        ui.frames(2);
        assertEquals(
                editor.pinOnScreen(constant, "value", false).y,
                editor.pinOnScreen(add, "a", true).y,
                0.5f);
        String[] unused = new String[1];
        editor.getHistory().edit("Set up", g -> unused[0] = g.add("math/constant", 0, 300).getId());
        assertEquals(1, editor.removeUnused());
        assertNull(graph.node(unused[0]));
    }

    @Test
    void clickingTheMinimapPans() {
        threeNodes();
        // Far enough out that the view can't show it all, so there is somewhere to pan
        editor.getHistory().edit("Set up", g -> g.add("math/constant", 2400, 1600));
        ui.frames(3);
        Vector2f before = editor.getCanvas().toScreen(0, 0);
        RectFloat map = editor.getMinimapRect();
        assertTrue(map.getWidth() > 0, "It shows in the corner");
        Vector2f corner = new Vector2f(map.getRight() - 3, map.getBottom() - 3);
        click(corner);
        ui.frames(2);
        Vector2f after = editor.getCanvas().toScreen(0, 0);
        assertTrue(before.distance(after) > 100, "The view moved to the far node");
        assertEquals(4, graph.nodes().size());
        assertTrue(editor.getSelection().isEmpty(), "No box selection either");

        editor.setMinimap(false);
        ui.frames(2);
        assertEquals(0, editor.getMinimapRect().getWidth(), 0.01);
        Vector2f hidden = editor.getCanvas().toScreen(0, 0);
        click(new Vector2f(map.getLeft() + 3, map.getTop() + 3));
        ui.frames(2);
        assertEquals(hidden.x, editor.getCanvas().toScreen(0, 0).x, 0.01, "Hidden, it doesn't pan");
    }
}
