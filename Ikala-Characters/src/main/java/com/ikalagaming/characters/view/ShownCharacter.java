package com.ikalagaming.characters.view;

import com.ikalagaming.characters.anim.Animator;
import com.ikalagaming.characters.definition.FxUse;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Clip;
import com.ikalagaming.characters.pose.Pose;
import com.ikalagaming.characters.pose.PoseSolver;
import com.ikalagaming.characters.pose.Proportions;
import com.ikalagaming.characters.pose.Skeleton;
import com.ikalagaming.characters.pose.SpringChains;
import com.ikalagaming.characters.pose.WingMotion;
import com.ikalagaming.graphics.Format;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.SkinnedDecal;
import com.ikalagaming.graphics.SkinnedInstanceHandle;
import com.ikalagaming.graphics.SkinnedMeshHandle;
import com.ikalagaming.graphics.SkinnedPart;
import com.ikalagaming.graphics.Skins;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.TextureWrap;
import com.ikalagaming.graphics.graph.Material;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * An imported character in the world: its textures, materials and meshes loaded into graphics, an
 * instance placed, and posed from a clip and proportions on its plugin's {@link PoseScheduler}.
 * Every part's mesh is loaded, so changing which parts show is cheap. Characters shown from one
 * build share their meshes, textures and materials (see {@link SharedParts}). Setters can be called
 * from any thread; the next update picks them up.
 *
 * @author Ches Burks
 */
@Slf4j
public final class ShownCharacter implements AutoCloseable {
    /** How much room to leave around the bones for the skin, in meters. */
    private static final float BOUNDS_MARGIN = 0.4f;

    /**
     * Hands out each character's place in the ticks it is posed on, so characters posed every few
     * ticks don't all land on the same one.
     */
    private static final AtomicInteger PHASES = new AtomicInteger();

    /** The plugin whose graphics context owns what is shown. */
    private final String plugin;

    /**
     * The character shown.
     *
     * @return The character.
     */
    @Getter private final ImportedCharacter character;

    /**
     * The skeleton it is posed with.
     *
     * @return The skeleton.
     */
    @Getter private final Skeleton skeleton;

    /** Poses it, run by the plugin's {@link PoseScheduler}. */
    private final Updater updater;

    /**
     * Held while an update runs, so {@link #close} can wait for one in flight before removing the
     * instance.
     */
    private final ReentrantLock updateLock = new ReentrantLock();

    /** The parts' meshes, textures and materials, maybe shared with other characters. */
    private final LoadedParts loaded;

    /** Who {@link #loaded} came from and goes back to, or null if it is this character's own. */
    private final SharedParts share;

    /** Meshes {@link #replaceVertices} made, which are this character's own to release. */
    private final Set<SkinnedMeshHandle> ownedMeshes = new HashSet<>();

    /** The placed instance. */
    private final SkinnedInstanceHandle instance;

    /** Each part's mesh as drawn, by the part's index: the loaded one or its replacement. */
    private final List<SkinnedMeshHandle> meshes;

    /** The level of detail it is drawn at: 0 for full, more for each of the loaded levels. */
    private int level;

    /** Each part's mask region per vertex, or null; null for no regions at all. */
    private final List<int[]> partRegions;

    /** The parts shown last, by index, which held items are drawn beside. */
    private List<Integer> shownParts = List.of();

    /** Each part's mesh as drawn now, pushed out if it was, for {@link #fingerprint}. */
    private final List<ImportedCharacter.Part> drawnParts;

    /** The hidden regions as last set, for {@link #fingerprint}. */
    private long hiddenRegions;

    /** The tint colors as last set, or null, for {@link #fingerprint}. */
    private float[] tintColors;

    /** The decal as last set, described, for {@link #fingerprint}. */
    private String decalDescription = "none";

    /** The held items as last set, described, for {@link #fingerprint}. */
    private List<String> heldDescriptions = List.of();

    /** The indices of the parts that only cast shadows, unseen by the camera. */
    private Set<Integer> shadowOnlyParts = Set.of();

    /** The held items' parts, drawn after the shown parts. */
    private final List<SkinnedPart> heldParts = new ArrayList<>();

    /** The held items' meshes, released when they change. */
    private final List<SkinnedMeshHandle> heldMeshes = new ArrayList<>();

    /** Materials for held items' files, made once per file. */
    private final Map<ImportedCharacter, List<Material>> heldMaterials = new HashMap<>();

    /** Whether each part shows the decal. */
    private boolean[] partDecals = new boolean[0];

    /** The decal's art, or null for none. */
    private TextureHandle decalArt;

    /** The textures loaded for held items, this character's own. */
    private final List<TextureHandle> textures = new ArrayList<>();

