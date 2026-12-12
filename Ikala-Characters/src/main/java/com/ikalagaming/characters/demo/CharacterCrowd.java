package com.ikalagaming.characters.demo;

import com.ikalagaming.characters.anim.ActionLookup;
import com.ikalagaming.characters.anim.Animator;
import com.ikalagaming.characters.anim.CharacterAnimations;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.design.Equipment;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Pose;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.view.CharacterBuilds;
import com.ikalagaming.characters.view.HeldItems;
import com.ikalagaming.characters.view.ShownCharacter;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.Skins;
import com.ikalagaming.graphics.scene.Camera;
import com.ikalagaming.graphics.vulkan.FrameTimings;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * A crowd of characters in front of the camera, built the way a game builds them, most walking in
 * place at their own pace and the rest standing idle, none in step with the others, to measure what
 * characters cost: the pose thread's time, the GPU's, and the skinned draws. A third stand near
 * ({@link #NEAR}), a third in the middle distance ({@link #MIDDLE}) and a third far off ({@link
 * #FAR}), spread across the view, each design worn by every so many of them.
 *
 * <p>Looks are built once each and shared by every character wearing them, as a game's crowd in one
 * outfit shares them. Build with {@link #prepare} off the render thread, then {@link #show} on it.
 *
 * @author Ches Burks
 */
@Slf4j
public final class CharacterCrowd {
    /** The near band's distances from the camera, in meters. */
    static final double[] NEAR = {4, 12};

    /** The middle band's distances from the camera, in meters. */
    static final double[] MIDDLE = {25, 60};

    /** The far band's distances from the camera, in meters. */
    static final double[] FAR = {120, 300};

    /** The bands, nearest first. */
    private static final double[][] BANDS = {NEAR, MIDDLE, FAR};

    /** How far to either side characters stand, as a share of their distance, inside the view. */
    static final double SPREAD = 0.35;

    /** Spreads characters across a band without lining them up: the golden ratio's fraction. */
    private static final double GOLDEN = 0.618_033_988_7;

    /** Comes before each part a crowd's look puts on over its design; see {@link #dressed}. */
    public static final String WITH = "+";

    /** The movement action the crowd plays. */
    static final String MOVE = "move";

    /** The slowest the crowd walks in place, in meters per second. */
    static final double WALK_SLOWEST = 1.0;

    /** The fastest the crowd walks in place, in meters per second. */
    static final double WALK_FASTEST = 1.8;

    /** The share of the crowd that stands idle instead of walking. */
    static final double IDLE_SHARE = 0.25;

    /**
     * How far into their motion characters start, at most, in seconds, so they aren't in step:
     * longer than a walk's stride.
     */
    static final double START_SPREAD = 2;

    /** Seeds who walks, how fast and from where, so every run shows the same crowd. */
    private static final long SEED = 20261205L;

    /** Levels of detail the report counts characters at, the last taking any coarser. */
    private static final int MOST_LEVELS = 4;

    /** The plugin whose graphics context owns the crowd. */
    private final String plugin;

    /** The plugin's graphics context. */
    private final GraphicsContext graphics;

    /** The loaded definitions. */
    private final Supplier<CharacterRegistry> registry;

    /** Reads the crowd's clips. */
    private final CharacterAnimations animations = new CharacterAnimations();

    /** Guards {@link #shown} and {@link #looks}. */
    private final ReentrantLock lock = new ReentrantLock();

    /** The characters shown. */
    private final List<ShownCharacter> shown = new ArrayList<>();

    /** The looks shown, in the order the designs were given. */
    private final List<CharacterBuilds.Built> looks = new ArrayList<>();

    /**
     * A crowd built and ready to show.
     *
     * @param looks Each design's look.
     * @param wearing The look each character wears, by index into the looks.
     * @param animators Each character's animator, or null where its plan has no actions.
     */
    public record Prepared(
            @NonNull List<CharacterBuilds.Built> looks,
            int @NonNull [] wearing,
            @NonNull List<Animator> animators) {}

    /**
     * Set up an empty crowd.
     *
     * @param plugin The plugin whose graphics context owns it.
     * @param graphics The plugin's graphics context.
     * @param registry The loaded definitions, read each time a crowd is prepared.
     */
    public CharacterCrowd(
            @NonNull String plugin,
            @NonNull GraphicsContext graphics,
            @NonNull Supplier<CharacterRegistry> registry) {
        this.plugin = plugin;
        this.graphics = graphics;
        this.registry = registry;
    }

    /**
     * Build a crowd's looks and animators, slowly, off the render thread.
     *
     * @param designIds The looks to show, each worn by every so many characters: designs, with
     *     parts put on over them; see {@link #dressed}.
     * @param count How many characters.
     * @return The crowd, ready to show.
     * @throws IllegalArgumentException If a design isn't loaded or doesn't build.
     */
    public Prepared prepare(@NonNull List<String> designIds, int count) {
        if (designIds.isEmpty()) {
            throw new IllegalArgumentException("A crowd needs at least one design");
        }
        CharacterRegistry definitions = registry.get();
        Map<Path, ImportedCharacter> files = Collections.synchronizedMap(new HashMap<>());
        HeldItems held = new HeldItems();
        List<CharacterBuilds.Built> built = new ArrayList<>();
        for (String look : designIds) {
            Design design = dressed(look, definitions);
            built.add(CharacterBuilds.build(design, Equipment.NONE, definitions, files, held));
        }
        int[] wearing = new int[count];
        List<Animator> animators = new ArrayList<>(count);
        SplittableRandom random = new SplittableRandom(SEED);
        for (int c = 0; c < count; ++c) {
            wearing[c] = c % built.size();
            CharacterBuilds.Built look = built.get(wearing[c]);
            // Each character has its own animator, as a game's do
            Animator animator =
                    animations
                            .animator(
                                    definitions,
                                    look.plan(),
                                    look.design().variant(),
                                    look.look().styles(),
                                    look.character().skeleton(),
                                    Runnable::run)
                            .join();
            if (animator != null) {
                boolean idle = random.nextDouble() < IDLE_SHARE;
                animator.setMovement(
                        idle ? ActionLookup.IDLE : MOVE,
                        idle ? 0 : (float) random.nextDouble(WALK_SLOWEST, WALK_FASTEST));
                // Moved on some way, so the crowd isn't in step
                Pose scratch = new Pose(look.character().skeleton());
                animator.update(0, scratch);
                animator.update((float) random.nextDouble(START_SPREAD), scratch);
            }
            animators.add(animator);
        }
        return new Prepared(built, wearing, animators);
    }

    /**
     * A look for the crowd: a design, with parts put on over it.
     *
     * @param look The design's ID, then the IDs of parts to put on, each after a {@link #WITH},
     *     like "test:design/fighter+gen:part/pants/blue_jeans". A layer part goes in the first
     *     layer it fills, a body part in each slot it fills.
     * @param definitions The loaded definitions.
     * @return The design, wearing the parts.
     * @throws IllegalArgumentException If the design or a part isn't loaded, or a part is an
     *     accessory, which designs don't list.
     */
    static Design dressed(@NonNull String look, @NonNull CharacterRegistry definitions) {
        String[] ids = look.split(Pattern.quote(WITH));
        Design design = definitions.get(Design.class, Id.parse(ids[0].trim()));
        if (design == null) {
            throw new IllegalArgumentException("No design " + ids[0]);
        }
        if (ids.length == 1) {
            return design;
        }
        Map<String, Id> body = new LinkedHashMap<>(design.parts());
        Map<String, Id> layers = new LinkedHashMap<>(design.layers());
        for (int i = 1; i < ids.length; ++i) {
            Id id = Id.parse(ids[i].trim());
            Part part = definitions.get(Part.class, id);
            if (part == null || part.fills().isEmpty()) {
                throw new IllegalArgumentException("No body or layer part " + id);
            }
            if (part.kind() == Part.PartKind.LAYER) {
                layers.put(part.fills().getFirst(), id);
            } else if (part.kind() == Part.PartKind.BODY) {
                part.fills().forEach(slot -> body.put(slot, id));
            } else {
                throw new IllegalArgumentException("Designs don't list accessories like " + id);
            }
        }
        return new Design(
                design.id(),
                design.plan(),
                design.variant(),
                design.style(),
                design.sliders(),
                body,
                layers,
                design.palette(),
                design.colors(),
                design.fx(),
                design.decal(),
                design.extensions());
    }

    /**
     * Show a crowd in front of the camera, facing it and moving as prepared, in place of the one
     * shown before. Render thread only.
     *
     * @param crowd The crowd.
     */
    public void show(@NonNull Prepared crowd) {
        clear();
        Camera camera = GraphicsManager.getScene().getCamera();
        Vector3f view = camera.getInvViewMatrix().transformDirection(new Vector3f(0, 0, -1));
        Vector3f forward = new Vector3f(view.x, 0, view.z);
        if (forward.lengthSquared() < 1e-6f) {
            forward.set(0, 0, -1);
        }
        forward.normalize();
        Vector3f side = new Vector3f(-forward.z, 0, forward.x);
        // Characters face +Z; these face the camera
        Quaternionf facing = new Quaternionf().rotateY((float) Math.atan2(-forward.x, -forward.z));
        int count = crowd.wearing().length;
        lock.lock();
        try {
            looks.addAll(crowd.looks());
            for (int c = 0; c < count; ++c) {
                Vector3d at = place(c, count, camera, forward, side);
                CharacterBuilds.Built look = crowd.looks().get(crowd.wearing()[c]);
                ShownCharacter character = CharacterBuilds.show(look, plugin, at, facing);
                Animator animator = crowd.animators().get(c);
                if (animator != null) {
                    character.setAnimator(animator);
                }
                shown.add(character);
            }
        } finally {
            lock.unlock();
        }
        log.info("Showing a crowd of {} in {} looks", count, crowd.looks().size());
    }

    /**
     * Where a character of the crowd stands: its band by its place in the crowd, and within the
     * band, further for later characters and spread across the view.
     *
     * @param c The character's index.
     * @param count How many there are.
     * @param camera The camera.
     * @param forward The camera's view along the ground.
     * @param side To the camera's right along the ground.
     * @return Where its root stands, on the ground.
     */
    private static Vector3d place(
            int c, int count, Camera camera, Vector3f forward, Vector3f side) {
        int band = Math.min(BANDS.length - 1, c * BANDS.length / Math.max(1, count));
        int first = (band * count + BANDS.length - 1) / BANDS.length;
        int next = ((band + 1) * count + BANDS.length - 1) / BANDS.length;
        int inBand = Math.max(1, next - first);
        double along = (c - first + 0.5) / inBand;
        double distance = BANDS[band][0] + (BANDS[band][1] - BANDS[band][0]) * along;
        double across = ((c * GOLDEN) % 1 - 0.5) * 2 * SPREAD * distance;
        return new Vector3d(
                camera.getPosition().x() + forward.x * distance + side.x * across,
                0,
                camera.getPosition().z() + forward.z * distance + side.z * across);
    }

    /** Take the crowd away. Render thread only. */
    public void clear() {
        lock.lock();
        try {
            shown.forEach(ShownCharacter::close);
            shown.clear();
            looks.clear();
        } finally {
            lock.unlock();
        }
    }

    /**
     * What the crowd costs now: its size, the triangles drawn at the levels of detail its
     * characters are at, the pose thread's time, the skinned draws, and how long frames take, over
     * the last couple of seconds. Safe from any thread.
     *
     * @return The report, a line each.
     */
    public String report() {
        int count;
        long triangles = 0;
        long drawnTriangles = 0;
        int parts = 0;
        int[] atLevel = new int[MOST_LEVELS];
        lock.lock();
        try {
            count = shown.size();
            for (int c = 0; c < count; ++c) {
                // Characters wear the looks in turn
                CharacterBuilds.Built look = looks.get(c % looks.size());
                for (ImportedCharacter.Part part : look.character().parts()) {
                    triangles += part.indices().length / 3;
                }
                parts += look.character().parts().size();
                final int level = shown.get(c).level();
                ++atLevel[Math.min(level, MOST_LEVELS - 1)];
                final List<ImportedCharacter.Part> drawn;
                if (level == 0) {
                    drawn = look.character().parts();
                } else if (level <= look.levels().reduced().size()) {
                    drawn = look.levels().reduced().get(level - 1).parts();
                } else {
                    drawn = List.of(look.levels().far().mesh());
                }
                for (ImportedCharacter.Part part : drawn) {
                    drawnTriangles += part.indices().length / 3;
                }
            }
        } finally {
            lock.unlock();
        }
        StringBuilder text = new StringBuilder();
        text.append(
                String.format(
                        Locale.ROOT,
                        "crowd %d characters, %d parts, %d triangles%n",
                        count,
                        parts,
                        triangles));
        text.append(
                String.format(
                        Locale.ROOT,
                        "levels %s, %d triangles drawn%n",
                        Arrays.toString(atLevel),
                        drawnTriangles));
        text.append(
                String.format(
                        Locale.ROOT,
                        "pose thread %.2f ms an update%n",
                        ShownCharacter.poseMillis(plugin)));
        Skins.Drawn drawn = graphics.skins().drawn();
        text.append(
                String.format(
                        Locale.ROOT,
                        "skinned instances %d, scene draws %d, shadow casters' draws %d,"
                                + " shadow map draws %d%n",
                        drawn.instances(),
                        drawn.sceneDraws(),
                        drawn.shadowDraws(),
                        drawn.shadowMapDraws()));
        for (FrameTimings.Timing timing : graphics.frameTimings()) {
            text.append(
                    String.format(
                            Locale.ROOT,
                            "%s avg %.3f p95 %.3f max %.3f ms%n",
                            timing.name(),
                            timing.average(),
                            timing.p95(),
                            timing.max()));
        }
        return text.toString();
    }
}
