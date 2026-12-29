package com.ikalagaming.graphics.gui;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.graphics.gui.data.Context;
import com.ikalagaming.graphics.gui.data.Window;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.flags.WindowFlags;

import org.joml.Vector2f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.io.IOException;
import java.io.InputStream;

/**
 * A shared base for our own IkGui tests, which run a bare headless context frame by frame on a fake
 * clock. Each frame advances the clock by a fixed time, like the Dear ImGui test engine does, so
 * anything timed (double clicks, key repeat, settings saves, the framerate) is deterministic
 * instead of depending on how fast the machine runs the test.
 *
 * <p>The context has no .ini file, a 1280 x 720 display, the mouse inside the window, and otherwise
 * IkGui's default configuration, which handles at most one mouse or key event of a kind per frame.
 * Subclasses change the configuration in their own {@code @BeforeEach}, which runs after this one.
 * The demo's static state is snapshotted before each test and restored after it, so tests that
 * drive the demo don't leak into each other.
 *
 * <p>This deliberately doesn't use {@link IkGuiTestContext}, which copies the configuration of the
 * Dear ImGui test suite app (keyboard navigation, docking, a 13 pixel font) for the suite ports.
 */
abstract class IkGuiHeadless {
    /** How long a frame takes by default, in milliseconds, like a 60 Hz display. */
    static final long FRAME_TIME = 16;

    /** The time the fake clock starts at, in milliseconds. */
    private static final long START_TIME = 1000;

    /** The context under test, created before each test and destroyed after it. */
    protected Context context;

    /** The current time of the fake clock, in milliseconds. */
    private long fakeTime;

    /** How long each frame takes, in milliseconds. Subclasses may change it. */
    protected long frameTime = FRAME_TIME;

    private final ErrorLog errors = new ErrorLog();

    /** The top left of the last item shown by {@link #host(Runnable)}. */
    protected final Vector2f itemMin = new Vector2f();

    /** The bottom right of the last item shown by {@link #host(Runnable)}. */
    protected final Vector2f itemMax = new Vector2f();

    /** The demo's static state before the test. */
    private DemoStateSnapshot demoState;

    /** Create the context, on the fake clock. */
    @BeforeEach
    final void createHeadlessContext() {
        demoState = DemoStateSnapshot.take();
        fakeTime = START_TIME;
        context = createConfiguredContext();
    }

    /**
     * Destroy the context, and put the demo's static state back. Fails the test if the library
     * reported errors that the test didn't expect.
     */
    @AfterEach
    final void destroyHeadlessContext() {
        try {
            destroyCheckedContext();
        } finally {
            demoState.restore();
        }
    }

    /**
     * Expect the library to report errors before the context is destroyed. All of them have to be
     * reported, any number of times, and no others may be.
     *
     * @param messages Part of the message of each error.
     */
    protected final void expectErrors(String... messages) {
        errors.expect(messages);
    }

    /** Destroy the context, checking the errors it reported. */
    protected final void destroyCheckedContext() {
        try {
            errors.check(context);
        } finally {
            IkGui.destroyContext();
        }
    }

    /**
     * Create a context with the configuration every test starts with, on the fake clock. Tests that
     * need a second context, for example to load saved settings, can call this after destroying the
     * first one.
     *
     * @return The new context, which is also the current one.
     */
    protected Context createConfiguredContext() {
        final Context created = IkGui.createContext();
        // Don't read or write an .ini file
        created.io.iniFilename = null;
        created.io.displaySize.set(1280, 720);
        created.io.mouseInsideWindow = true;
        created.timeSource = () -> fakeTime;
        context = created;
        return created;
    }

    /**
     * Destroy the context and create a fresh one with the starting configuration, on the same
     * clock. Subclasses then apply their own configuration again, usually by calling their {@code
     * setUp()}.
     *
     * @return The new context.
     */
    protected Context recreateContext() {
        destroyCheckedContext();
        return createConfiguredContext();
    }

    /**
     * The current time of the fake clock.
     *
     * @return The time in milliseconds.
     */
    protected long now() {
        return fakeTime;
    }

    /**
     * Move the fake clock forward without running a frame. The next frame sees the time as part of
     * its delta time.
     *
     * @param milliseconds How far to move the clock.
     */
    protected void advanceTime(long milliseconds) {
        fakeTime += milliseconds;
    }

    /**
     * Run a frame that takes {@link #frameTime} milliseconds.
     *
     * @param ui The UI code for the frame.
     */
    protected void frame(Runnable ui) {
        frame(frameTime, ui);
    }

    /**
     * Run a frame that takes some amount of time.
     *
     * @param milliseconds How long the frame takes.
     * @param ui The UI code for the frame.
     */
    protected void frame(long milliseconds, Runnable ui) {
        fakeTime += milliseconds;
        IkGui.newFrame();
        ui.run();
        IkGui.render();
        afterRender();
    }

    /**
     * Called after each frame is rendered, for tests that do more each frame, like a main loop
     * updating platform windows.
     */
    protected void afterRender() {}

    /**
     * Run several frames with the same UI code.
     *
     * @param count The number of frames.
     * @param ui The UI code for each frame.
     */
    protected void frames(int count, Runnable ui) {
        for (int i = 0; i < count; ++i) {
            frame(ui);
        }
    }

    /**
     * Begin a window, which starts at some position and size.
     *
     * @param name The name of the window.
     * @param x The x position.
     * @param y The y position.
     * @param width The width.
     * @param height The height.
     * @param flags The window flags.
     */
    protected static void beginWindow(
            String name, float x, float y, float width, float height, int flags) {
        IkGui.setNextWindowPos(x, y, Condition.FIRST_USE_EVER);
        IkGui.setNextWindowSize(width, height, Condition.FIRST_USE_EVER);
        IkGui.begin(name, null, flags);
    }