    /** The materials added to the scene's cache for held items, this character's own. */
    private final List<Material> materials = new ArrayList<>();

    /** How fast a character moves before effects shown while moving show, in m/s. */
    private static final float MOVING_SPEED = 0.1f;

    /** Floats per scene vertex: position, normal, tangent, bitangent, texture coordinates. */
    private static final int VERTEX_FLOATS = 14;

    /** The clip playing, or null to stand at rest. */
    private volatile Clip clip;

    /** Plays its actions instead of the clip, or null to play the clip. */
    private volatile Animator animator;

    /** The proportions it is posed with. */
    private volatile Proportions proportions;

    /** Swings its extension chains after each pose, or null to leave them as posed. */
    private volatile SpringChains springs;

    /** Folds, flaps and glides its wings after each pose, before the springs, or null. */
    private volatile WingMotion wings;

    /** Whether the clip's time moves on. */
    private volatile boolean playing = true;

    /** Set to start the clip from the beginning on the next update. */
    private volatile boolean restart;

    /** Whether this was closed; updates stop once it is. */
    private volatile boolean closed;

    /**
     * Guards {@link #position}, {@link #facing} and {@link #scale}, which games change each frame
     * and updates read.
     */
    private final ReentrantLock placementLock = new ReentrantLock();

    /** Where its root stands, changed in place so moving it doesn't allocate. */
    private final Vector3d position;

    /** Which way it faces, changed in place too. */
    private final Quaternionf facing;

    /** How much it is scaled about its root. */
    private float scale = 1;

    /** Its effects, moved with it each pose, or null for none. */
    private volatile CharacterFx fx;

    /**
     * Extra transforms on bones, each in its bone's space at rest, applied after the pose, like an
     * accessory's placement being lined up on its socket bone. Replaced whole, never changed.
     */
    private volatile Adjustments adjustments = Adjustments.NONE;

    /** Floats per bone in {@link #bones}: its head, then its y axis. */
    public static final int BONE_FLOATS = 6;

    /** Guards {@link #bones}, which updates write and editors read. */
    private final ReentrantLock bonesLock = new ReentrantLock();

    /**
     * Guards what the setters change, as they may be called from any thread: the shown parts, their
     * meshes and decal flags, the held items, the decal, the hidden regions and tints, and the
     * loaded textures and materials.
     */
    private final ReentrantLock partsLock = new ReentrantLock();

    /**
     * Each bone as last posed, in model space: its head, then its y axis, which bones point along.
     */
    private final float[] bones;

    /** Whether {@link #bones} holds a pose yet. */
    private boolean bonesPosed;

    /**
     * Load a character and place it, standing at rest until a clip is played.
     *
     * @param plugin The plugin whose graphics context owns it.
     * @param character The character.
     * @param position Where its root stands.
     * @param facing Which way it faces; characters face +Z.
     * @param shown The indices of the parts to show.
     */
    public ShownCharacter(
            @NonNull String plugin,
            @NonNull ImportedCharacter character,
            @NonNull Vector3d position,
            @NonNull Quaternionf facing,
            @NonNull Collection<Integer> shown) {
        this(plugin, character, null, null, null, null, position, facing, shown);
    }

    /**
     * Load a character with mask regions on its parts, which {@link #setHiddenRegions} hides, and
     * its images decoded already (see {@link DecodedImage#all}), so the render thread only loads
     * them, and place it, standing at rest until a clip is played.
     *
     * @param plugin The plugin whose graphics context owns it.
     * @param character The character.
     * @param regions Each part's mask region per vertex, or null for a part never hidden; null for
     *     no regions at all.
     * @param channels For each part, the tint slot each tint mask channel (r, g, b, a) takes, or -1
     *     for none; null for no tinting. See {@link PartMaterials#tintSlots}.
     * @param fallbacks For each part, the color each tint mask channel shows while its tint slot is
     *     unset, see {@link SkinnedPart#fallbacks()}; null for white.
     * @param decoded The character's images decoded, by index; null to decode them here.
     * @param position Where its root stands.
     * @param facing Which way it faces; characters face +Z.
     * @param shown The indices of the parts to show.
     */
    public ShownCharacter(
            @NonNull String plugin,
            @NonNull ImportedCharacter character,
            List<int[]> regions,
            List<int[]> channels,
            List<int[]> fallbacks,
            List<DecodedImage> decoded,
            @NonNull Vector3d position,
            @NonNull Quaternionf facing,
            @NonNull Collection<Integer> shown) {
        this(
                plugin,
                character,
                regions,
                channels,
                fallbacks,
                decoded,
                null,
                CharacterLevels.Levels.NONE,
                position,
                facing,
                shown);
    }

