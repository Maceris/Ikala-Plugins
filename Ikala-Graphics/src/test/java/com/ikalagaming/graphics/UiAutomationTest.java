package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.flags.ConfigFlags;
import com.ikalagaming.graphics.ui.Anchors;
import com.ikalagaming.graphics.ui.Button;
import com.ikalagaming.graphics.ui.Canvas;
import com.ikalagaming.graphics.ui.Column;
import com.ikalagaming.graphics.ui.Dropdown;
import com.ikalagaming.graphics.ui.Immediate;
import com.ikalagaming.graphics.ui.Label;
import com.ikalagaming.graphics.ui.Layer;
import com.ikalagaming.graphics.ui.Node;
import com.ikalagaming.graphics.ui.Scroll;
import com.ikalagaming.graphics.ui.Selectable;
import com.ikalagaming.graphics.ui.Sizing;
import com.ikalagaming.graphics.ui.Surface;
import com.ikalagaming.graphics.ui.TextInput;
import com.ikalagaming.graphics.ui.VirtualGrid;
import com.ikalagaming.graphics.ui.automation.UiAutomationException;
import com.ikalagaming.graphics.ui.graph.GraphNode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/** Automation runs driving retained UI with real IkGui input, on a headless IkGui context. */
class UiAutomationTest {

    /** A headless IkGui context and UI manager for each test. */
    @RegisterExtension final HeadlessUi ui = HeadlessUi.create();

    /** What buttons were clicked, in order. */
    private final List<String> clicks = new ArrayList<>();

    private Button button(String id, String text) {
        return new Button(id, text).onClick(() -> clicks.add(id));
    }

    private Surface show(String id, Node<?> content) {
        Surface surface = new Surface(id).anchors(Anchors.topLeft()).content(content);
        ui.manager().add(ui.owner(), surface);
        ui.frames(2);
        return surface;
    }

    private Surface showMenu() {
        return show(
                "menu",
                new Column("root")
                        .add(
                                new Label("title", "Main menu"),
                                button("play", "Play"),
                                button("quit", "Quit")));
    }

    private String failure(Consumer<com.ikalagaming.graphics.ui.automation.Steps> build) {
        return assertThrows(UiAutomationException.class, () -> ui.driver().run(build)).getMessage();
    }

    @Test
    void clickingFiresTheButtonOnce() {
        showMenu();
        ui.driver().run(steps -> steps.click("menu//play"));
        assertEquals(List.of("play"), clicks);
    }

    @Test
    void selectorsFindByPathIdTextAndAnySurface() {
        showMenu();
        ui.driver()
                .run(
                        steps ->
                                steps.click("menu/play")
                                        .click("menu//text=Quit")
                                        .click("*//play")
                                        .assertText("menu//title", "Main menu")
                                        .assertVisible("menu"));
        assertEquals(List.of("play", "quit", "play"), clicks);
    }

    @Test
    void missesExplainWhatIsThere() {
        showMenu();
        String path = failure(steps -> steps.click("menu/plya"));
        assertTrue(path.contains("'menu' has no child with ID 'plya'"), path);
        assertTrue(path.contains("children: title, play, quit"), path);

        String anywhere = failure(steps -> steps.assertVisible("menu//text=Options"));
        assertTrue(
                anywhere.startsWith("assertVisible(menu//text=Options): nothing under 'menu'"),
                anywhere);

        String surface = failure(steps -> steps.assertVisible("options//play"));
        assertTrue(
                surface.contains("no shown surface matches 'options//play' (shown: menu)"),
                surface);

        show("other", new Column("root").add(new Label("note", "Elsewhere")));
        String elsewhere = failure(steps -> steps.assertVisible("other//play"));
        assertTrue(
                elsewhere.contains("nothing under 'other' has ID 'play'; found at menu/play"),
                elsewhere);
    }

    @Test
    void surfaceIdsMayHoldSlashes() {
        show("converter/about", new Column("root").add(button("close", "Close")));
        ui.manager()
                .add(
                        ui.owner(),
                        new Surface("converter")
                                .anchors(Anchors.topRight())
                                .content(new Column("root").add(button("close", "Close"))));
        ui.frames(2);
        ui.driver().run(steps -> steps.click("converter/about//close").click("converter/close"));
        assertEquals(List.of("close", "close"), clicks);
        String message = failure(steps -> steps.click("converter/about/root"));
        assertTrue(message.contains("'converter/about' has no child with ID 'root'"), message);
    }