    /** Begin a window named "Host", with room for a few widgets. */
    protected static void beginHost() {
        beginWindow("Host", 100, 100, 500, 600, WindowFlags.NONE);
    }

    /**
     * UI code for a window, which starts at some position and size.
     *
     * @param name The name of the window.
     * @param x The x position.
     * @param y The y position.
     * @param width The width.
     * @param height The height.
     * @param flags The window flags.
     * @param body The contents of the window.
     * @return The UI code.
     */
    protected static Runnable window(
            String name, float x, float y, float width, float height, int flags, Runnable body) {
        return () -> {
            beginWindow(name, x, y, width, height, flags);
            body.run();
            IkGui.end();
        };
    }

    /**
     * UI code for a window without flags, which starts at some position and size.
     *
     * @param name The name of the window.
     * @param x The x position.
     * @param y The y position.
     * @param width The width.
     * @param height The height.
     * @param body The contents of the window.
     * @return The UI code.
     */
    protected static Runnable window(
            String name, float x, float y, float width, float height, Runnable body) {
        return window(name, x, y, width, height, WindowFlags.NONE, body);
    }

    /**
     * UI code for widgets in a window named "Host". Records where the last item is in {@link
     * #itemMin} and {@link #itemMax}.
     *
     * @param body The contents of the window.
     * @return The UI code.
     */
    protected Runnable host(Runnable body) {
        return () -> {
            beginHost();
            body.run();
            IkGui.getItemRectMin(itemMin);
            IkGui.getItemRectMax(itemMax);
            IkGui.end();
        };
    }

    /**
     * Find a window, which has to exist.
     *
     * @param name The name of the window.
     * @return The window.
     */
    protected static Window find(String name) {
        final Window window = IkGuiInternal.findWindowByName(name);
        assertNotNull(window, "No window named " + name);
        return window;
    }

    /**
     * The middle of the last item.
     *
     * @return The position.
     */
    protected static Vector2f itemCenter() {
        return new Vector2f(IkGui.getItemRectMin()).add(IkGui.getItemRectMax()).mul(0.5f);
    }

    /**
     * Load a real font, and use it for all text. There is no font otherwise, so text has no width.
     *
     * @throws IOException If the font can't be read.
     */
    protected void loadTestFont() throws IOException {
        try (InputStream stream = getClass().getResourceAsStream("/fonts/NotoSans.ttf")) {
            assertNotNull(stream, "Missing test font");
            assertTrue(context.io.fonts.loadFont("NotoSans", stream.readAllBytes()));
        }
        IkGui.setFont("NotoSans", 16);
    }

    /**
     * Queue a mouse move, which the next frame sees.
     *
     * @param x The x position.
     * @param y The y position.
     */
    protected void moveMouse(float x, float y) {
        context.io.addMousePosEvent(x, y);
    }

    /**
     * Queue a mouse button change, which the next frame sees.
     *
     * @param button The button.
     * @param down Whether the button is down.
     */
    protected void mouseButton(MouseButton button, boolean down) {
        context.io.addMouseButtonEvent(button, down);
    }

    /** Queue pressing the left mouse button, which the next frame sees. */
    protected void mouseDown() {
        mouseButton(MouseButton.LEFT, true);
    }

    /** Queue releasing the left mouse button, which the next frame sees. */
    protected void mouseUp() {
        mouseButton(MouseButton.LEFT, false);
    }

    /**
     * Drag with the left mouse button over a few frames, holding still at the end before letting
     * go.
     *
     * @param fromX The x position to press the button at.
     * @param fromY The y position to press the button at.
     * @param toX The x position to release the button at.
     * @param toY The y position to release the button at.
     * @param ui The UI code for each frame.
     */
    protected void drag(float fromX, float fromY, float toX, float toY, Runnable ui) {
        moveMouse(fromX, fromY);
        frame(ui);
        mouseDown();
        frame(ui);
        final int steps = 8;
        for (int i = 1; i <= steps; ++i) {
            final float t = i / (float) steps;
            moveMouse(fromX + (toX - fromX) * t, fromY + (toY - fromY) * t);
            frame(ui);
        }
        // Drop previews need a moment to follow the mouse
        frames(2, ui);
        mouseUp();
        frames(3, ui);
    }

    /**
     * Click a mouse button at a position: a frame for the move, one for the press and one for the
     * release.
     *
     * @param button The button to click.
     * @param x The x position.
     * @param y The y position.
     * @param ui The UI code for each frame.
     */
    protected void click(MouseButton button, float x, float y, Runnable ui) {
        moveMouse(x, y);
        frame(ui);
        mouseButton(button, true);
        frame(ui);
        mouseButton(button, false);
        frame(ui);
    }

    /**
     * Click the left mouse button at a position: a frame for the move, one for the press and one
     * for the release.
     *
     * @param x The x position.
     * @param y The y position.
     * @param ui The UI code for each frame.
     */
    protected void click(float x, float y, Runnable ui) {
        click(MouseButton.LEFT, x, y, ui);
    }

    /**
     * Press and release a key while holding modifier keys: a frame with the key down, and one with
     * everything released.
     *
     * @param key The key.
     * @param ui The UI code for each frame.
     * @param modifiers Modifier keys to hold.
     */
    protected void press(Key key, Runnable ui, Key... modifiers) {
        for (Key modifier : modifiers) {
            context.io.addKeyEvent(modifier, true);
        }
        context.io.addKeyEvent(key, true);
        frame(ui);
        context.io.addKeyEvent(key, false);
        for (Key modifier : modifiers) {
            context.io.addKeyEvent(modifier, false);
        }
        frame(ui);
    }
}