    /**
     * Load a character as {@link #ShownCharacter(String, ImportedCharacter, List, List, List, List,
     * Vector3d, Quaternionf, Collection)} does, using the parts another character shown from the
     * same build loaded, if one still shows (see {@link CharacterBuilds.Built#share()}), and with
     * reduced levels of detail it is drawn at when small on screen (see {@link CharacterLevels}).
     *
     * @param plugin The plugin whose graphics context owns it.
     * @param character The character.
     * @param regions Each part's mask region per vertex, or null for a part never hidden; null for
     *     no regions at all.
     * @param channels For each part, the tint slot each tint mask channel takes, or -1 for none;
     *     null for no tinting.
     * @param fallbacks For each part, the color each tint mask channel shows while its tint slot is
     *     unset; null for white.
     * @param decoded The character's images decoded, by index; null to decode them here.
     * @param share Shares the loaded parts between characters made from the same arguments, or null
     *     to load them for this one alone.
     * @param levels Its levels of detail, {@link CharacterLevels.Levels#NONE} to always draw it in
     *     full.
     * @param position Where its root stands.
     * @param facing Which way it faces; characters face +Z.
     * @param shown The indices of the parts to show.
     */
    public ShownCharacter(
            @NonNull String plugin,
            @NonNull ImportedCharacter character,
            List<int[]> regions,
            List<int[]> channels,
            List<int[]> fallbacks,
            List<DecodedImage> decoded,
            SharedParts share,
            CharacterLevels.@NonNull Levels levels,
            @NonNull Vector3d position,
            @NonNull Quaternionf facing,
            @NonNull Collection<Integer> shown) {
        this.plugin = plugin;
        this.character = character;
        drawnParts = new ArrayList<>(character.parts());
        partRegions = regions;
        this.position = new Vector3d(position);
        this.facing = new Quaternionf(facing);
        skeleton = character.skeleton();
        bones = new float[skeleton.size() * BONE_FLOATS];
        proportions = Proportions.neutral(skeleton);
        Skins skins = GraphicsManager.forPlugin(plugin).skins();

        this.share = share;
        loaded =
                share == null
                        ? LoadedParts.load(
                                plugin, character, regions, channels, fallbacks, decoded, levels)
                        : share.acquire(
                                plugin,
                                () ->
                                        LoadedParts.load(
                                                plugin, character, regions, channels, fallbacks,
                                                decoded, levels));
        meshes = new ArrayList<>(loaded.meshes);
        instance = skins.place(skeleton.size(), position, facing, 1);
        try {
            showParts(shown);
        } catch (RuntimeException e) {
            skins.remove(instance);
            giveBack();
            throw e;
        }

        updater = new Updater(skins);
        PoseScheduler.add(plugin, updater);
    }

    /**
     * How long posing all of a plugin's shown characters once takes on their thread, for measuring.
     *
     * @param plugin The plugin.
     * @return The time in milliseconds, smoothed over the last few dozen updates; 0 if none are
     *     shown.
     */
    public static double poseMillis(@NonNull String plugin) {
        return PoseScheduler.tickMillis(plugin);
    }

    /**
     * Show only some parts.
     *
     * @param shown The indices of the parts to show.
     */
    public void showParts(@NonNull Collection<Integer> shown) {
        partsLock.lock();
        try {
            shownParts = List.copyOf(shown);
            sendParts();
        } finally {
            partsLock.unlock();
        }
    }

    /**
     * Have some parts only cast shadows, left out of what the camera sees, like a first-person
     * player's own head (see {@link CharacterBuilds#partsOnSlot}). The rest are seen again.
     *
     * @param parts The indices of the parts.
     */
    public void setShadowOnly(@NonNull Collection<Integer> parts) {
        partsLock.lock();
        try {
            Set<Integer> chosen = Set.copyOf(parts);
            if (!chosen.equals(shadowOnlyParts)) {
                shadowOnlyParts = chosen;
                sendParts();
            }
        } finally {
            partsLock.unlock();
        }
    }

    /**
     * Draw it at another level of detail.
     *
     * @param newLevel The level, 0 for full detail, up to how many levels it has; the far level
     *     last.
     */
    private void setLevel(int newLevel) {
        partsLock.lock();
        try {
            if (newLevel != level) {
                level = newLevel;
                sendParts();
            }
        } finally {
            partsLock.unlock();
        }
    }

    /**
     * The level of detail it is drawn at, for measuring.
     *
     * @return 0 for full detail, more for each coarser level, the far level last.
     */
    public int level() {
        partsLock.lock();
        try {
            return level;
        } finally {
            partsLock.unlock();
        }
    }

