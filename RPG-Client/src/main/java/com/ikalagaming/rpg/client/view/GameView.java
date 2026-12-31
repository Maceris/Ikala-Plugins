package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.Floating;
import com.ikalagaming.rpg.client.Line;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.Rolled;
import com.ikalagaming.rpg.client.Surface;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.client.play.Hotbar;
import com.ikalagaming.rpg.client.play.Journal;
import com.ikalagaming.rpg.client.play.Rolls;
import com.ikalagaming.rpg.client.scene.KnownScene;
import com.ikalagaming.rpg.client.scene.MapCamera;
import com.ikalagaming.rpg.language.Known;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.look.Looks;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import org.joml.Vector3dc;

import java.util.ArrayList;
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
    private final Pictures pictures;

    /** Where the player looks from. */
    private final MapCamera camera = new MapCamera();

    private final GraphicsContext graphics;
    private final LoadedPacks packs;
    private final List<PackLanguage> languages;

    /** What was told while dice tumble, which would give away how they fall. */
    private final List<Runnable> late = new ArrayList<>();

    /** What was told so far. */
    private final Journal journal = new Journal();

    private final Runnable input = this::input;

    /** Whoever plays, or null while the map is only looked at. */
    private volatile TextPlayer player;

    /** What is over the map while someone plays, or null. */
    private GameWindow window;

    /** What is around the game while someone plays, or null. */
    private Outside outside;

    /** Whether there is something else over the map. */
    private boolean isCovered;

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
        this.graphics = graphics;
        this.packs = packs;
        this.languages = languages;
        shown = GraphicsManager.getScene();
        known = new KnownScene(packs);
        final Narration narration = new Narration(packs, languages);
        final Looks looks = Looks.read(packs, new Problems());
        pictures = new Pictures(graphics, packs, looks);
        // Whatever is wrong with looks is for the pack check to say, and gets drawn plainly here
        scene = new SceneView(graphics, shown, packs, looks, known, view -> name(narration, view));
        graphics.addInputTask(input);
    }

    /**
     * Get ready for games, once and before the first: the keys, which players can change even while
     * there is none, and how things are drawn.
     *
     * @param graphics The graphics of the plugin that shows them.
     */
    public static void prepare(@NonNull GraphicsContext graphics) {
        CameraKeys.register(graphics);
        GameKeys.register(graphics);
        // The right button is for menus, and the keys move over the map
        GraphicsManager.getCameraManager().setMoving(false);
        GraphicsManager.getCameraManager().setTurning(false);
        GraphicsManager.swapPipeline(RenderConfig.WORLD.withDebug(true));
    }

    /** Stop showing the game for good, so that another can be. */
    public void close() {
        graphics.removeInputTask(input);
        if (window != null) {
            GraphicsManager.getWindowManager().removeWindow(GameWindow.WINDOW_NAME);
        }
        scene.close();
        pictures.close();
    }

    /**
     * Leave the map alone while there is something else over it, or go on.
     *
     * @param isCovered Whether there is.
     */
    public void setCovered(boolean isCovered) {
        this.isCovered = isCovered;
        if (window != null) {
            window.setVisible(!isCovered);
        }
    }

    /**
     * Have everything easier to read, or as usual.
     *
     * @param reading How.
     */
    public void setReading(@NonNull Reading reading) {
        window.setReading(reading);
    }

    /**
     * What every character has at hand.
     *
     * @return The bar.
     */
    public Hotbar hotbar() {
        return window.getHotbar();
    }

    /**
     * The dice that are asked for.
     *
     * @return The rolls.
     */
    public Rolls rolls() {
        return window.getRolls();
    }

    /**
     * Write something in the log. This can be called from any thread.
     *
     * @param text What.
     */
    public void tell(@NonNull String text) {
        waiting.add(() -> journal.add(new Line(text, Line.Kind.ANSWER, List.of(), null)));
    }

    private String name(@NonNull Narration narration, @NonNull ThingView view) {
        return narration
                .card(view.id(), Known.of(known.things().values(), List.of()), List.of())
                .title();
    }

    /**
     * Let someone play, before anything is {@link #hear heard}. Until then the map is only looked
     * at.
     *
     * @param outside What is around the game.
     * @return Whoever plays, to tell whether the game was saved.
     */
    public TextPlayer play(@NonNull Outside outside) {
        final TextPlayer now =
                new TextPlayer(
                        packs,
                        languages,
                        new Surface() {
                            @Override
                            public void send(@NonNull ToServer message) {
                                outside.send(message);
                            }

                            @Override
                            public void print(@NonNull String text) {
                                print(new Line(text, Line.Kind.ANSWER, List.of(), null));
                            }

                            @Override
                            public void print(@NonNull Line line) {
                                waiting.add(() -> tell(() -> journal.add(line)));
                            }

                            @Override
                            public void show(@NonNull Floating floating) {
                                waiting.add(() -> tell(() -> journal.show(floating)));
                            }

                            @Override
                            public void open(@NonNull ThingId who, @NonNull ThingId thing) {
                                waiting.add(() -> window.open(who, thing));
                            }

                            @Override
                            public void examine(@NonNull ThingId thing) {
                                waiting.add(() -> window.examine(thing));
                            }

                            @Override
                            public boolean showsTalks() {
                                return true;
                            }

                            @Override
                            public boolean asksForRolls() {
                                return true;
                            }

                            @Override
                            public void show(@NonNull Rolled rolled) {
                                waiting.add(() -> window.show(rolled));
                            }

                            @Override
                            public void save() {
                                outside.save();
                            }

                            @Override
                            public void quit() {
                                outside.leave();
                            }
                        });
        window =
                new GameWindow(
                        packs, now, journal, scene, camera, pictures, this::lookAt, outside::menu);
        this.outside = outside;
        GraphicsManager.getWindowManager().addWindow(graphics, GameWindow.WINDOW_NAME, window);
        player = now;
        return now;
    }

    private void tell(@NonNull Runnable what) {
        if (window.isTumbling()) {
            late.add(what);
        } else {
            what.run();
        }
    }

    private void lookAt(@NonNull ThingId thing) {
        final Vector3dc at = scene.where(thing);
        if (at != null) {
            camera.lookAt(at);
        }
    }

    private void input() {
        if (isCovered) {
            return;
        }
        CameraKeys.poll(camera, window == null ? null : window.wheel());
        if (player != null) {
            GameKeys.poll(window, player, outside);
        }
    }

    /** Look at whoever is played. */
    private void follow() {
        final Moment now = player == null ? null : player.now();
        if (now != null
                && !now.self().equals(known.getSelf())
                && known.things().containsKey(now.self())) {
            known.follow(now.self());
            camera.follow();
        }
    }

    /**
     * Take in something the server says. This can be called from any thread.
     *
     * @param message What.
     */
    public void hear(@NonNull ToClient message) {
        final TextPlayer now = player;
        if (now != null) {
            now.hear(message);
        }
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
        if (!late.isEmpty() && !window.isTumbling()) {
            late.forEach(Runnable::run);
            late.clear();
        }
        final float seconds = Math.min((now - last) / 1e9f, LONGEST_FRAME);
        last = now;
        Runnable next = waiting.poll();
        while (next != null) {
            next.run();
            next = waiting.poll();
        }
        follow();
        journal.update(seconds);
        final boolean isOther = scene.refresh();
        if (!isCovered) {
            CameraKeys.apply(camera, seconds);
        }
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
