package com.ikalagaming.graphics.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.enums.Key;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Tests for key bindings and the {@link Controls} registry. */
class ControlsTest {

    private static final String OWNER = "Test#1";
    private static final InputAction JUMP =
            new InputAction("test:jump", "Movement", "Jump", KeyBinding.of(Key.SPACE));
    private static final InputAction DEBUG =
            new InputAction("test:debug", "Interface", "Debug", KeyBinding.of(Key.F3));
    private static final InputAction CHUNKS =
            new InputAction(
                    "test:chunks", "Interface", "Chunk borders", KeyBinding.parse("ctrl+f3"));

    /**
     * Keys held.
     *
     * @param keys The keys.
     * @return A state with those held.
     */
    private static KeyState holding(Key... keys) {
        final Set<Key> held =
                keys.length == 0 ? EnumSet.noneOf(Key.class) : EnumSet.of(keys[0], keys);
        return held::contains;
    }

    /**
     * Bindings read back from the text they write.
     *
     * @param text The text.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "w",
                "f3",
                "mouse_right",
                "ctrl+shift+f3",
                "alt+left_ctrl",
                "none",
                "wheel_up",
                "ctrl+wheel_down"
            })
    void testParseRoundTrips(String text) {
        assertEquals(text, KeyBinding.parse(text).toString());
    }

    /** Bindings read in any case and spacing, and show readable names. */
    @Test
    void testParse() {
        assertEquals(new KeyBinding(Key.F3, true, false, false), KeyBinding.parse(" Ctrl + F3 "));
        assertEquals(
                "Ctrl+Shift+Page Down", KeyBinding.parse("ctrl+shift+page_down").displayName());
        assertEquals("Ctrl+Wheel Down", KeyBinding.parse("ctrl+wheel_down").displayName());
        assertEquals(KeyBinding.wheel(1, false, false, false), KeyBinding.parse("Wheel_Up"));
    }

    /**
     * Junk is refused: a modifier twice, an unknown modifier or key, a modifier as the key, and a
     * gamepad button.
     *
     * @param text The text.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "ctrl+ctrl+a",
                "hyper+a",
                "nokey",
                "mod_ctrl",
                "gamepad_start",
                "mouse_wheel_y"
            })
    void testParseRefusesJunk(String text) {
        assertThrows(IllegalArgumentException.class, () -> KeyBinding.parse(text));
    }

    /** Actions are held, pressed once and released once. */
    @Test
    void testHeldAndPressed() {
        final Controls controls = new Controls();
        controls.register(OWNER, JUMP);
        controls.update(holding(Key.SPACE));
        assertTrue(controls.isDown(JUMP.id()));
        assertTrue(controls.wasPressed(JUMP.id()));
        controls.update(holding(Key.SPACE));
        assertTrue(controls.isDown(JUMP.id()));
        assertFalse(controls.wasPressed(JUMP.id()));
        controls.update(holding());
        assertFalse(controls.isDown(JUMP.id()));
        assertTrue(controls.wasReleased(JUMP.id()));
        assertFalse(controls.isDown("test:unknown"));
    }

    /**
     * Each update the wheel turns in is a press, of the binding for its direction; Ctrl with the
     * wheel outranks the bare wheel, as with keys.
     */
    @Test
    void testWheel() {
        final InputAction next =
                new InputAction("test:next", "Hotbar", "Next", KeyBinding.parse("wheel_down"));
        final InputAction previous =
                new InputAction(
                        "test:previous", "Hotbar", "Previous", KeyBinding.parse("wheel_up"));
        final InputAction nextBar =
                new InputAction(
                        "test:next_bar", "Hotbar", "Next bar", KeyBinding.parse("ctrl+wheel_down"));
        final Controls controls = new Controls();
        controls.register(OWNER, next);
        controls.register(OWNER, previous);
        controls.register(OWNER, nextBar);
        controls.update(turning(-1));
        assertTrue(controls.wasPressed(next.id()));
        assertFalse(controls.wasPressed(previous.id()));
        // A notch in the next update too is another press, not a hold
        controls.update(turning(-1));
        assertTrue(controls.wasPressed(next.id()));
        controls.update(turning(0));
        assertFalse(controls.wasPressed(next.id()));
        controls.update(turning(1));
        assertTrue(controls.wasPressed(previous.id()));
        controls.update(turning(-1, Key.MOD_CTRL));
        assertTrue(controls.wasPressed(nextBar.id()));
        assertFalse(controls.wasPressed(next.id()));
    }

    /**
     * The wheel turning one way, with some keys held.
     *
     * @param direction 1 up, -1 down, 0 still.
     * @param keys The keys.
     * @return The state.
     */
    private static KeyState turning(int direction, Key... keys) {
        final KeyState held = holding(keys);
        return new KeyState() {
            @Override
            public boolean isDown(Key key) {
                return held.isDown(key);
            }

            @Override
            public int wheel() {
                return direction;
            }
        };
    }