    /** Give graphics the shown parts and the held items, or at the far level its one mesh. */
    private void sendParts() {
        List<SkinnedPart> parts = new ArrayList<>();
        if (loaded.far != null && level > loaded.levelMeshes.size()) {
            // One draw: no held items or decals this small
            parts.add(loaded.far);
            GraphicsManager.forPlugin(plugin).skins().setParts(instance, parts);
            return;
        }
        // A part replaced since loading has no reduced levels of its own, so it stays in full
        final List<SkinnedMeshHandle> levelMeshes =
                level == 0 ? meshes : loaded.levelMeshes.get(level - 1);
        for (int index : shownParts) {
            final SkinnedMeshHandle mesh =
                    ownedMeshes.contains(meshes.get(index))
                            ? meshes.get(index)
                            : levelMeshes.get(index);
            parts.add(
                    new SkinnedPart(
                            mesh,
                            loaded.partMaterials.get(index),
                            loaded.partMasks.get(index),
                            loaded.partSlots.get(index),
                            loaded.partFallbacks.get(index),
                            index < partDecals.length && partDecals[index],
                            shadowOnlyParts.contains(index)));
        }
        parts.addAll(heldParts);
        GraphicsManager.forPlugin(plugin).skins().setParts(instance, parts);
    }

    /**
     * Draw one of the character's parts with other vertices, as many as it has, keeping its
     * triangles, skin, material and regions: a layer pushed out over bulky body parts (see {@link
     * PartForms}).
     *
     * @param index The part's index.
     * @param moved The part with its new vertices and bounds.
     */
    public void replaceVertices(int index, ImportedCharacter.@NonNull Part moved) {
        partsLock.lock();
        try {
            Skins skins = GraphicsManager.forPlugin(plugin).skins();
            SkinnedMeshHandle old = meshes.get(index);
            SkinnedMeshHandle made =
                    skins.registerMesh(
                            moved.vertices(),
                            moved.joints(),
                            moved.weights(),
                            partRegions == null ? null : partRegions.get(index),
                            moved.indices(),
                            moved.min(),
                            moved.max());
            ownedMeshes.add(made);
            meshes.set(index, made);
            drawnParts.set(index, moved);
            sendParts();
            // A loaded mesh may be drawn by other characters too, so only its own replacements go
            if (ownedMeshes.remove(old)) {
                skins.releaseMesh(old);
            }
        } finally {
            partsLock.unlock();
        }
    }

    /**
     * Show a decal, projected through a box fixed to the character at rest onto the parts that show
     * it (see {@link #setDecalParts}), or none.
     *
     * @param art The art, a mask: red takes the first color, green the second, alpha covers; or
     *     null for no decal.
     * @param restToBox The matrix from rest space into the decal's box, see {@link
     *     CharacterDecals#restToBox}.
     * @param slotA The tint slot the first color takes, or -1 for its fallback.
     * @param slotB The tint slot the second color takes, or -1.
     * @param fallbackA The first color while its slot is unset, packed as {@link SkinnedPart#pack}
     *     packs.
     * @param fallbackB The second color while its slot is unset.
     */
    public void setDecal(
            ImportedCharacter.ImageData art,
            Matrix4fc restToBox,
            int slotA,
            int slotB,
            int fallbackA,
            int fallbackB) {
        partsLock.lock();
        try {
            decalDescription =
                    CharacterFingerprint.decal(art, restToBox, slotA, slotB, fallbackA, fallbackB);
            var graphics = GraphicsManager.forPlugin(plugin);
            TextureHandle old = decalArt;
            decalArt =
                    art == null || restToBox == null
                            ? null
                            : DecodedImage.load(
                                    graphics.textures(),
                                    DecodedImage.of(art),
                                    Format.R8G8B8A8_UNORM,
                                    TextureWrap.CLAMP);
            graphics.skins()
                    .setDecal(
                            instance,
                            decalArt == null
                                    ? null
                                    : new SkinnedDecal(
                                            decalArt, restToBox, slotA, slotB, fallbackA,
                                            fallbackB));
            if (old != null) {
                graphics.textures().release(old);
            }
        } finally {
            partsLock.unlock();
        }
    }

    /**
     * Change which parts show the decal.
     *
     * @param showing Whether each part shows it, by part index; parts past the end don't.
     */
    public void setDecalParts(boolean @NonNull [] showing) {
        partsLock.lock();
        try {
            partDecals = showing.clone();
            sendParts();
        } finally {
            partsLock.unlock();
        }
    }

    /**
     * A mesh held in a socket: a part of another file, all of whose vertices follow one bone.
     *
     * @param source The file it is from, like the weapons.
     * @param part The part's index in the file.
     * @param bone The bone it follows, in this character's skeleton.
     * @param attach Where it sits in the bone's space.
     */
    public record HeldMesh(
            @NonNull ImportedCharacter source, int part, int bone, @NonNull Matrix4fc attach) {}

