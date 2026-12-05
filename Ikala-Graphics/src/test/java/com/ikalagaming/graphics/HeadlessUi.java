package com.ikalagaming.graphics;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.Context;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.flags.BackendFlags;
import com.ikalagaming.graphics.gui.flags.ConfigFlags;
import com.ikalagaming.graphics.gui.util.RectFloat;
import com.ikalagaming.graphics.ui.Node;
import com.ikalagaming.graphics.ui.UiManager;
import com.ikalagaming.graphics.ui.automation.UiTestDriver;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Retained UI on a headless IkGui context, for each test: a 1280 by 720 display with no ini file
 * and the mouse inside it, a UI manager, a plugin context that owns what the test shows, and a
 * {@link UiTestDriver} whose fake clock moves a 60th of a second each frame. Register it on a test
 * class with {@code @RegisterExtension}; it makes everything before each test's own
 * {@code @BeforeEach} and destroys the context after it.
 *
 * <pre>
 * &#64;RegisterExtension final HeadlessUi ui = HeadlessUi.create().navigation();
 * </pre>
 */
public final class HeadlessUi implements BeforeEachCallback, AfterEachCallback {

    /** The display's width. */
    public static final float WIDTH = 1280;

    /** The display's height. */
    public static final float HEIGHT = 720;

    /** The name of the plugin that owns what tests show, unless they give another. */
    public static final String OWNER = "Test-Plugin";

    /** IkGui configuration flags to add. */
    private int configFlags;

    /** IkGui backend flags to add. */
    private int backendFlags;

    /** Whether the mouse starts inside the display. */
    private boolean mouseInside = true;

    /** The name of the owning plugin. */
    private String ownerName = OWNER;

    private Context context;
    private UiManager manager;
    private GraphicsContext owner;
    private UiTestDriver driver;

    private HeadlessUi() {}

    /**
     * A headless UI with IkGui's defaults: no keyboard or gamepad navigation.
     *
     * @return The extension.
     */
    public static HeadlessUi create() {
        return new HeadlessUi();
    }

    /**
     * Turn on keyboard and gamepad navigation, with a gamepad connected.
     *
     * @return This.
     */
    public HeadlessUi navigation() {
        configFlags |= ConfigFlags.NAV_ENABLE_KEYBOARD | ConfigFlags.NAV_ENABLE_GAMEPAD;
        backendFlags |= BackendFlags.HAS_GAMEPAD;
        return this;
    }

    /**
     * Turn on keyboard navigation only, with a gamepad connected.
     *
     * @return This.
     */
    public HeadlessUi keyboardNavigation() {
        configFlags |= ConfigFlags.NAV_ENABLE_KEYBOARD;
        backendFlags |= BackendFlags.HAS_GAMEPAD;
        return this;
    }

    /**
     * Start with the mouse outside the display, as before it ever moves over the window.
     *
     * @return This.
     */
    public HeadlessUi mouseOutside() {
        mouseInside = false;
        return this;
    }

    /**
     * Name the plugin that owns what the test shows.
     *
     * @param name The plugin's name.
     * @return This.
     */
    public HeadlessUi owner(String name) {
        ownerName = name;
        return this;
    }

    @Override
    public void beforeEach(ExtensionContext extension) {
        context = IkGui.createContext();
        context.io.iniFilename = null;
        context.io.displaySize.set(WIDTH, HEIGHT);
        context.io.mouseInsideWindow = mouseInside;
        context.io.configFlags |= configFlags;
        context.io.backendFlags |= backendFlags;
        manager = new UiManager();
        owner = new GraphicsContext(ownerName, null);
        driver = new UiTestDriver(manager, owner);
    }

    @Override
    public void afterEach(ExtensionContext extension) {
        IkGui.destroyContext();
        context = null;
        manager = null;
        owner = null;
        driver = null;
    }

    /**
     * The IkGui context.
     *
     * @return The context.
     */
    public Context context() {
        return context;
    }

    /**
     * The UI manager.
     *
     * @return The manager.
     */
    public UiManager manager() {
        return manager;
    }

    /**
     * The plugin context that owns what the test shows.
     *
     * @return The owner.
     */
    public GraphicsContext owner() {
        return owner;
    }

    /**
     * The driver, for automation runs.
     *
     * @return The driver.
     */
    public UiTestDriver driver() {
        return driver;
    }

    /** Draw one frame. */
    public void frame() {
        driver.frame();
    }

    /**
     * Draw one frame, running immediate IkGui code after the UI draws and before rendering.
     *
     * @param during The immediate code.
     */
    public void frame(Runnable during) {
        driver.frame(during);
    }

    /**
     * Draw some frames.
     *
     * @param count How many.
     */
    public void frames(int count) {
        driver.frames(count);
    }

    /**
     * Press and release a key, a frame each.
     *
     * @param key The key.
     */
    public void press(Key key) {
        context.io.addKeyEvent(key, true);
        frame();
        context.io.addKeyEvent(key, false);
        frame();
    }

    /**
     * Press and release a key with Ctrl held, a frame each.
     *
     * @param key The key.
     */
    public void pressWithCtrl(Key key) {
        context.io.addKeyEvent(Key.MOD_CTRL, true);
        context.io.addKeyEvent(Key.LEFT_CTRL, true);
        context.io.addKeyEvent(key, true);
        frame();
        context.io.addKeyEvent(key, false);
        context.io.addKeyEvent(Key.MOD_CTRL, false);
        context.io.addKeyEvent(Key.LEFT_CTRL, false);
        frame();
    }

    /**
     * Move the mouse to a point and click the left button there, a frame for each step.
     *
     * @param x Where, across.
     * @param y Where, down.
     */
    public void click(float x, float y) {
        context.io.addMousePosEvent(x, y);
        frame();
        context.io.addMouseButtonEvent(MouseButton.LEFT, true);
        frame();
        context.io.addMouseButtonEvent(MouseButton.LEFT, false);
        frame();
    }

    /**
     * Click the middle of a rectangle.
     *
     * @param rect The rectangle.
     */
    public void click(RectFloat rect) {
        click(rect.getCenterX(), rect.getCenterY());
    }

    /**
     * Click the middle of a node, where it was last drawn.
     *
     * @param node The node.
     */
    public void click(Node<?> node) {
        click(node.getRect());
    }

    /**
     * Drag with a mouse button: move to the start, press, move to the end in even steps, a frame
     * each, and release.
     *
     * @param button The button.
     * @param fromX Where to start, across.
     * @param fromY Where to start, down.
     * @param toX Where to end, across.
     * @param toY Where to end, down.
     * @param steps How many moves to make between them.
     */
    public void drag(
            MouseButton button, float fromX, float fromY, float toX, float toY, int steps) {
        context.io.addMousePosEvent(fromX, fromY);
        frame();
        context.io.addMouseButtonEvent(button, true);
        frame();
        for (int step = 1; step <= steps; ++step) {
            final float t = step / (float) steps;
            context.io.addMousePosEvent(fromX + (toX - fromX) * t, fromY + (toY - fromY) * t);
            frame();
        }
        context.io.addMouseButtonEvent(button, false);
        frame();
    }
}
