package com.ikalagaming.graphics.ui.automation;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkIO;
import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.ui.Surface;
import com.ikalagaming.graphics.ui.UiManager;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Drives the retained UI like a player would, for tests and scripted checks. Runs of {@link Steps}
 * find nodes by {@link Selector} and send real IkGui input to them, one run at a time; later runs
 * wait their turn. While a run drives, the window's own mouse and keyboard input is held off, so a
 * player's mouse doesn't fight it.
 *
 * <p>Runs belong to the plugin that started them and are cancelled when it unloads.
 */
@Slf4j
public final class UiAutomation {
    /** Posts runs to the render thread. */
    private final UiManager manager;

    /** Runs waiting their turn. Render thread only. */
    private final Deque<Run> waiting = new ArrayDeque<>();

    /** The run driving input, or null. Render thread only. */
    private Run current;

    /** Runs that finished this frame, completed once the actions they fired have run. */
    private final List<Run> finished = new ArrayList<>();

    /** Runs started and not finished yet, so input is held off from the moment one starts. */
    private final AtomicInteger unfinished = new AtomicInteger();

    /** Records IkGui items while runs go, so steps can find immediate mode items. */
    private final ItemRecorder items = new ItemRecorder();

    /**
     * Create the automation for a UI manager, which owns it.
     *
     * @param manager The manager.
     */
    public UiAutomation(@NonNull UiManager manager) {
        this.manager = manager;
    }

    /**
     * Start a run. Safe from any thread; the steps start on a later frame, once earlier runs end.
     * Don't wait for the result on the render thread, which is the thread that runs the steps.
     *
     * @param owner The plugin starting the run, which owns it.
     * @param build Adds the steps.
     * @return Finishes when the run does, or fails with a {@link UiAutomationException}.
     */
    public CompletableFuture<Void> run(
            @NonNull GraphicsContext owner, @NonNull Consumer<Steps> build) {
        Steps steps = new Steps();
        build.accept(steps);
        return run(owner, steps);
    }

    /**
     * Start a run. Safe from any thread; the steps start on a later frame, once earlier runs end.
     *
     * @param owner The plugin starting the run, which owns it.
     * @param steps The steps.
     * @return Finishes when the run does, or fails with a {@link UiAutomationException}.
     */
    public CompletableFuture<Void> run(@NonNull GraphicsContext owner, @NonNull Steps steps) {
        final Run run = new Run(owner, steps.steps(), items);
        // Counted now, so input a player sends from here on can't slip in before the first step
        unfinished.incrementAndGet();
        run.getFuture().whenComplete((done, error) -> unfinished.decrementAndGet());
        manager.post(
                () -> {
                    if (owner.isClosed()) {
                        run.cancel(owner.getOwner() + " has unloaded");
                    } else {
                        waiting.add(run);
                    }
                });
        return run.getFuture();
    }

    /**
     * Whether a run is driving input, so the window's own input should be held off. Safe from any
     * thread.
     *
     * @return True from when a run is started until it finishes.
     */
    public boolean isDriving() {
        return unfinished.get() > 0;
    }

    /**
     * Advance the current run, after the surfaces were laid out and submitted. Called by the UI
     * manager on the render thread, every frame.
     *
     * @param shown The surfaces shown this frame.
     */
    public void afterDraw(@NonNull List<Surface> shown) {
        while (current == null && !waiting.isEmpty()) {
            Run next = waiting.poll();
            if (!next.getFuture().isDone()) {
                current = next;
                // Between runs, a real cursor outside the window takes the mouse away; put it back
                // where the last run left it, so a key pressed next goes where the mouse was
                if (lastMouseX > -Float.MAX_VALUE) {
                    IkGui.getIO().addMousePosEvent(lastMouseX, lastMouseY);
                }
            }
        }
        if (current == null) {
            if (waiting.isEmpty()) {
                items.uninstall();
            }
            return;
        }
        items.install();
        items.prune();
        final IkIO io = IkGui.getIO();
        if (io.mousePosition.x > -Float.MAX_VALUE / 2
                && io.mousePosition.y > -Float.MAX_VALUE / 2) {
            lastMouseX = io.mousePosition.x;
            lastMouseY = io.mousePosition.y;
        }
        if (current.advance(shown)) {
            finished.add(current);
            releaseButtons();
            if (current.hasFailed()) {
                // A run that finishes may leave a key held on purpose, see Steps.keyDown
                releaseKeys();
            }
            current = null;
        }
    }

    /** Where the mouse was while a run last drove, or -Float.MAX_VALUE for nowhere yet. */
    private float lastMouseX = -Float.MAX_VALUE;

    /** Where the mouse was while a run last drove, down. */
    private float lastMouseY = -Float.MAX_VALUE;

    /** Leave no mouse button held down for the player or the next run. */
    private static void releaseButtons() {
        IkGui.getIO().addMouseButtonEvent(MouseButton.LEFT, false);
        IkGui.getIO().addMouseButtonEvent(MouseButton.RIGHT, false);
        IkGui.getIO().addMouseButtonEvent(MouseButton.MIDDLE, false);
    }

    /**
     * Leave no key held down after a run stopped partway, which won't get to letting go of what it
     * pressed. Keys that aren't down queue nothing.
     */
    private static void releaseKeys() {
        final IkIO io = IkGui.getIO();
        for (int ordinal = 0; ordinal < Key.COUNT; ++ordinal) {
            final Key key = Key.byOrdinal(ordinal);
            if (key != Key.NONE && !key.isMouseKey()) {
                io.addKeyEvent(key, false);
            }
        }
    }

    /**
     * Complete the runs that finished this frame, after the actions their input fired have run.
     * Called by the UI manager on the render thread, every frame.
     */
    public void afterEvents() {
        if (finished.isEmpty()) {
            return;
        }
        List<Run> done = new ArrayList<>(finished);
        finished.clear();
        for (Run run : done) {
            run.complete();
        }
    }

    /**
     * Cancel every run a plugin started. Called by the UI manager on the render thread when the
     * plugin unloads.
     *
     * @param owner The plugin's context.
     */
    public void cancelAllOwnedBy(@NonNull GraphicsContext owner) {
        String reason = owner.getOwner() + " has unloaded";
        waiting.removeIf(
                run -> {
                    if (run.getOwner() == owner) {
                        run.cancel(reason);
                        return true;
                    }
                    return false;
                });
        if (current != null && current.getOwner() == owner) {
            log.debug("Cancelled the UI automation run from {}", owner.getOwner());
            current.cancel(reason);
            releaseButtons();
            releaseKeys();
            current = null;
        }
    }
}