    /**
     * Change the held items, drawn with the shown parts. Each mesh is moved to its bone's rest and
     * weighted to it alone, so it follows the bone as the character is posed.
     *
     * @param held The held meshes.
     */
    public void setHeld(@NonNull List<HeldMesh> held) {
        partsLock.lock();
        try {
            heldDescriptions = held.stream().map(CharacterFingerprint::held).sorted().toList();
            var graphics = GraphicsManager.forPlugin(plugin);
            Skins skins = graphics.skins();
            List<SkinnedMeshHandle> old = new ArrayList<>(heldMeshes);
            heldMeshes.clear();
            heldParts.clear();
            Matrix4f place = new Matrix4f();
            for (HeldMesh mesh : held) {
                ImportedCharacter.Part part = mesh.source().parts().get(mesh.part());
                skeleton.inverseBind(mesh.bone(), place).invert().mul(mesh.attach());
                float[] vertices = part.vertices().clone();
                Vector3f min = new Vector3f(Float.POSITIVE_INFINITY);
                Vector3f max = new Vector3f(Float.NEGATIVE_INFINITY);
                Vector3f scratch = new Vector3f();
                for (int v = 0; v < vertices.length; v += VERTEX_FLOATS) {
                    place.transformPosition(
                            scratch.set(vertices[v], vertices[v + 1], vertices[v + 2]));
                    vertices[v] = scratch.x;
                    vertices[v + 1] = scratch.y;
                    vertices[v + 2] = scratch.z;
                    min.min(scratch);
                    max.max(scratch);
                    // Normal, tangent and bitangent turn with it
                    for (int d = 3; d < 12; d += 3) {
                        place.transformDirection(
                                        scratch.set(
                                                vertices[v + d],
                                                vertices[v + d + 1],
                                                vertices[v + d + 2]))
                                .normalize();
                        vertices[v + d] = scratch.x;
                        vertices[v + d + 1] = scratch.y;
                        vertices[v + d + 2] = scratch.z;
                    }
                }
                int count = vertices.length / VERTEX_FLOATS;
                int[] joints = new int[count * 4];
                float[] weights = new float[count * 4];
                for (int v = 0; v < count; ++v) {
                    joints[v * 4] = mesh.bone();
                    weights[v * 4] = 1;
                }
                SkinnedMeshHandle handle =
                        skins.registerMesh(
                                vertices, joints, weights, null, part.indices(), min, max);
                heldMeshes.add(handle);
                List<Material> fileMaterials = heldMaterials(mesh.source());
                Material material =
                        part.material() >= 0 && part.material() < fileMaterials.size()
                                ? fileMaterials.get(part.material())
                                : null;
                heldParts.add(new SkinnedPart(handle, material, null, SkinnedPart.NO_TINT));
            }
            sendParts();
            old.forEach(skins::releaseMesh);
        } finally {
            partsLock.unlock();
        }
    }

    /**
     * The materials of a held item's file, made the first time.
     *
     * @param source The file.
     * @return Its materials, by index.
     */
    private List<Material> heldMaterials(ImportedCharacter source) {
        return heldMaterials.computeIfAbsent(
                source,
                file -> {
                    var graphics = GraphicsManager.forPlugin(plugin);
                    List<TextureHandle> images = new ArrayList<>();
                    for (ImportedCharacter.ImageData image : file.images()) {
                        TextureHandle texture =
                                DecodedImage.load(
                                        graphics.textures(),
                                        DecodedImage.of(image),
                                        Format.R8G8B8A8_SRGB,
                                        TextureWrap.REPEAT);
                        images.add(texture);
                        if (texture != null) {
                            textures.add(texture);
                        }
                    }
                    List<Material> made = new ArrayList<>();
                    for (ImportedCharacter.MaterialData data : file.materials()) {
                        Material material = PartMaterials.material(data, images);
                        GraphicsManager.getScene().getMaterialCache().addMaterial(material);
                        materials.add(material);
                        made.add(material);
                    }
                    return made;
                });
    }

    /**
     * Hide mask regions of the parts, like the body under armor.
     *
     * @param hidden One bit per region, set to hide it.
     */
    public void setHiddenRegions(long hidden) {
        partsLock.lock();
        try {
            hiddenRegions = hidden;
            GraphicsManager.forPlugin(plugin).skins().setHiddenRegions(instance, hidden);
        } finally {
            partsLock.unlock();
        }
    }

    /**
     * Whether a part takes tint colors at all, see {@link PartMaterials#tintSlots}.
     *
     * @param part The part's index.
     * @return True if some channel of it is tinted.
     */
    public boolean isTinted(int part) {
        return loaded.partSlots.get(part) != SkinnedPart.NO_TINT;
    }