    /** A binding with no modifiers ignores held modifiers; with more modifiers, a binding wins. */
    @Test
    void testModifiers() {
        final Controls controls = new Controls();
        controls.register(OWNER, JUMP);
        controls.register(OWNER, DEBUG);
        controls.register(OWNER, CHUNKS);
        controls.update(holding(Key.SPACE, Key.MOD_CTRL));
        assertTrue(controls.isDown(JUMP.id()));
        controls.update(holding(Key.F3, Key.MOD_CTRL));
        assertTrue(controls.wasPressed(CHUNKS.id()));
        assertFalse(controls.isDown(DEBUG.id()));
        controls.update(holding());
        controls.update(holding(Key.F3));
        assertTrue(controls.wasPressed(DEBUG.id()));
        assertFalse(controls.isDown(CHUNKS.id()));
    }

    /**
     * A key still held when a text field gives the keyboard back, like the Enter that sent a chat
     * line, isn't a new press; pressing it again is.
     */
    @Test
    void testHeldAcrossKeyboardCapture() {
        final InputAction chat =
                new InputAction("test:chat", "Interface", "Chat", KeyBinding.of(Key.ENTER));
        final Controls controls = new Controls();
        controls.register(OWNER, chat);
        final KeyState typing =
                new KeyState() {
                    @Override
                    public boolean isDown(Key key) {
                        return false;
                    }

                    @Override
                    public boolean keyboardBlocked() {
                        return true;
                    }
                };
        controls.update(typing);
        controls.update(holding(Key.ENTER));
        assertTrue(controls.isDown(chat.id()));
        assertFalse(controls.wasPressed(chat.id()));
        controls.update(holding());
        controls.update(holding(Key.ENTER));
        assertTrue(controls.wasPressed(chat.id()));
    }

    /** Suspended controls read as up. */
    @Test
    void testSuspended() {
        final Controls controls = new Controls();
        controls.register(OWNER, JUMP);
        controls.setSuspended(true);
        controls.update(holding(Key.SPACE));
        assertFalse(controls.isDown(JUMP.id()));
        controls.setSuspended(false);
        controls.update(holding(Key.SPACE));
        assertTrue(controls.wasPressed(JUMP.id()));
    }

    /** Rebinding, conflicts, resets and ownership. */
    @Test
    void testRebind() {
        final Controls controls = new Controls();
        controls.register(OWNER, JUMP);
        controls.register(OWNER, DEBUG);
        controls.rebind(DEBUG.id(), KeyBinding.of(Key.SPACE));
        assertTrue(controls.isChanged(DEBUG.id()));
        assertEquals(List.of(JUMP.id()), controls.conflicts(DEBUG.id()));
        controls.rebind(DEBUG.id(), KeyBinding.of(Key.F3));
        assertFalse(controls.isChanged(DEBUG.id()));
        controls.rebind(JUMP.id(), KeyBinding.NONE);
        controls.update(holding(Key.SPACE));
        assertFalse(controls.isDown(JUMP.id()));
        controls.resetAll();
        assertEquals(KeyBinding.of(Key.SPACE), controls.binding(JUMP.id()));
        assertThrows(IllegalArgumentException.class, () -> controls.register("Other#2", JUMP));
        assertEquals(2, controls.removeAllOwnedBy(OWNER));
        assertTrue(controls.actions().isEmpty());
        assertThrows(
                IllegalArgumentException.class,
                () -> new InputAction("Jump", "Movement", "Jump", KeyBinding.NONE));
    }

    /** Either key does it, and the second while the first is held isn't another press. */
    @Test
    void testSecondBinding() {
        final InputAction walk =
                new InputAction(
                        "test:walk",
                        "Movement",
                        "Walk",
                        KeyBinding.of(Key.W),
                        KeyBinding.of(Key.ARROW_UP));
        final Controls controls = new Controls();
        controls.register(OWNER, walk);
        controls.register(OWNER, JUMP);
        controls.update(holding(Key.ARROW_UP));
        assertTrue(controls.wasPressed(walk.id()));
        assertEquals(KeyBinding.of(Key.ARROW_UP), controls.heldBinding(walk.id()));
        controls.update(holding(Key.ARROW_UP, Key.W));
        assertFalse(controls.wasPressed(walk.id()));
        controls.update(holding(Key.W));
        assertTrue(controls.isDown(walk.id()));
        assertFalse(controls.wasReleased(walk.id()));
        controls.update(holding());
        assertTrue(controls.wasReleased(walk.id()));
        assertEquals(KeyBinding.NONE, controls.heldBinding(walk.id()));

        // Players are told the first that isn't empty
        assertEquals(KeyBinding.of(Key.W), controls.binding(walk.id()));
        controls.rebind(walk.id(), KeyBinding.NONE);
        assertEquals(KeyBinding.of(Key.ARROW_UP), controls.binding(walk.id()));
        controls.update(holding(Key.W));
        assertFalse(controls.isDown(walk.id()));

        assertTrue(controls.conflicts(walk.id()).isEmpty());
        controls.rebind(JUMP.id(), BindingSlot.SECOND, KeyBinding.of(Key.ARROW_UP));
        assertEquals(List.of(JUMP.id()), controls.conflicts(walk.id()));
        assertEquals(List.of(walk.id()), controls.conflicts(JUMP.id()));
        controls.reset(walk.id());
        controls.reset(JUMP.id());
        assertFalse(controls.isChanged(walk.id()));
        assertEquals(KeyBinding.NONE, controls.binding(JUMP.id(), BindingSlot.SECOND));
    }