    @Test
    void twoMatchesAreAmbiguous() {
        show(
                "menu",
                new Column("root")
                        .add(
                                new Column("left").add(button("ok", "OK")),
                                new Column("right").add(button("ok", "OK"))));
        String message = failure(steps -> steps.click("menu//ok"));
        assertTrue(message.contains("ambiguous: menu/left/ok, menu/right/ok"), message);
        assertTrue(clicks.isEmpty());
    }

    @Test
    void labelsCantBeClicked() {
        showMenu();
        String message = failure(steps -> steps.click("menu//title"));
        assertTrue(message.contains("'menu/title' is a Label, which can't be clicked"), message);
    }

    @Test
    void aCoveredButtonIsNotClicked() {
        showMenu();
        ui.manager()
                .add(
                        ui.owner(),
                        new Surface("cover")
                                .anchors(Anchors.topLeft())
                                .width(Sizing.fixed(600))
                                .height(Sizing.fixed(600))
                                .layer(Layer.OVERLAY));
        ui.frames(2);

        String message = failure(steps -> steps.click("menu//play"));
        assertTrue(message.contains("is over window"), message);
        assertTrue(message.contains("but 'menu/play' isn't hovered"), message);
        assertTrue(clicks.isEmpty());
    }

    @Test
    void dropdownListsOpenInFrontOfAnOverlaySurface() {
        List<Integer> chosen = new ArrayList<>();
        Column rows = new Column("rows");
        rows.add(
                new Dropdown("first")
                        .options(List.of("On", "Off"))
                        .selected(0)
                        .onChange(chosen::add));
        for (int i = 0; i < 4; ++i) {
            rows.add(button("b" + i, "Row " + i));
        }
        ui.manager()
                .add(
                        ui.owner(),
                        new Surface("modal")
                                .anchors(Anchors.topLeft())
                                .layer(Layer.OVERLAY)
                                .content(
                                        new Column("root")
                                                .width(Sizing.fixed(300))
                                                .add(
                                                        new Scroll("scroll")
                                                                .height(Sizing.fixed(200))
                                                                .content(rows))));
        ui.frames(2);

        // The list opens over the rows below, so its second choice has to be in front of them
        ui.driver().run(steps -> steps.click("modal//first").clickItem("*", "Off"));
        assertEquals(List.of(1), chosen);
        assertTrue(clicks.isEmpty());
    }

    @Test
    void typingReplacesTheTextAndEnterSubmits() {
        List<String> submitted = new ArrayList<>();
        TextInput name = new TextInput("name", "old").onSubmit(submitted::add);
        show("form", new Column("root").width(Sizing.fixed(300)).add(name));

        ui.driver().run(steps -> steps.type("form//name", "new"));
        assertEquals("new", name.text());

        ui.driver().run(steps -> steps.type("form//name", "Ada", true));
        assertEquals("Ada", name.text());
        assertEquals("Ada", submitted.getLast());

        ui.driver().run(steps -> steps.type("form//name", ""));
        assertEquals("", name.text());
    }

    @Test
    void waitsSeeSurfacesShownLater() {
        CompletableFuture<Void> run =
                ui.manager()
                        .getAutomation()
                        .run(
                                ui.owner(),
                                steps -> steps.waitForVisible("late//go").click("late//go"));
        ui.frames(30);
        assertFalse(run.isDone());

        ui.manager()
                .add(
                        ui.owner(),
                        new Surface("late").anchors(Anchors.topLeft()).content(button("go", "Go")));
        ui.driver().await(run);
        assertEquals(List.of("go"), clicks);
    }

    @Test
    void waitsTimeOutInIkGuiTime() {
        long start = ui.context().time;
        String message = failure(steps -> steps.timeout(2).waitForVisible("never"));
        assertTrue(message.startsWith("waitForVisible(never): timed out after 2.00 s"), message);
        long waited = ui.context().time - start;
        assertTrue(waited >= 2000 && waited < 2200, "Waited " + waited + " ms");
    }