    /**
     * Change the tint colors, one per palette channel in the order the parts' channels number them,
     * up to {@value Skins#TINT_SLOTS}.
     *
     * @param colors sRGB colors, three floats from 0 to 1 per channel; white changes nothing.
     */
    public void setTints(float @NonNull [] colors) {
        partsLock.lock();
        try {
            tintColors = colors.clone();
            GraphicsManager.forPlugin(plugin).skins().setTints(instance, colors);
        } finally {
            partsLock.unlock();
        }
    }

    /**
     * Play a clip from its start.
     *
     * @param clipData The clip, or null to stand at rest.
     */
    public void play(ImportedCharacter.ClipData clipData) {
        clip = clipData == null ? null : clipData.bind(skeleton);
        restart = true;
    }

    /**
     * Play actions through an animator instead of a single clip.
     *
     * @param newAnimator The animator, for this character's skeleton, or null to go back to the
     *     clip.
     */
    public void setAnimator(Animator newAnimator) {
        if (newAnimator != null) {
            newAnimator.setListener(
                    event -> {
                        CharacterFx effects = fx;
                        if (effects != null) {
                            effects.event(event);
                        }
                    });
        }
        animator = newAnimator;
    }

    /**
     * Stop or start the clip's time, keeping where it is.
     *
     * @param play Whether time moves on.
     */
    public void setPlaying(boolean play) {
        playing = play;
    }

    /**
     * Swing extension chains, like a cape or tail, on their springs after each pose. Only the
     * timer's thread uses them from then on.
     *
     * @param newSprings The chains, for this character's skeleton, or null to leave the chains as
     *     the clips pose them.
     */
    public void setSprings(SpringChains newSprings) {
        springs = newSprings;
    }

    /**
     * Fold, flap or glide its wings after each pose, before any springs swing them. Only the
     * timer's thread updates them from then on; their state can change from any thread.
     *
     * @param newWings The wings, for this character's skeleton, or null to leave the wings as the
     *     clips pose them.
     */
    public void setWings(WingMotion newWings) {
        wings = newWings;
    }

    /**
     * Change the proportions it is posed with.
     *
     * @param newProportions The proportions, for this character's skeleton.
     */
    public void setProportions(@NonNull Proportions newProportions) {
        proportions = newProportions;
    }

    /**
     * Give it effects, which follow its bones from the next pose on. Its earlier effects are
     * stopped.
     *
     * @param newFx The effects, or null for none.
     */
    public void setFx(CharacterFx newFx) {
        CharacterFx old = fx;
        fx = newFx;
        if (old != null && old != newFx) {
            old.close();
        }
    }

    /**
     * Copy each bone as last posed, after the wings and springs, for debug views.
     *
     * @param out Where to put them, {@value #BONE_FLOATS} floats a bone in model space: its head,
     *     then its y axis, which bones point along.
     * @return False if it hasn't been posed yet, leaving out alone.
     */
    public boolean posedBones(float @NonNull [] out) {
        bonesLock.lock();
        try {
            if (!bonesPosed) {
                return false;
            }
            System.arraycopy(bones, 0, out, 0, Math.min(out.length, bones.length));
            return true;
        } finally {
            bonesLock.unlock();
        }
    }

    /**
     * Where its root stands.
     *
     * @param out Where to put it.
     * @return out.
     */
    public Vector3d position(@NonNull Vector3d out) {
        placementLock.lock();
        try {
            return out.set(position);
        } finally {
            placementLock.unlock();
        }
    }

    /**
     * Which way it faces; characters face +Z.
     *
     * @param out Where to put the turn.
     * @return out.
     */
    public Quaternionf facing(@NonNull Quaternionf out) {
        placementLock.lock();
        try {
            return out.set(facing);
        } finally {
            placementLock.unlock();
        }
    }

    /**
     * Move the character, as a game does each frame for the entity it draws. Its effects follow
     * from the next pose.
     *
     * @param newPosition Where its root stands now.
     * @param newFacing Which way it faces now; characters face +Z.
     */
    public void moveTo(@NonNull Vector3dc newPosition, @NonNull Quaternionfc newFacing) {
        placementLock.lock();
        try {
            position.set(newPosition);
            facing.set(newFacing);
        } finally {
            placementLock.unlock();
        }
        GraphicsManager.forPlugin(plugin)
                .skins()
                .transform(instance, newPosition, newFacing, Float.NaN);
    }

    /**
     * What the character draws, at rest in its own space, to compare two ways of building the same
     * design; see {@link CharacterFingerprint}. Shadow-only parts count as shown, and the scale and
     * where it stands don't count.
     *
     * @return The description, one line.
     */
    public String fingerprint() {
        partsLock.lock();
        try {
            return CharacterFingerprint.of(
                    character,
                    drawnParts,
                    shownParts,
                    partRegions,
                    hiddenRegions,
                    loaded.partSlots,
                    loaded.partFallbacks,
                    partDecals,
                    tintColors,
                    decalDescription,
                    skeleton,
                    proportions,
                    heldDescriptions,
                    fx == null ? List.of() : fx.describe());
        } finally {
            partsLock.unlock();
        }
    }

