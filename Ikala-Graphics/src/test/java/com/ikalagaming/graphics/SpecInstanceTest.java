package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.Context;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.flags.ConfigFlags;
import com.ikalagaming.graphics.ui.Button;
import com.ikalagaming.graphics.ui.Column;
import com.ikalagaming.graphics.ui.Dropdown;
import com.ikalagaming.graphics.ui.Label;
import com.ikalagaming.graphics.ui.Length;
import com.ikalagaming.graphics.ui.Node;
import com.ikalagaming.graphics.ui.UiManager;
import com.ikalagaming.graphics.ui.spec.Observable;
import com.ikalagaming.graphics.ui.spec.ObservableList;
import com.ikalagaming.graphics.ui.spec.SpecBindings;
import com.ikalagaming.graphics.ui.spec.SpecEvent;
import com.ikalagaming.graphics.ui.spec.SpecException;
import com.ikalagaming.graphics.ui.spec.SpecInstance;
import com.ikalagaming.graphics.ui.spec.SpecLoader;
import com.ikalagaming.graphics.ui.spec.UiSpec;
import com.ikalagaming.graphics.ui.style.StyleKey;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.ListResourceBundle;
import java.util.stream.Stream;

/** UI specs opened on a headless IkGui context. */
class SpecInstanceTest {

    /** A headless IkGui context and UI manager for each test. */
    @RegisterExtension final HeadlessUi ui = HeadlessUi.create();

    /** A list item, read through reflection by bindings. */
    public record Item(String name, int count) {}

    private Context context;
    private UiManager manager;
    private GraphicsContext owner;

    @BeforeEach
    void setUp() {
        context = ui.context();
        manager = ui.manager();
        owner = ui.owner();
    }

    private static UiSpec spec(String content) {
        return spec("surface: { id: test, anchors: top-left, width: 400, height: 300 }\n", content);
    }

