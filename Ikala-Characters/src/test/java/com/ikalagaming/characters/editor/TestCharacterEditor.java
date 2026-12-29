package com.ikalagaming.characters.editor;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.view.ShownCharacter;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ExecutorService;

/**
 * Tests for what the {@link CharacterEditor} lets go of as it closes and reads its files again,
 * with graphics that draw nothing.
 */
class TestCharacterEditor {

    /** The editor's field for the character on the stage, in each of its tabs. */
    private static final String READ_FOR = "readFor";

    /** What draws nothing. */
    private final GraphicsContext graphics = mock(GraphicsContext.class, RETURNS_DEEP_STUBS);

    /** The editor. */
    private CharacterEditor editor;

    /** The editor's own pool, which the tests replace. */
    private ExecutorService pool;

    /** Builds waiting to run. */
    private final Queue<Runnable> builds = new ArrayDeque<>();

    /**
     * Find a private field.
     *
     * @param on The object it is in.
     * @param name The field.
     * @return The field.
     * @throws ReflectiveOperationException If there is none.
     */
    private static Field field(Object on, String name) throws ReflectiveOperationException {
        final Field field = on.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    /**
     * Make an editor that is open, with its builds waiting to be run.
     *
     * @throws ReflectiveOperationException If the editor's fields changed.
     */
    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        final CharacterRegistry registry = mock(CharacterRegistry.class);
        editor = new CharacterEditor(graphics, "test", () -> registry, () -> null);
        final ExecutorService waiting = mock(ExecutorService.class);
        doAnswer(call -> builds.add(call.getArgument(0)) ? null : null)
                .when(waiting)
                .execute(any());
        pool = (ExecutorService) field(editor, "builds").get(editor);
        field(editor, "builds").set(editor, waiting);
        field(editor, "back").set(editor, (Runnable) () -> {});
    }

    /** Stop the editor's own threads. */
    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    /**
     * Whether any of the editor's tabs still has the character that was on the stage.
     *
     * @param shown The character.
     * @return Which fields have it.
     * @throws ReflectiveOperationException If the editor's fields changed.
     */
    private List<String> holding(ShownCharacter shown) throws ReflectiveOperationException {
        final List<String> holding = new ArrayList<>();
        for (String tab : List.of("aligner", "wingPoser", "sync")) {
            final Object part = field(editor, tab).get(editor);
            for (Field field : part.getClass().getDeclaredFields()) {
                field.setAccessible(true);
                if (field.get(part) == shown) {
                    holding.add(tab + "." + field.getName());
                }
            }
        }
        return holding;
    }

    /**
     * Put a character on the stage of every tab.
     *
     * @return The character.
     * @throws ReflectiveOperationException If the editor's fields changed.
     */
    private ShownCharacter show() throws ReflectiveOperationException {
        final ShownCharacter shown = mock(ShownCharacter.class);
        final Object aligner = field(editor, "aligner").get(editor);
        field(aligner, READ_FOR).set(aligner, shown);
        final Object poser = field(editor, "wingPoser").get(editor);
        field(poser, READ_FOR).set(poser, shown);
        final Object sync = field(editor, "sync").get(editor);
        field(sync, "swingingOn").set(sync, shown);
        Assertions.assertEquals(3, holding(shown).size());
        return shown;
    }

    /**
     * The tabs let go of the character as the editor closes, rather than keeping its meshes and
     * images in memory until the editor is opened again.
     *
     * @throws ReflectiveOperationException If the editor's fields changed.
     */
    @Test
    void testClosingLetsGoOfTheCharacter() throws ReflectiveOperationException {
        final ShownCharacter shown = show();
        final Object effects = mock(field(editor, "fxEffects").getType());
        field(editor, "fxEffects").set(editor, effects);
        try (MockedStatic<GraphicsManager> manager =
                mockStatic(GraphicsManager.class, RETURNS_DEEP_STUBS)) {
            editor.close();
        }
        Assertions.assertEquals(List.of(), holding(shown));
    }

    /**
     * So they do when the plugin is unloaded with the editor open.
     *
     * @throws ReflectiveOperationException If the editor's fields changed.
     */
    @Test
    void testAbandoningLetsGoOfTheCharacter() throws ReflectiveOperationException {
        final ShownCharacter shown = show();
        editor.abandon();
        Assertions.assertEquals(List.of(), holding(shown));
    }

    /**
     * A build that was started before the files are read again puts the old ones it reads with the
     * old ones, not with those the next build takes for new.
     *
     * @throws ReflectiveOperationException If the editor's fields or methods changed.
     */
    @Test
    void testAnOldBuildKeepsToTheOldFiles() throws ReflectiveOperationException {
        final Object before = field(editor, "readFiles").get(editor);
        final Design design = mock(Design.class);
        when(design.id()).thenReturn(new Id("test", "one"));
        final Method showDesign =
                CharacterEditor.class.getDeclaredMethod("showDesign", Design.class, boolean.class);
        showDesign.setAccessible(true);
        final Method contentChanged = CharacterEditor.class.getDeclaredMethod("contentChanged");
        contentChanged.setAccessible(true);
        showDesign.invoke(editor, design, false);
        Assertions.assertEquals(1, builds.size());

        contentChanged.invoke(editor);
        final Object after = field(editor, "readFiles").get(editor);
        Assertions.assertNotSame(before, after);

        final List<Object> given = new ArrayList<>();
        try (MockedStatic<PreparedDesign> prepared = mockStatic(PreparedDesign.class)) {
            prepared.when(() -> PreparedDesign.build(any(), any(), any()))
                    .thenAnswer(
                            call -> {
                                given.add(call.getArgument(2));
                                throw new IllegalStateException("made to fail");
                            });
            builds.remove().run();
        }
        Assertions.assertEquals(1, given.size());
        Assertions.assertSame(before, given.getFirst());
    }
}
