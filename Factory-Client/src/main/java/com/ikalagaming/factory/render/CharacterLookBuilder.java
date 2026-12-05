package com.ikalagaming.factory.render;

import com.ikalagaming.characters.anim.ActionLookup;
import com.ikalagaming.characters.anim.Animator;
import com.ikalagaming.characters.anim.CharacterAnimations;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.design.Equipment;
import com.ikalagaming.characters.design.PlayerDesigns;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.view.CharacterBuilds;
import com.ikalagaming.characters.view.CharacterFx;
import com.ikalagaming.characters.view.FxEffects;
import com.ikalagaming.characters.view.HeldItems;
import com.ikalagaming.characters.view.ShownCharacter;
import com.ikalagaming.factory.SinglePlayerGame;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.Movement;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Quaternionf;
import org.joml.Vector3d;

import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Builds characters' looks with Ikala-Characters, the way its editor builds them: only the worn
 * parts, pushed out and dressed as the editor shows them, with an animator for the design's plan
 * and styles. Files read are kept for later builds, and so are the last few looks built, so a crowd
 * in one look is built once and shares its loaded meshes and textures. Safe from any thread.
 *
 * @author Ches Burks
 */
@Slf4j
public final class CharacterLookBuilder implements CharacterLooks.Builder, AutoCloseable {

    /** The movement action that blends walking and running by speed. */
    static final String MOVE = "move";

    /** Below this speed, in meters per second, a character idles rather than moves. */
    static final float MOVING_SPEED = 0.1f;

    /** Milliseconds in a second. */
    private static final double MILLIS_PER_SECOND = 1000;

    /**
     * The body plan slot a first-person camera is inside: its parts, and what is worn on it, only
     * cast shadows.
     */
    static final String FIRST_PERSON_SLOT = "head";

    /**
     * The bones a character sees from, which go at the player's eye height: characters are scaled
     * to the size players have, which the camera and collisions use.
     */
    private static final String[] EYE_BONES = {"eye.L", "eye.R"};

    /**
     * How many built looks are kept for characters shown in them later. Each holds its decoded
     * images, tens of megabytes for a detailed look, so only a few.
     */
    static final int KEPT_LOOKS = 8;

    /** The bone a character without eyes sees from. */
    private static final String HEAD_BONE = "head";

    /** The plugin whose graphics context owns the shown characters. */
    private final String plugin;

    /** The loaded definitions, read when each build starts. */
    private final Supplier<CharacterRegistry> registry;

    /** Where looks are built. */
    private final Executor buildOn;

    /** Guards {@link #files} and {@link #filesRead}. */
    private final ReentrantLock filesLock = new ReentrantLock();

    /**
     * Files read before, shared by builds against the same definitions; a reload may have baked
     * them again, so it starts over.
     */
    private Map<Path, ImportedCharacter> files = Collections.synchronizedMap(new HashMap<>());

    /** The definitions {@link #files} were read for. */
    private CharacterRegistry filesRead;

    /** The last looks built, by appearance, dropped when the definitions are reloaded. */
    private final BuildCache<Appearance, CharacterBuilds.Built> built =
            new BuildCache<>(KEPT_LOOKS);

    /** Reads held items' meshes. */
    private final HeldItems heldItems = new HeldItems();

    /** Builds animators, sharing each plan's clips. */
    private final CharacterAnimations animations = new CharacterAnimations();

    /** Loads the effects characters wear, shared by them. */
    private final FxEffects effects;

    /**
     * Build looks on an executor.
     *
     * @param plugin The plugin whose graphics context owns the shown characters.
     * @param registry The loaded definitions, read when each build starts.
     * @param buildOn Where looks are built, a pool the plugin owns.
     */
    public CharacterLookBuilder(
            @NonNull String plugin,
            @NonNull Supplier<CharacterRegistry> registry,
            @NonNull Executor buildOn) {
        this.plugin = plugin;
        this.registry = registry;
        this.buildOn = buildOn;
        effects = new FxEffects(plugin);
    }

    /**
     * The equipment an appearance names, each item in its first state.
     *
     * @param appearance The appearance.
     * @return The equipment.
     * @throws IllegalArgumentException If an item's id isn't valid.
     */
    static Equipment equipment(@NonNull Appearance appearance) {
        Map<String, Equipment.Equipped> slots = new LinkedHashMap<>();
        appearance.equipment().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(
                        slot ->
                                slots.put(
                                        slot.getKey(),
                                        new Equipment.Equipped(
                                                Id.parse(slot.getValue()),
                                                null,
                                                null,
                                                false,
                                                null)));
        return new Equipment(slots);
    }

    /**
     * Which way a character faces for a yaw: forward at yaw 0 is -Z, and characters face +Z at
     * rest, so they turn half a turn less the yaw.
     *
     * @param yaw The yaw, a 16-bit angle.
     * @param into Where to write the turn.
     * @return The turn, into.
     */
    static Quaternionf facing(int yaw, @NonNull Quaternionf into) {
        return into.rotationY((float) (Math.PI - yaw * 2 * Math.PI / Angle.TURN));
    }

    /**
     * How fast something moves along the ground.
     *
     * @param movement Its movement.
     * @return The speed, in meters per second.
     */
    static float groundSpeed(@NonNull Movement movement) {
        double perFrame = Math.hypot(movement.vx(), movement.vz()) / Fixed.ONE;
        return (float) (perFrame * MILLIS_PER_SECOND / Frames.FRAME_MILLIS);
    }