    /**
     * Scale the character uniformly about its root, as a game does to fit a character to the size
     * its entity has.
     *
     * @param newScale The scale, 1 for as built.
     */
    public void setScale(float newScale) {
        placementLock.lock();
        try {
            scale = newScale;
        } finally {
            placementLock.unlock();
        }
        GraphicsManager.forPlugin(plugin).skins().transform(instance, null, null, newScale);
    }

    /**
     * Move what is weighted to a bone by an extra transform in the bone's space at rest, on top of
     * the pose, until it is changed again. Editors preview an accessory's placement this way
     * without rebuilding its mesh.
     *
     * @param bone The bone's index.
     * @param adjustment The transform, or null for none.
     */
    public void setAdjustment(int bone, Matrix4fc adjustment) {
        adjustments = adjustments.with(bone, adjustment);
    }

    /**
     * Extra transforms on bones, kept as arrays so posing reads them without allocating. Never
     * changed once made, as the scheduler's thread reads them.
     *
     * @param bones The bones moved.
     * @param moves Each one's transform, in its space at rest.
     */
    private record Adjustments(int[] bones, Matrix4fc[] moves) {
        /** Nothing moved. */
        static final Adjustments NONE = new Adjustments(new int[0], new Matrix4fc[0]);

        /**
         * These with one bone's changed.
         *
         * @param bone The bone.
         * @param move Its transform, which is copied, or null for none.
         * @return The adjustments.
         */
        Adjustments with(int bone, Matrix4fc move) {
            final Map<Integer, Matrix4fc> changed = new LinkedHashMap<>();
            for (int i = 0; i < bones.length; ++i) {
                changed.put(bones[i], moves[i]);
            }
            if (move == null) {
                changed.remove(bone);
            } else {
                changed.put(bone, new Matrix4f(move));
            }
            return new Adjustments(
                    changed.keySet().stream().mapToInt(Integer::intValue).toArray(),
                    changed.values().toArray(new Matrix4fc[0]));
        }
    }

    /** Poses the character on the scheduler's thread, which alone touches the pose and solver. */
    private final class Updater implements Runnable {
        /** The skins API. */
        private final Skins skins;

        /** The pose. */
        private final Pose pose = new Pose(skeleton);

        /** Solves the pose. */
        private final PoseSolver solver = new PoseSolver(skeleton);

        /** The skinning matrices. */
        private final float[] palette = new float[skeleton.size() * Skeleton.MATRIX_FLOATS];

        /** The bounds' minimum corner. */
        private final Vector3f min = new Vector3f();

        /** The bounds' maximum corner. */
        private final Vector3f max = new Vector3f();

        /** Scratch for a bone's position. */
        private final Vector3f bone = new Vector3f();

        /** Scratch for an adjusted bone's skinning matrix. */
        private final Matrix4f adjusted = new Matrix4f();

        /** Scratch for a bone's inverse bind matrix. */
        private final Matrix4f unbind = new Matrix4f();

        /** How far into the clip, in seconds. */
        private float time;

        /** When the last update ran, in nanoseconds. */
        private long last = System.nanoTime();

        /** Scratch for a bone's y axis. */
        private final Vector3f axis = new Vector3f();

        /** Scratch for where its root stands. */
        private final Vector3d stands = new Vector3d();

        /** Scratch for which way it faces. */
        private final Quaternionf faces = new Quaternionf();

        /** Its place in the ticks, see {@link #PHASES}. */
        private final int phase = PHASES.getAndIncrement();

        /** Ticks run so far. */
        private int ticked;

        /** How many ticks apart it is posed, from how the camera last saw it. */
        private int ticks = 1;

        /** Whether its springs swing, from how the camera last saw it. */
        private boolean swing = true;

        /** Whether its springs swung last pose, so they start over when they swing again. */
        private boolean swung = true;

        /**
         * Set up the updates.
         *
         * @param skins The skins API.
         */
        Updater(Skins skins) {
            this.skins = skins;
        }

        /** Copy the bones as posed now for {@link #posedBones}. */
        private void publishBones() {
            bonesLock.lock();
            try {
                for (int b = 0; b < skeleton.size(); ++b) {
                    Matrix4fc model = solver.model(b);
                    int at = b * BONE_FLOATS;
                    model.getTranslation(bone);
                    model.getColumn(1, axis).normalize();
                    bones[at] = bone.x;
                    bones[at + 1] = bone.y;
                    bones[at + 2] = bone.z;
                    bones[at + 3] = axis.x;
                    bones[at + 4] = axis.y;
                    bones[at + 5] = axis.z;
                }
                bonesPosed = true;
            } finally {
                bonesLock.unlock();
            }
        }

