package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.Context;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.ui.Container;
import com.ikalagaming.graphics.ui.Label;
import com.ikalagaming.graphics.ui.Node;
import com.ikalagaming.graphics.ui.Surface;
import com.ikalagaming.graphics.ui.UiManager;
import com.ikalagaming.graphics.ui.script.ScriptUi;
import com.ikalagaming.graphics.ui.spec.Observable;
import com.ikalagaming.graphics.ui.spec.SpecBindings;
import com.ikalagaming.graphics.ui.spec.SpecException;
import com.ikalagaming.graphics.ui.spec.SpecInstance;
import com.ikalagaming.graphics.ui.spec.SpecLoader;
import com.ikalagaming.graphics.ui.spec.UiSpec;
import com.ikalagaming.scripting.ScriptLaunch;
import com.ikalagaming.scripting.ScriptManager;
import com.ikalagaming.scripting.interpreter.ScriptRuntime;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Scripts driving retained UI through the {@code ui} global, and specs resuming and starting
 * scripts, on a headless IkGui context. Scripts run on the script thread, so the tests draw frames
 * on this thread until the script has done what they expect.
 */
public class ScriptUiTest {

    /** A headless IkGui context and UI manager for each test. */
    @RegisterExtension final HeadlessUi ui = HeadlessUi.create().owner(PLUGIN);

    /** Collects what scripts report, given to them as the global {@code out}. */
    public static final class Recorder {
        /** What was reported, in order. */
        private final List<Object> values = new CopyOnWriteArrayList<>();

        /**
         * Report a value.
         *
         * @param value The value.
         */
        public void add(Object value) {
            values.add(value);
        }

        /**
         * What was reported.
         *
         * @return A copy of the values.
         */
        List<Object> values() {
            // Scripts can report null, which List.copyOf doesn't allow
            return new ArrayList<>(values);
        }
    }

    /** The plugin that owns the scripts and UI. */
    private static final String PLUGIN = "Script-Test-Plugin";

    /** Who provides the test globals. */
    private static final String PROVIDER = "script-ui-test";

    /** How long to wait for a script. */
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    /** The specs scripts can open, by path. */
    private static final Map<String, String> SPECS =
            Map.of(
                    "dialogue",
                    """
                    surface: { id: dialogue, anchors: top-left, width: 400, height: 300 }
                    content:
                      type: column
                      id: root
                      children:
                        - { type: label, id: line, text: "{line}" }
                        - { type: button, id: accept, text: "Yes", onClick: "resume(pick, 1)" }
                        - { type: button, id: decline, text: "No", onClick: "resume(pick, 2)" }
                        - { type: text-input, id: name, onSubmit: "resume(name)" }
                    """,
                    "rows",
                    """
                    surface: { id: rows, anchors: top-left, width: 400, height: 300 }
                    templates:
                      row: { node: { type: button, id: row, text: "{r}", onClick: "resume(row, {r})" } }
                    content:
                      type: column
                      id: root
                      repeat: { list: rows, as: r, template: row, key: "{r}" }
                    """);

    private Context context;
    private UiManager manager;
    private GraphicsContext owner;
    private Recorder recorder;

    @TempDir Path scripts;

    @BeforeEach
    void setUp() {
        context = ui.context();
        manager = ui.manager();
        owner = ui.owner();
        recorder = new Recorder();
        ScriptUi scriptUi =
                new ScriptUi(owner, () -> manager, ScriptUiTest::spec, () -> null, scripts);
        ScriptManager.registerGlobal("ui", PROVIDER, plugin -> scriptUi);
        ScriptManager.registerGlobal("out", PROVIDER, plugin -> recorder);
    }

    @AfterEach
    void tearDown() {
        ScriptManager.terminateAllOwnedBy(PLUGIN);
        ScriptManager.terminateAllOwnedBy(PROVIDER);
        IkGui.destroyContext();
    }

    /**
     * The script runner is one thread for the whole JVM, started by the first script. Stop it after
     * this class, so it doesn't keep running through other test classes; a later start makes a new
     * one.
     */
    @AfterAll
    static void afterAll() {
        ScriptManager.shutdown();
    }