    private static UiSpec spec(String header, String content) {
        String yaml = header + content;
        return SpecLoader.load(
                new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)), "test");
    }

    private SpecInstance open(UiSpec spec, SpecBindings bindings) {
        SpecInstance instance = SpecInstance.open(manager, owner, spec, bindings);
        ui.frames(2);
        return instance;
    }

    @Test
    void openingBuildsTheTree() {
        SpecInstance instance =
                open(
                        spec(
                                """
                                content:
                                  type: column
                                  id: root
                                  children:
                                    - type: row
                                      id: buttons
                                      children:
                                        - { type: button, id: start, text: Start }
                                """),
                        new SpecBindings());

        assertEquals(1, manager.surfaceCount());
        assertEquals(1, manager.specCount());
        Button start = assertInstanceOf(Button.class, instance.find("buttons/start"));
        assertEquals("Start", start.getText());
        assertInstanceOf(Column.class, instance.find(""));
        assertNull(instance.find("buttons/missing"));
    }

    /**
     * Content with one name or property that doesn't resolve each, and what the message says.
     *
     * @return The content and the message part.
     */
    static Stream<Arguments> unresolved() {
        return Stream.of(
                Arguments.of(
                        "content: { type: button, id: go, text: Go, onClick: start }\n",
                        "content.onClick: no handler 'start'"),
                Arguments.of(
                        "content: { type: label, id: l, text: \"{nope}\" }\n",
                        "no observable 'nope'"),
                Arguments.of(
                        "content: { type: label, id: l, colour: red }\n",
                        "content.colour: unknown property for a label node"),
                Arguments.of("content: { type: widget, id: w }\n", "unknown node type 'widget'"),
                Arguments.of(
                        "content: { type: label, id: l, children: [ { type: label, id: c } ] }\n",
                        "a label can't have children"));
    }

    /**
     * Names and properties that don't resolve fail before anything shows.
     *
     * @param content The spec's content.
     * @param expected What the message says.
     */
    @ParameterizedTest
    @MethodSource("unresolved")
    void missingNamesFailBeforeAnythingShows(String content, String expected) {
        UiSpec spec = spec(content);

        String message =
                assertThrows(SpecException.class, () -> open(spec, new SpecBindings()))
                        .getMessage();
        assertTrue(message.contains(expected), message);
        assertEquals(0, manager.surfaceCount());
    }

    @Test
    void handlersRunWithTheirEvent() {
        List<SpecEvent> events = new ArrayList<>();
        SpecInstance instance =
                open(
                        spec(
                                "content: { type: button, id: go, text: Go, onClick: start, width:"
                                        + " 100 }\n"),
                        new SpecBindings().handler("start", events::add));

        ui.click(instance.find(""));

        assertEquals(1, events.size());
        assertSame(instance.find(""), events.getFirst().node());
    }

    @Test
    void submittedTextReachesTheHandler() {
        List<String> submitted = new ArrayList<>();
        SpecInstance instance =
                open(
                        spec(
                                """
                                content:
                                  type: column
                                  id: root
                                  children:
                                    - { type: text-input, id: name, onSubmit: named }
                                """),
                        new SpecBindings().handler("named", event -> submitted.add(event.value())));

        ui.click(instance.find("name"));
        context.io.addInputCharacters("Ikala");
        ui.frame();
        context.io.addKeyEvent(Key.ENTER, true);
        ui.frame();
        context.io.addKeyEvent(Key.ENTER, false);
        ui.frames(2);

        assertEquals(List.of("Ikala"), submitted);
    }

    @Test
    void dropdownChoiceReachesTheHandler() {
        List<String> chosen = new ArrayList<>();
        Observable<List<String>> options = Observable.of(List.of("Red", "Green", "Blue"));
        Observable<Integer> selected = Observable.of(0);
        SpecInstance instance =
                open(
                        spec(
                                """
content:
  type: column
  id: root
  children:
    - { type: dropdown, id: color, options: "{options}", selected: "{selected}", onChange: picked }
"""),
                        new SpecBindings()
                                .value("options", options)
                                .value("selected", selected)
                                .handler("picked", event -> chosen.add(event.value())));
        Dropdown dropdown = (Dropdown) instance.find("color");
        assertEquals("Red", dropdown.getText());

        // Open it, then move down one and choose with Enter
        context.io.configFlags |= ConfigFlags.NAV_ENABLE_KEYBOARD;
        ui.click(dropdown);
        context.io.addKeyEvent(Key.ARROW_DOWN, true);
        ui.frame();
        context.io.addKeyEvent(Key.ARROW_DOWN, false);
        ui.frame();
        context.io.addKeyEvent(Key.ENTER, true);
        ui.frame();
        context.io.addKeyEvent(Key.ENTER, false);
        ui.frames(2);

        assertEquals(List.of("1"), chosen);
        assertEquals("Green", dropdown.getText());

        selected.set(2);
        ui.frame();
        assertEquals("Blue", dropdown.getText());

        options.set(List.of("Only"));
        ui.frame();
        assertEquals(-1, dropdown.getSelected(), "An index past the new options is cleared");
    }

    @Test
    void dropdownTakesWrittenOptions() {
        SpecInstance instance =
                open(
                        spec(
                                "content: { type: dropdown, id: size, options: [Small, Large],"
                                        + " selected: 1 }\n"),
                        new SpecBindings());
        Dropdown dropdown = (Dropdown) instance.find("");
        assertEquals(List.of("Small", "Large"), dropdown.getOptions());
        assertEquals("Large", dropdown.getText());
    }

    @Test
    void observablesUpdateFromAnyThread() throws InterruptedException {
        Observable<Integer> count = Observable.of(1);
        Observable<Boolean> shown = Observable.of(true);
        SpecInstance instance =
                open(
                        spec(
                                """
content:
  type: column
  id: root
  children:
    - { type: label, id: count, text: "Count: {count}", visible: "{shown}" }
"""),
                        new SpecBindings().value("count", count).value("shown", shown));
        Label label = (Label) instance.find("count");
        assertEquals("Count: 1", label.getText());

        Thread other =
                new Thread(
                        () -> {
                            count.set(5);
                            shown.set(false);
                        });
        other.start();
        other.join();
        assertEquals("Count: 1", label.getText(), "Applied on the render thread, next frame");
        ui.frame();

        assertEquals("Count: 5", label.getText());
        assertFalse(label.isVisible());
    }

    @Test
    void repeatsKeepNodesForUnchangedItems() {
        ObservableList<Item> items =
                new ObservableList<>(List.of(new Item("a", 1), new Item("b", 2)));
        List<Object> clicked = new ArrayList<>();
        SpecInstance instance =
                open(
                        spec(
                                """
templates:
  row:
    node: { type: button, id: row, text: "{item.name} x{item.count}", onClick: pick, width: 100 }
content:
  type: column
  id: root
  repeat: { list: items, as: item, template: row, key: "{item.name}" }
"""),
                        new SpecBindings()
                                .list("items", items)
                                .handler("pick", event -> clicked.add(event.item())));

        Button a = (Button) instance.find("row#a");
        assertEquals("a x1", a.getText());

        items.set(List.of(new Item("c", 3), new Item("a", 1)));
        ui.frame();

        assertSame(a, instance.find("row#a"), "Unchanged items keep their node");
        assertNull(instance.find("row#b"));
        Column root = (Column) instance.find("");
        assertEquals("row#c", root.getChildren().getFirst().getId(), "In list order");

        ui.frames(2);
        ui.click(instance.find("row#c"));
        assertEquals(List.of(new Item("c", 3)), clicked);
    }

    @Test
    void repeatsInsideRepeatsStopListeningWithTheirItem() {
        ObservableList<Item> outer = new ObservableList<>(List.of(new Item("a", 1)));
        ObservableList<Item> inner = new ObservableList<>(List.of(new Item("x", 1)));
        Observable<String> text = Observable.of("one");
        SpecInstance instance =
                open(
                        spec(
                                """
templates:
  cell:
    node: { type: label, id: cell, text: "{text}" }
  row:
    node:
      type: row
      id: row
      repeat: { list: inner, as: cell, template: cell }
content:
  type: column
  id: root
  repeat: { list: outer, as: item, template: row, key: "{item.name}" }
"""),
                        new SpecBindings()
                                .list("outer", outer)
                                .list("inner", inner)
                                .value("text", text));
        for (int i = 2; i < 6; ++i) {
            outer.set(List.of(new Item("a", i)));
            ui.frame();
        }
        assertEquals(1, inner.listenerCount());
        assertEquals(1, text.listenerCount());

        // The inner list changes in the frame its row goes
        inner.set(List.of(new Item("x", 1), new Item("y", 2)));
        outer.set(List.of());
        inner.set(List.of(new Item("z", 3)));
        ui.frame();
        assertEquals(0, inner.listenerCount());
        assertEquals(0, text.listenerCount());

        instance.close();
        ui.frame();
        assertEquals(0, outer.listenerCount());
    }

    @Test
    void textCanBeLocalized() {
        ListResourceBundle bundle =
                new ListResourceBundle() {
                    @Override
                    protected Object[][] getContents() {
                        return new Object[][] {{"GREETING", "Hello, {name}"}};
                    }
                };
        SpecInstance instance =
                open(
                        spec(
                                """
                                content:
                                  type: column
                                  id: root
                                  children:
                                    - { type: label, id: hi, text: "@GREETING" }
                                    - { type: label, id: at, text: "@@home" }
                                """),
                        new SpecBindings().bundle(bundle).value("name", Observable.of("Ches")));

        assertEquals("Hello, Ches", instance.find("hi").getText());
        assertEquals("@home", instance.find("at").getText());
    }

    @Test
    void spacingTokensBecomeInlineStyle() {
        SpecInstance instance =
                open(
                        spec(
                                """
content:
  type: column
  id: root
  gap: $spacing.medium
  padding: 4
  children: [ { type: label, id: a, text: A }, { type: label, id: b, text: B } ]
"""),
                        new SpecBindings());

        Node<?> root = instance.find("");
        assertEquals(Length.u(8), root.getStyle().length(StyleKey.GAP), "From the default theme");
        float gap =
                instance.find("b").getRect().getTop() - instance.find("a").getRect().getBottom();
        assertEquals(8, gap, 1e-3);
        assertEquals(root.getRect().getLeft() + 4, instance.find("a").getRect().getLeft(), 1e-3);
    }

    @Test
    void closingDetachesListenersAndRemovesTheSurface() {
        Observable<String> text = Observable.of("one");
        ObservableList<String> list = new ObservableList<>(List.of("x"));
        SpecInstance instance =
                open(
                        spec(
                                """
                                templates:
                                  entry: { node: { type: label, id: e, text: "{s}" } }
                                content:
                                  type: column
                                  id: root
                                  children: [ { type: label, id: t, text: "{text}" } ]
                                  repeat: { list: items, as: s, template: entry }
                                """),
                        new SpecBindings().value("text", text).list("items", list));
        Label label = (Label) instance.find("t");
        assertEquals(1, text.listenerCount());
        assertEquals(1, list.listenerCount());

        instance.close();
        ui.frame();
        text.set("two");
        ui.frame();

        assertTrue(instance.isClosed());
        assertEquals(0, text.listenerCount());
        assertEquals(0, list.listenerCount());
        assertEquals("one", label.getText());
        assertEquals(0, manager.surfaceCount());
        assertEquals(0, manager.specCount());
    }

    @Test
    void unloadingClosesSpecsAndNodeTypes() {
        GraphicsContext library = new GraphicsContext("Library-Plugin", null);
        manager.getNodeTypes()
                .register(
                        library, "library.banner", (id, p) -> new Label(id, p.string("text", "")));
        Observable<String> text = Observable.of("mine");
        SpecInstance mine =
                open(
                        spec("content: { type: label, id: l, text: \"{text}\" }\n"),
                        new SpecBindings().value("text", text));
        GraphicsContext user = new GraphicsContext("User-Plugin", null);
        SpecInstance usesBanner =
                SpecInstance.open(
                        manager,
                        user,
                        spec(
                                "surface: { id: other }\n",
                                "content: { type: library.banner, id: b, text: Hi }\n"),
                        new SpecBindings());
        ui.frames(2);
        assertEquals(2, manager.specCount());

        manager.removeAllOwnedBy(library);
        ui.frame();

        assertTrue(usesBanner.isClosed(), "Built from the unloaded plugin's node type");
        assertFalse(mine.isClosed());
        assertFalse(manager.getNodeTypes().names().contains("library.banner"));

        manager.removeAllOwnedBy(owner);
        ui.frame();
        assertTrue(mine.isClosed());
        assertEquals(0, text.listenerCount());
        assertEquals(0, manager.specCount());
        assertEquals(0, manager.surfaceCount());
    }

    @Test
    void changingBindingsAfterOpeningDoesNothing() {
        List<String> heard = new ArrayList<>();
        SpecBindings bindings = new SpecBindings().handler("go", () -> heard.add("original"));
        SpecInstance instance =
                open(
                        spec(
                                "content: { type: button, id: go, text: Go, onClick: go, width: 100"
                                        + " }\n"),
                        bindings);

        bindings.handler("go", () -> heard.add("replaced"));
        ui.click(instance.find(""));

        assertEquals(List.of("original"), heard, "The spec keeps what it was opened with");
    }

    @Test
    void closingFromAnotherThreadTearsDownOnTheRenderThread() throws InterruptedException {
        Observable<String> text = Observable.of("one");
        SpecInstance instance =
                open(
                        spec("content: { type: label, id: l, text: \"{text}\" }\n"),
                        new SpecBindings().value("text", text));

        Label label = (Label) instance.find("");
        Thread other = new Thread(instance::close);
        other.start();
        other.join();
        assertTrue(instance.isClosed(), "Closed straight away");
        text.set("two");
        ui.frame();

        assertEquals("one", label.getText(), "The queued update was skipped");
        assertEquals(0, text.listenerCount(), "Torn down on the next frame");
        assertEquals(0, manager.surfaceCount());
    }

    @Test
    void replacingTheSurfaceClosesTheSpec() {
        SpecInstance instance =
                open(spec("content: { type: label, id: l, text: Hi }\n"), new SpecBindings());

        manager.add(owner, new com.ikalagaming.graphics.ui.Surface("test"));

        assertTrue(instance.isClosed());
        assertEquals(0, manager.specCount());
        assertNotNull(manager.get("test"));
    }
}