    @Test
    void waitForTextAndGone() {
        Label status = new Label("status", "Working");
        Surface surface = show("job", new Column("root").add(status));
        CompletableFuture<Void> done =
                ui.manager()
                        .getAutomation()
                        .run(ui.owner(), steps -> steps.waitForText("job//status", "Done"));
        ui.frames(5);
        assertFalse(done.isDone(), "Finished before the text was there");
        status.text("Done");
        ui.driver().await(done);

        CompletableFuture<Void> gone =
                ui.manager().getAutomation().run(ui.owner(), steps -> steps.waitForGone("job"));
        ui.frames(5);
        assertFalse(gone.isDone(), "Finished before the surface was gone");
        ui.manager().remove(ui.owner(), surface.getId());
        ui.driver().await(gone);
    }

    @Test
    void buttonsDeepInAScrollAreScrolledTo() {
        Column rows = new Column("rows");
        for (int i = 0; i < 50; ++i) {
            rows.add(button("b" + i, "Row " + i));
        }
        show(
                "list",
                new Column("root")
                        .width(Sizing.fixed(200))
                        .add(new Scroll("scroll").height(Sizing.fixed(100)).content(rows)));
        assertFalse(ui.manager().get("list").getContent().getChildren().isEmpty());

        ui.driver().run(steps -> steps.click("list//b40"));
        assertEquals(List.of("b40"), clicks);
    }

    @Test
    void virtualGridCellsAreMadeByScrolling() {
        VirtualGrid grid =
                new VirtualGrid("cells")
                        .cellSize(80, 20)
                        .height(Sizing.fixed(100))
                        .items(
                                10_000,
                                index ->
                                        new Selectable("c" + index, "Cell " + index)
                                                .onClick(() -> clicks.add("c" + index)));
        show("grid", new Column("root").width(Sizing.fixed(200)).add(grid));
        assertNull(grid.getCell(5000));

        ui.driver().run(steps -> steps.scrollToCell("grid//cells", 5000).click("grid//c5000"));
        assertEquals(List.of("c5000"), clicks);
    }

    @Test
    void graphNodesOnAZoomedCanvasAreClicked() {
        Canvas canvas =
                new Canvas("graph").zoom(2).width(Sizing.fixed(300)).height(Sizing.fixed(200));
        for (int i = 0; i < 3; ++i) {
            String id = "n" + i;
            GraphNode node = new GraphNode(id).label("Node " + i).onActivate(() -> clicks.add(id));
            node.position(i * 200, 0);
            canvas.add(node);
        }
        show("graph", new Column("root").add(canvas));

        // The last node starts out of view, so the canvas pans to it
        ui.driver().run(steps -> steps.click("graph//text=Node 2").click("graph//n0"));
        assertEquals(List.of("n2", "n0"), clicks);
    }

    @Test
    void keysMoveNavigationFocus() {
        ui.context().io.configFlags |= ConfigFlags.NAV_ENABLE_KEYBOARD;
        showMenu();
        ui.driver().run(steps -> steps.click("menu//play").key(Key.ARROW_DOWN).key(Key.SPACE));
        assertEquals(List.of("play", "quit"), clicks);
    }

    @Test
    void runsTakeTurns() {
        showMenu();
        CompletableFuture<Void> first =
                ui.manager().getAutomation().run(ui.owner(), steps -> steps.click("menu//play"));
        CompletableFuture<Void> second =
                ui.manager().getAutomation().run(ui.owner(), steps -> steps.click("menu//quit"));
        assertTrue(ui.manager().getAutomation().isDriving());
        ui.driver().await(second);
        assertTrue(first.isDone());
        assertEquals(List.of("play", "quit"), clicks);
        ui.frames(1);
        assertFalse(ui.manager().getAutomation().isDriving());
    }

    @Test
    void unloadingCancelsTheOwnersRuns() {
        showMenu();
        CompletableFuture<Void> run =
                ui.manager()
                        .getAutomation()
                        .run(ui.owner(), steps -> steps.waitForVisible("never"));
        ui.frames(3);
        ui.manager().removeAllOwnedBy(ui.owner());
        ui.frames(2);

        assertTrue(run.isCompletedExceptionally());
        CompletionException thrown = assertThrows(CompletionException.class, run::join);
        assertEquals("Test-Plugin has unloaded", thrown.getCause().getMessage());
        assertFalse(ui.manager().getAutomation().isDriving());
    }

