package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.scene.KnownScene;
import com.ikalagaming.rpg.client.scene.MapCamera;
import com.ikalagaming.rpg.language.Known;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.look.Looks;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.pack.Problems;

import lombok.NonNull;

import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/**
 * Shows a player's game in the window. It knows nothing but what the server says, which it can be
 * told from any thread. Everything else is for the render thread.
 */
public final class GameView {

    /** The longest a frame counts for, in seconds, so that a stall doesn't jump. */
    private static final float LONGEST_FRAME = 0.1f;

    /** What other threads want done at the start of the next frame. */
    private final Queue<Runnable> waiting = new ConcurrentLinkedQueue<>();

    private final Scene shown;
    private final KnownScene known;
    private final SceneView scene;

    /** Where the player looks from. */
    private final MapCamera camera = new MapCamera();

    private long last = System.nanoTime();

    /**
     * Start showing a game.
     *
     * @param graphics The graphics of the plugin that shows it.
     * @param packs The packs.
     * @param languages The languages to use, the first where possible.
     */
    public GameView(
            @NonNull GraphicsContext graphics,
            @NonNull LoadedPacks packs,
            @NonNull List<PackLanguage> languages) {
        shown = GraphicsManager.getScene();
        known = new KnownScene(packs);
        final Narration narration = new Narration(packs, languages);
        // Whatever is wrong with looks is for the pack check to say, and gets drawn plainly here
        scene =
                new SceneView(
                        graphics,
                        shown,
                        packs,
                        Looks.read(packs, new Problems()),
                        known,
                        view -> name(narration, view));
        CameraKeys.register(graphics);
        GraphicsManager.swapPipeline(RenderConfig.WORLD.withDebug(true));
    }

    private String name(@NonNull Narration narration, @NonNull ThingView view) {
        return narration
                .card(view.id(), Known.of(known.things().values(), List.of()), List.of())
                .title();
    }

    /**
     * Take in something the server says. This can be called from any thread.
     *
     * @param message What.
     */
    public void hear(@NonNull ToClient message) {
        waiting.add(() -> known.hear(message));
    }

    /**
     * Move the camera with the next frame. This can be called from any thread.
     *
     * @param how What to do with it.
     */
    public void look(@NonNull Consumer<MapCamera> how) {
        waiting.add(() -> how.accept(camera));
    }

    /** Draw the next frame. */
    public void frame() {
        final long now = System.nanoTime();
        final float seconds = Math.min((now - last) / 1e9f, LONGEST_FRAME);
        last = now;
        Runnable next = waiting.poll();
        while (next != null) {
            next.run();
            next = waiting.poll();
        }
        final boolean isOther = scene.refresh();
        CameraKeys.apply(camera, seconds);
        if (isOther) {
            camera.follow();
        }
        camera.update(scene.where(known.getSelf()), seconds);
        if (isOther) {
            camera.jump();
        }
        shown.getProjection().setFieldOfView((float) Math.toRadians(MapCamera.FIELD_OF_VIEW));
        shown.getCamera()
                .setRotation(
                        (float) Math.toRadians(camera.getPitch()),
                        (float) Math.toRadians(camera.getYaw()));
        shown.getCamera().setPosition(camera.getEye().x, camera.getEye().y, camera.getEye().z);
        scene.update(camera, seconds);
    }
}