        @Override
        public void run() {
            updateLock.lock();
            try {
                if (!closed && Math.floorMod(ticked++ + phase, ticks) == 0) {
                    update();
                    final boolean seen = skins.isSeen(instance);
                    final float distance = skins.viewDistance(instance);
                    ticks = PoseDetail.ticks(seen, distance);
                    swing = PoseDetail.springs(seen, distance);
                    final int levels = loaded.levelCount();
                    if (levels > 0) {
                        setLevel(
                                CharacterLevels.choose(
                                        level(), skins.screenSize(instance), levels));
                    }
                }
            } catch (RuntimeException e) {
                log.warn("The shown character {} stopped updating", character.name(), e);
                throw e;
            } finally {
                updateLock.unlock();
            }
        }

        /** Pose it once. */
        private void update() {
            long now = System.nanoTime();
            float passed = playing ? (now - last) / 1e9f : 0;
            if (restart) {
                restart = false;
                time = 0;
            } else {
                time += passed;
            }
            last = now;
            final Clip playingClip = clip;
            final Animator actions = animator;
            final Proportions current = proportions;
            if (actions != null) {
                actions.update(passed, pose);
            } else {
                pose.reset();
                if (playingClip != null) {
                    playingClip.sample(time, pose);
                }
            }
            solver.solve(pose, current);
            final WingMotion flapping = wings;
            if (flapping != null) {
                if (actions != null) {
                    flapping.follow(actions.speed(), actions.actionName());
                }
                flapping.update(passed, solver);
            }
            final SpringChains swinging = springs;
            if (swinging != null && swing) {
                if (!swung) {
                    // Their last places are from before they stopped
                    swinging.reset();
                }
                swinging.update(passed, solver, actions == null ? 0 : actions.speed());
            }
            swung = swing;
            publishBones();
            solver.writePalette(current, palette, 0);
            final Adjustments moved = adjustments;
            for (int i = 0; i < moved.bones().length; ++i) {
                final int b = moved.bones()[i];
                // Bone space at rest is the inverse bind's output, so the adjustment goes
                // between the bone's pose and its inverse bind
                adjusted.set(solver.model(b))
                        .mul(moved.moves()[i])
                        .mul(skeleton.inverseBind(b, unbind))
                        .get(palette, b * Skeleton.MATRIX_FLOATS);
            }
            min.set(Float.POSITIVE_INFINITY);
            max.set(Float.NEGATIVE_INFINITY);
            for (int b = 0; b < skeleton.size(); ++b) {
                solver.model(b).getTranslation(bone);
                min.min(bone);
                max.max(bone);
            }
            min.sub(BOUNDS_MARGIN, BOUNDS_MARGIN, BOUNDS_MARGIN);
            max.add(BOUNDS_MARGIN, BOUNDS_MARGIN, BOUNDS_MARGIN);
            skins.setPose(instance, palette, 0, min, max);
            final CharacterFx effects = fx;
            if (effects != null) {
                if (actions != null) {
                    effects.setState(FxUse.MOVING, actions.speed() > MOVING_SPEED);
                    effects.setState(FxUse.ACTING, actions.actionName() != null);
                }
                final float size;
                placementLock.lock();
                try {
                    position.get(stands);
                    faces.set(facing);
                    size = scale;
                } finally {
                    placementLock.unlock();
                }
                effects.update(solver, stands, faces, size);
            }
        }
    }

    /** Stop posing it and remove it from the world, releasing what it loaded. */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        PoseScheduler.remove(plugin, updater);
        // So an update in flight doesn't pose the instance after it is removed
        updateLock.lock();
        updateLock.unlock();
        setFx(null);
        var graphics = GraphicsManager.forPlugin(plugin);
        if (graphics.isClosed()) {
            // Nothing is left to release, but the share still counts this character
            giveBack();
            return;
        }
        Skins skins = graphics.skins();
        partsLock.lock();
        try {
            skins.remove(instance);
            heldMeshes.forEach(skins::releaseMesh);
            if (decalArt != null) {
                graphics.textures().release(decalArt);
            }
            textures.forEach(graphics.textures()::release);
            materials.forEach(GraphicsManager.getScene().getMaterialCache()::removeMaterial);
            ownedMeshes.forEach(skins::releaseMesh);
            giveBack();
        } finally {
            partsLock.unlock();
        }
    }

    /** Give the loaded parts back to the share, or release them if they are this one's own. */
    private void giveBack() {
        if (share == null) {
            loaded.release();
        } else {
            share.release(loaded);
        }
    }
}