    private static UiSpec spec(String path) {
        String yaml = SPECS.get(path);
        if (yaml == null) {
            throw new SpecException("no spec " + path);
        }
        return SpecLoader.load(
                new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)), path);
    }

    /** Draw frames on this thread until the condition holds. */
    private void framesUntil(Callable<Boolean> condition) {
        Awaitility.await()
                .atMost(TIMEOUT)
                .pollInSameThread()
                .pollInterval(Duration.ofMillis(5))
                .until(
                        () -> {
                            ui.frame();
                            return condition.call();
                        });
    }

    private void submit(Node<?> input, String text) {
        ui.click(input);
        context.io.addInputCharacters(text);
        ui.frame();
        context.io.addKeyEvent(Key.ENTER, true);
        ui.frame();
        context.io.addKeyEvent(Key.ENTER, false);
        ui.frame();
    }

    /** Find a node of a shown surface by its ID path from the root. */
    private Node<?> find(String surfaceId, String path) {
        Surface surface = manager.get(surfaceId);
        if (surface == null) {
            return null;
        }
        Node<?> node = surface.getContent();
        for (String id : path.split("/")) {
            if (!(node instanceof Container<?> container)) {
                return null;
            }
            node = container.find(id);
            if (node == null) {
                return null;
            }
        }
        return node;
    }

    private String labelText(String surfaceId, String path) {
        return find(surfaceId, path) instanceof Label label ? label.getText() : null;
    }

    private ScriptRuntime start(String program) {
        return ScriptManager.start(ScriptLaunch.source(program).owner(PLUGIN)).orElseThrow();
    }

    @Test
    void scriptOpensASpecAndAwaitsTheChoice() {
        ScriptRuntime runtime =
                start(
                        """
                        Object d = ui.open("dialogue");
                        d.set("line", "Did you bring the crystal?");
                        int choice = await("pick");
                        out.add(choice);
                        d.close();
                        """);

        framesUntil(() -> "Did you bring the crystal?".equals(labelText("dialogue", "line")));
        assertEquals("pick", runtime.getAwaitTag());

        ui.click(find("dialogue", "decline"));
        framesUntil(() -> !recorder.values().isEmpty());
        assertEquals(List.of(2), recorder.values());

        framesUntil(() -> manager.surfaceCount() == 0);
        assertEquals(0, manager.specCount());
    }

    @Test
    void submittedTextResumesTheScript() {
        start(
                """
                Object d = ui.open("dialogue");
                string name = await("name");
                out.add("Hello, " + name);
                d.close();
                """);
        framesUntil(() -> find("dialogue", "name") != null);

        submit(find("dialogue", "name"), "Ikala");
        framesUntil(() -> !recorder.values().isEmpty());
        assertEquals(List.of("Hello, Ikala"), recorder.values());
    }

    @Test
    void repeatItemsResumeWithTheirItem() {
        start(
                """
                Object d = ui.open("rows");
                d.setList("rows", List.of("north", "south"));
                out.add(await("row"));
                """);
        framesUntil(() -> find("rows", "row#south") != null);

        ui.click(find("rows", "row#south"));
        framesUntil(() -> !recorder.values().isEmpty());
        assertEquals(List.of("south"), recorder.values());
    }

    @Test
    void scriptsDriveTheUiThroughTest() {
        start(
                """
                Object d = ui.open("dialogue");
                d.set("line", "Did you bring the crystal?");
                Object t = ui.test();
                await(t.assertText("dialogue//line", "Did you bring the crystal?"));
                await(t.click("dialogue//accept"));
                out.add(await("pick"));
                await(t.type("dialogue//name", "Ikala", true));
                out.add(await("name"));
                out.add(await(t.exists("dialogue//decline")));
                out.add(await(t.exists("dialogue//nothing")));
                d.close();
                await(t.waitForGone("dialogue"));
                out.add("done");
                """);
        framesUntil(() -> recorder.values().contains("done"));
        assertEquals(List.of(1, "Ikala", true, false, "done"), recorder.values());
    }

    @Test
    void scriptsDriveTheMouseAndImmediateItems() {
        start(
                """
                Object t = ui.test();
                await(t.mouseClick(900, 500, "right"));
                await(t.mouseDrag(900, 500, 950.5, 520));
                await(t.mouseWheel(950, 520, 1));
                out.add(await(t.itemExists("*", "Nothing")));
                out.add("done");
                """);
        framesUntil(() -> recorder.values().contains("done"));
        assertEquals(List.of(false, "done"), recorder.values());
        assertEquals(950, IkGui.getMousePos().x, 0.01f);
        assertEquals(520, IkGui.getMousePos().y, 0.01f);
    }

    @Test
    void aFailedCheckStopsTheScript() {
        ScriptRuntime runtime =
                start(
                        """
                        Object d = ui.open("dialogue");
                        d.set("line", "Hello");
                        await(ui.test().assertText("dialogue//line", "Goodbye"));
                        out.add("not reached");
                        """);
        framesUntil(
                () ->
                        !ScriptManager.getRunningScripts().contains(runtime)
                                && !ScriptManager.getYieldedScripts().containsKey(runtime));
        ui.frames(3);
        assertTrue(recorder.values().isEmpty(), recorder.values().toString());
    }

    @Test
    void handlesAreDeadAfterClosing() {
        start(
                """
                Object d = ui.open("dialogue");
                d.close();
                out.add(d.isOpen());
                d.set("line", "ignored");
                out.add(d.get("line"));
                d.setVisible(true);
                out.add("done");
                """);
        framesUntil(() -> recorder.values().size() == 3);
        List<Object> expected = new ArrayList<>();
        expected.add(false);
        expected.add(null);
        expected.add("done");
        assertEquals(expected, recorder.values());
        framesUntil(() -> manager.surfaceCount() == 0);
    }

    @Test
    void specsStartScriptsAtALabel() throws IOException {
        Files.writeString(
                scripts.resolve("greet.iks"),
                """
                out.add("skipped");
                second:
                out.add("got " + event.value());
                """);
        UiSpec spec =
                SpecLoader.load(
                        new ByteArrayInputStream(
                                        """
                                surface: { id: greet, anchors: top-left, width: 400, height: 300 }
                                content:
                                  type: column
                                  id: root
                                  children:
                                    - { type: text-input, id: name, onSubmit: "script(greet.iks#second)" }
                                """
                                        .getBytes(StandardCharsets.UTF_8)),
                        "greet");
        SpecInstance.open(manager, owner, spec, new SpecBindings().scriptFolder(scripts));
        ui.frames(2);

        submit(find("greet", "name"), "Mira");
        framesUntil(() -> !recorder.values().isEmpty());
        assertEquals(List.of("got Mira"), recorder.values());
    }

    @Test
    void resumeNeedsASpecOpenedByAScript() {
        String message =
                assertThrows(
                                SpecException.class,
                                () ->
                                        SpecInstance.open(
                                                manager,
                                                owner,
                                                spec("dialogue"),
                                                new SpecBindings()
                                                        .value("line", Observable.of(""))))
                        .getMessage();
        assertTrue(message.contains("needs a spec opened by a script"), message);
        assertEquals(0, manager.specCount());
    }

    @Test
    void scriptActionsNeedTheFile() {
        UiSpec spec =
                SpecLoader.load(
                        new ByteArrayInputStream(
                                        """
                                surface: { id: missing }
                                content: { type: button, id: go, text: Go, onClick: "script(../escape.iks)" }
                                """
                                        .getBytes(StandardCharsets.UTF_8)),
                        "missing");
        String message =
                assertThrows(
                                SpecException.class,
                                () ->
                                        SpecInstance.open(
                                                manager,
                                                owner,
                                                spec,
                                                new SpecBindings().scriptFolder(scripts)))
                        .getMessage();
        assertTrue(message.contains("no script '../escape.iks'"), message);
    }

    @Test
    void actionsWrittenWrongAreReported() {
        UiSpec spec =
                SpecLoader.load(
                        new ByteArrayInputStream(
                                        """
                                surface: { id: wrong }
                                content: { type: button, id: go, text: Go, onClick: "resume( )" }
                                """
                                        .getBytes(StandardCharsets.UTF_8)),
                        "wrong");
        String message =
                assertThrows(
                                SpecException.class,
                                () -> SpecInstance.open(manager, owner, spec, new SpecBindings()))
                        .getMessage();
        assertTrue(message.contains("content.onClick: resume(...) needs a tag"), message);
    }

    /**
     * Run a script of the stand-in plugin that holds one of its objects, shows it in a spec, and
     * has another queued for an await, then unload the plugin. In a method of its own so no local
     * keeps the plugin's classes alive afterwards.
     *
     * @return A watch on the plugin's class loader.
     */
    private PluginUnloadCheck.Watch runPluginScriptAndUnload() throws Exception {
        PluginUnloadCheck.PluginLoader loader =
                new PluginUnloadCheck.PluginLoader(getClass().getClassLoader());
        Class<?> valueClass =
                loader.loadClass(PluginUnloadCheck.PLUGIN_PACKAGE + "PluginSide$Value");
        assertNotEquals(getClass().getClassLoader(), valueClass.getClassLoader());
        Object value = valueClass.getConstructor(String.class).newInstance("plugin value");

        ScriptRuntime runtime =
                ScriptManager.start(
                                ScriptLaunch.source(
                                                """
                                                Object d = ui.open("dialogue");
                                                d.set("line", thing);
                                                out.add("opened");
                                                int c = await("pick");
                                                """)
                                        .owner(PLUGIN)
                                        .global("thing", value))
                        .orElseThrow();
        framesUntil(
                () ->
                        recorder.values().contains("opened")
                                && "Value[name=plugin value]"
                                        .equals(labelText("dialogue", "line")));
        // Queued for an await the script never reaches
        ScriptManager.resume(runtime, "later", value);

        ScriptManager.terminateAllOwnedBy(PLUGIN);
        manager.removeAllOwnedBy(owner);
        ui.frames(3);

        assertTrue(runtime.hasTerminated());
        assertTrue(runtime.getSymbolTable().isEmpty());
        assertEquals(0, manager.surfaceCount());
        assertEquals(0, manager.specCount());
        return PluginUnloadCheck.Watch.of(loader);
    }

    @Test
    @Tag(PluginUnloadCheck.LEAK_TAG)
    void unloadingReleasesThePluginsScriptsAndUi() throws Exception {
        PluginUnloadCheck.Watch loader = runPluginScriptAndUnload();
        assertNotNull(manager);
        assertFalse(
                ScriptManager.getYieldedScripts().keySet().stream()
                        .anyMatch(script -> PLUGIN.equals(script.getOwner())));

        // The runner thread must not run out of memory if the check fills the heap
        ScriptManager.shutdown();
        PluginUnloadCheck.assertCollected(
                loader, "Something still holds the unloaded plugin's classes");
    }
}