    /** A game can start another plugin's action on another key, until it unloads. */
    @Test
    void testMovedDefault() {
        final String game = "Game#2";
        final Controls controls = new Controls();
        controls.register(OWNER, DEBUG);
        controls.moveDefault(game, DEBUG.id(), KeyBinding.of(Key.F7));
        assertEquals(KeyBinding.of(Key.F7), controls.binding(DEBUG.id()));
        assertFalse(controls.isChanged(DEBUG.id()));
        controls.rebind(DEBUG.id(), KeyBinding.of(Key.F3));
        assertEquals(KeyBinding.of(Key.F3), controls.binding(DEBUG.id()));
        assertTrue(controls.isChanged(DEBUG.id()));
        controls.reset(DEBUG.id());
        assertEquals(KeyBinding.of(Key.F7), controls.binding(DEBUG.id()));
        assertEquals(0, controls.removeAllOwnedBy(game));
        assertEquals(KeyBinding.of(Key.F3), controls.binding(DEBUG.id()));
    }

    /** More modifiers win whichever slot they are in. */
    @Test
    void testSecondBindingWithModifiers() {
        final Controls controls = new Controls();
        controls.register(OWNER, JUMP);
        controls.register(OWNER, DEBUG);
        controls.rebind(JUMP.id(), BindingSlot.SECOND, KeyBinding.parse("ctrl+f3"));
        controls.update(holding(Key.F3, Key.MOD_CTRL));
        assertTrue(controls.isDown(JUMP.id()));
        assertFalse(controls.isDown(DEBUG.id()));
    }

    /**
     * Each binding is saved by itself, so a file from before there were two leaves the second on
     * its default.
     *
     * @param folder A scratch folder.
     */
    @Test
    void testSaveSecondBinding(@TempDir Path folder) throws Exception {
        final InputAction walk =
                new InputAction(
                        "test:walk",
                        "Movement",
                        "Walk",
                        KeyBinding.of(Key.W),
                        KeyBinding.of(Key.ARROW_UP));
        final Path file = folder.resolve("controls.yml");
        Files.writeString(file, "bindings:\n  test:walk: t\n");
        final Controls controls = new Controls();
        controls.open(file);
        controls.register(OWNER, walk);
        assertEquals(KeyBinding.of(Key.T), controls.binding(walk.id(), BindingSlot.FIRST));
        assertEquals(KeyBinding.of(Key.ARROW_UP), controls.binding(walk.id(), BindingSlot.SECOND));
        controls.rebind(walk.id(), BindingSlot.SECOND, KeyBinding.NONE);

        final Controls loaded = new Controls();
        loaded.open(file);
        loaded.register(OWNER, walk);
        assertEquals(KeyBinding.of(Key.T), loaded.binding(walk.id(), BindingSlot.FIRST));
        assertEquals(KeyBinding.NONE, loaded.binding(walk.id(), BindingSlot.SECOND));
    }

    /** Actions are listed by category in the order categories first appear. */
    @Test
    void testOrder() {
        final Controls controls = new Controls();
        controls.register(OWNER, DEBUG);
        controls.register(OWNER, JUMP);
        controls.register(OWNER, CHUNKS);
        assertEquals(List.of(DEBUG, CHUNKS, JUMP), controls.actions());
    }

    /**
     * Bindings that differ from the defaults are saved and read back, including ones for actions
     * nobody registered.
     *
     * @param folder A scratch folder.
     */
    @Test
    void testSaveAndLoad(@TempDir Path folder) throws Exception {
        final Path file = folder.resolve("settings").resolve("controls.yml");
        final Controls controls = new Controls();
        controls.open(file);
        controls.register(OWNER, JUMP);
        controls.save();
        assertFalse(Files.exists(file), "nothing to save");
        controls.rebind(JUMP.id(), KeyBinding.parse("ctrl+j"));
        controls.rebind("mod:jetpack", KeyBinding.of(Key.J));

        final Controls loaded = new Controls();
        loaded.open(file);
        assertEquals(KeyBinding.parse("ctrl+j"), loaded.binding(JUMP.id()));
        assertEquals(KeyBinding.of(Key.J), loaded.binding("mod:jetpack"));

        Files.writeString(file, "bindings:\n  test:jump: nokey\n  test:debug: f4\n");
        final Controls broken = new Controls();
        broken.open(file);
        broken.register(OWNER, JUMP);
        assertEquals(KeyBinding.of(Key.SPACE), broken.binding(JUMP.id()));
        assertEquals(KeyBinding.of(Key.F4), broken.binding(DEBUG.id()));
    }
}