    /** Unloading a plugin stops drawing its surfaces, not only listing them. */
    @Test
    void unloadingStopsDrawingTheOwnersSurfaces() {
        int[] draws = new int[1];
        show(
                "drawn",
                new Immediate("content", frame -> ++draws[0])
                        .width(Sizing.fixed(20))
                        .height(Sizing.fixed(20)));
        // Another plugin's, as nothing is drawn at all once no surface is left
        ui.manager()
                .add(
                        new GraphicsContext("Other-Plugin", null),
                        new Surface("other").content(new Label("label", "Still here")));
        ui.frames(2);
        assertTrue(draws[0] > 0);
        ui.manager().removeAllOwnedBy(ui.owner());
        ui.frame();
        int before = draws[0];
        ui.frames(2);
        assertEquals(before, draws[0]);
        assertEquals(1, ui.manager().surfaceCount());
    }

    /** A failed run lets go of the keys it held, or whatever runs next would see them down. */
    @Test
    void failedRunLetsGoOfKeys() {
        showMenu();
        failure(steps -> steps.keyDown(Key.LEFT_SHIFT).keyDown(Key.W).click("menu//nope"));
        ui.frames(3);
        assertFalse(IkGui.isKeyDown(Key.LEFT_SHIFT));
        assertFalse(IkGui.isKeyDown(Key.W));
    }

    /** So does one that is canceled, by its plugin unloading. */
    @Test
    void canceledRunLetsGoOfKeys() {
        showMenu();
        ui.manager()
                .getAutomation()
                .run(ui.owner(), steps -> steps.keyDown(Key.W).waitForVisible("never"));
        ui.frames(4);
        assertTrue(IkGui.isKeyDown(Key.W));
        ui.manager().removeAllOwnedBy(ui.owner());
        ui.frames(3);
        assertFalse(IkGui.isKeyDown(Key.W));
    }

    /** A run that finishes leaves held what it didn't let go of, for the next to go on with. */
    @Test
    void finishedRunKeepsKeysHeld() {
        showMenu();
        ui.driver().run(steps -> steps.keyDown(Key.W));
        ui.frames(3);
        assertTrue(IkGui.isKeyDown(Key.W));
        ui.driver().run(steps -> steps.keyUp(Key.W));
        ui.frames(3);
        assertFalse(IkGui.isKeyDown(Key.W));
    }

    /** Whatever a step throws fails the run, rather than the frame it ran in. */
    @Test
    void anythingAStepThrowsFailsTheRun() {
        showMenu();
        IllegalStateException problem = new IllegalStateException("broken check");
        UiAutomationException thrown =
                assertThrows(
                        UiAutomationException.class,
                        () ->
                                ui.driver()
                                        .run(
                                                steps ->
                                                        steps.exists(
                                                                "menu",
                                                                found -> {
                                                                    throw problem;
                                                                })));
        assertTrue(thrown.getMessage().contains("broken check"), thrown.getMessage());
        assertSame(problem, thrown.getCause());
        assertFalse(ui.manager().getAutomation().isDriving());
        ui.driver().run(steps -> steps.click("menu//play"));
        assertEquals(List.of("play"), clicks);
    }

    /** Text set after a submit, like clearing the field, makes typing the same again a change. */
    @Test
    void sameTextIsSubmittedAgainAfterBeingCleared() {
        List<String> submitted = new ArrayList<>();
        TextInput input = new TextInput("name", "");
        input.onSubmit(
                text -> {
                    submitted.add(text);
                    input.text("");
                });
        show("form", new Column("root").add(input, button("other", "Other")));
        ui.driver().run(steps -> steps.type("form//name", "hello").click("form//other"));
        assertEquals(List.of("hello"), submitted);
        ui.driver().run(steps -> steps.type("form//name", "hello").click("form//other"));
        assertEquals(List.of("hello", "hello"), submitted);
    }

    @Test
    void existsReportsWithoutFailing() {
        showMenu();
        List<Boolean> found = new ArrayList<>();
        ui.driver()
                .run(
                        steps ->
                                steps.exists("menu//play", found::add)
                                        .exists("menu//nope", found::add));
        assertEquals(List.of(true, false), found);
    }
}
