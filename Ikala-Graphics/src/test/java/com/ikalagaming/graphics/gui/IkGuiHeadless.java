package com.ikalagaming.graphics.gui;

import com.ikalagaming.graphics.gui.data.Context;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/**
 * A shared base for our own IkGui tests, which run a bare headless context frame by frame on a fake
 * clock. Each frame advances the clock by a fixed time, like the Dear ImGui test engine does, so
 * anything timed (double clicks, key repeat, settings saves, the framerate) is deterministic
 * instead of depending on how fast the machine runs the test.
 *
 * <p>The context has no .ini file, a 1280 x 720 display, the mouse inside the window, and otherwise
 * IkGui's default configuration. Subclasses change the configuration in their own
 * {@code @BeforeEach}, which runs after this one. The demo's static state is snapshotted before
 * each test and restored after it, so tests that drive the demo don't leak into each other.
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

    /** The demo's static state before the test. */
    private DemoStateSnapshot demoState;

    /** Create the context, on the fake clock. */
    @BeforeEach
    final void createHeadlessContext() {
        demoState = DemoStateSnapshot.take();
        fakeTime = START_TIME;
        context = createConfiguredContext();
    }

    /** Destroy the context, and put the demo's static state back. */
    @AfterEach
    final void destroyHeadlessContext() {
        try {
            IkGui.destroyContext();
        } finally {
            demoState.restore();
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
        IkGui.destroyContext();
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