    /**
     * The player's own design an appearance carries, read against the loaded definitions.
     *
     * @param appearance The appearance.
     * @param definitions The loaded definitions.
     * @return The design, or null if it carries none, or one that can't be worn here, so the game's
     *     design is worn instead.
     */
    static Design playerDesign(
            @NonNull Appearance appearance, @NonNull CharacterRegistry definitions) {
        if (appearance.look().isEmpty()) {
            return null;
        }
        try {
            return PlayerDesigns.read(appearance.look(), definitions);
        } catch (IllegalArgumentException e) {
            log.warn(
                    "Showing {} in place of a player's design: {}",
                    appearance.design(),
                    e.getMessage());
            return null;
        }
    }

    /**
     * Build a look off the render thread: its design read against the definitions, its worn parts
     * assembled and its images decoded.
     *
     * @param appearance The appearance.
     * @param definitions The loaded definitions.
     * @return The build.
     */
    private CompletableFuture<CharacterBuilds.Built> buildLook(
            Appearance appearance, CharacterRegistry definitions) {
        return CompletableFuture.supplyAsync(
                () -> {
                    Design design = playerDesign(appearance, definitions);
                    if (design == null) {
                        design = definitions.get(Design.class, Id.parse(appearance.design()));
                    }
                    if (design == null) {
                        throw new IllegalArgumentException("No design " + appearance.design());
                    }
                    return CharacterBuilds.build(
                            design,
                            equipment(appearance),
                            definitions,
                            filesFor(definitions),
                            heldItems);
                },
                buildOn);
    }

    /**
     * The files read for some definitions, forgotten along with held items' files when the
     * definitions are reloaded, as the reload may follow a bake.
     *
     * @param definitions The loaded definitions.
     * @return The files read for them, safe from any thread.
     */
    Map<Path, ImportedCharacter> filesFor(@NonNull CharacterRegistry definitions) {
        filesLock.lock();
        try {
            if (definitions != filesRead) {
                if (filesRead != null) {
                    files = Collections.synchronizedMap(new HashMap<>());
                    heldItems.forget();
                }
                filesRead = definitions;
            }
            return files;
        } finally {
            filesLock.unlock();
        }
    }

    @Override
    public CompletableFuture<Supplier<CharacterLooks.Look>> build(@NonNull Appearance appearance) {
        final CharacterRegistry definitions = registry.get();
        return built.get(appearance, definitions, () -> buildLook(appearance, definitions))
                .thenApplyAsync(
                        look -> {
                            final List<Integer> head =
                                    CharacterBuilds.partsOnSlot(look, FIRST_PERSON_SLOT);
                            // Each character has its own animator, as its actions are its own;
                            // read on this thread, which is already off the render thread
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
                            return () -> show(look, definitions, animator, head);
                        },
                        buildOn);
    }

    /**
     * Put a built look in the world, on the render thread.
     *
     * @param look The built look.
     * @param definitions The definitions it was built against.
     * @param animator Its animator, or null.
     * @param head Its head's parts and what is worn on the head, by index.
     * @return The look shown.
     */
    private CharacterLooks.Look show(
            CharacterBuilds.Built look,
            CharacterRegistry definitions,
            Animator animator,
            List<Integer> head) {
        ShownCharacter shown =
                CharacterBuilds.show(look, plugin, new Vector3d(), new Quaternionf());
        shown.setAnimator(animator);
        shown.setScale(scaleToEyes(shown));
        if (!look.fx().isEmpty()) {
            // Effects on bones and sockets, as the editor places them
            shown.setFx(
                    new CharacterFx(
                            look.fx(),
                            look.worn(),
                            look.plan(),
                            shown.getSkeleton(),
                            look.colors(),
                            definitions,
                            effects));
        }
        return new ShownLook(shown, animator, head);
    }

    /** Unload the effects characters wore. Close every look first. */
    @Override
    public void close() {
        effects.close();
    }

    /**
     * The scale that puts a character's eyes at a player's eye height.
     *
     * @param shown The character.
     * @return The scale, 1 if it has no eyes or head.
     */
    static float scaleToEyes(@NonNull ShownCharacter shown) {
        float eyes = CharacterBuilds.restHeight(shown.getSkeleton(), EYE_BONES);
        if (Float.isNaN(eyes)) {
            eyes = CharacterBuilds.restHeight(shown.getSkeleton(), HEAD_BONE);
        }
        return eyes > 0 ? (float) (SinglePlayerGame.EYE_HEIGHT / eyes) : 1;
    }

    /** A built character in the world. */
    private static final class ShownLook implements CharacterLooks.Look {
        /** The character. */
        private final ShownCharacter shown;

        /** Its animator, or null if its plan has no actions. */
        private final Animator animator;

        /** Its head's parts and what is worn on the head, by index. */
        private final List<Integer> head;

        /** Scratch for its position. */
        private final Vector3d position = new Vector3d();

        /** Scratch for its turn. */
        private final Quaternionf turn = new Quaternionf();

        /**
         * Wrap a shown character.
         *
         * @param shown The character.
         * @param animator Its animator, or null.
         */
        ShownLook(ShownCharacter shown, Animator animator, List<Integer> head) {
            this.shown = shown;
            this.animator = animator;
            this.head = head;
        }

        @Override
        public String fingerprint() {
            return shown.fingerprint();
        }

        @Override
        public void setFirstPerson(boolean firstPerson) {
            shown.setShadowOnly(firstPerson ? head : List.of());
        }

        @Override
        public void place(@NonNull Movement movement) {
            position.set(
                    (double) movement.x() / Fixed.ONE,
                    (double) movement.y() / Fixed.ONE,
                    (double) movement.z() / Fixed.ONE);
            shown.moveTo(position, facing(movement.yaw(), turn));
            if (animator != null) {
                float speed = groundSpeed(movement);
                animator.setMovement(speed > MOVING_SPEED ? MOVE : ActionLookup.IDLE, speed);
            }
        }

        @Override
        public void close() {
            shown.close();
        }
    }
}
