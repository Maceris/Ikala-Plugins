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
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.SkinnedDecal;
import com.ikalagaming.graphics.SkinnedInstanceHandle;
import com.ikalagaming.graphics.SkinnedMeshHandle;
import com.ikalagaming.graphics.SkinnedPart;
import com.ikalagaming.graphics.Skins;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.TextureWrap;
import com.ikalagaming.graphics.Textures;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.scene.LightUnits;
import com.ikalagaming.plugins.PluginThreads;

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

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

/**
 * An imported character in the world: its textures, materials and meshes loaded into graphics, an
 * instance placed, and a timer posing it from a clip and proportions. Every part's mesh is loaded,
 * so changing which parts show is cheap. Setters can be called from any thread; the next update
 * picks them up.
 *
 * @author Ches Burks
 */
@Slf4j
public final class ShownCharacter implements AutoCloseable {
    /** Updates per second. */
    private static final int RATE = 60;

    /** What the timer's thread is named after its plugin's name. */
    private static final String TIMER_NAME = "shown-character";

    /** The widest or tallest image a character may use, in pixels. */
    static final int MAX_IMAGE_SIDE = 16_384;

    /**
     * The most pixels an image a character uses may have, 2^26 (8192 x 8192), so its RGBA copy
     * stays under 256 MB and its size in bytes fits an int.
     */
    static final long MAX_IMAGE_PIXELS = 1L << 26;

    /** How much room to leave around the bones for the skin, in meters. */
    private static final float BOUNDS_MARGIN = 0.4f;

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

    /** Runs the updates. */
    private final ScheduledExecutorService timer;

    /** The placed instance. */
    private final SkinnedInstanceHandle instance;

    /** Each part's mesh, by the part's index. */
    private final List<SkinnedMeshHandle> meshes = new ArrayList<>();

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

    /** Each part's material, by the part's index, or null. */
    private final List<Material> partMaterials = new ArrayList<>();

    /** Each part's tint mask, by the part's index, or null. */
    private final List<TextureHandle> partMasks = new ArrayList<>();

    /** Which tint slot each part's mask channels take, packed, by the part's index. */
    private final List<Integer> partSlots = new ArrayList<>();

    /**
     * Each part's colors for its tint mask channels while their palette channels are uncolored, see
     * {@link SkinnedPart#fallbacks}.
     */
    private final List<int[]> partFallbacks = new ArrayList<>();

    /** Whether each part shows the decal. */
    private boolean[] partDecals = new boolean[0];

    /** The decal's art, or null for none. */
    private TextureHandle decalArt;

    /** The loaded textures. */
    private final List<TextureHandle> textures = new ArrayList<>();

    /** The materials added to the scene's cache. */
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

    /** Whether this was closed. */
    private boolean closed;

    /**
     * Where its root stands and which way it faces, replaced whole when it moves.
     *
     * @param position Where its root stands.
     * @param facing Which way it faces.
     */
    private record Placement(Vector3dc position, Quaternionfc facing, float scale) {}

    /** Where it stands, read by the updater thread. */
    private volatile Placement placement;

    /** Its effects, moved with it each pose, or null for none. */
    private volatile CharacterFx fx;

    /**
     * Extra transforms on bones, each in its bone's space at rest, applied after the pose, like an
     * accessory's placement being lined up on its socket bone. Replaced whole, never changed.
     */
    private volatile Map<Integer, Matrix4fc> adjustments = Map.of();

    /** Floats per bone in {@link #bones}: its head, then its y axis. */
    public static final int BONE_FLOATS = 6;

    /** Guards {@link #bones}, which the timer writes and editors read. */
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
        this(plugin, character, null, null, null, position, facing, shown);
    }

    /**
     * An image decoded to RGBA pixels, ready to load as a texture: decoding is slow, so it is done
     * off the render thread (see {@link #decodeImages}).
     *
     * @param pixels Its pixels, four bytes each, rows from the top; direct, as uploads read it
     *     natively. Loading reads a duplicate, so one decoding can load more than once.
     * @param width Its width in pixels.
     * @param height Its height in pixels.
     */
    public record DecodedImage(@NonNull ByteBuffer pixels, int width, int height) {}

    /**
     * Decode a character's images, from any thread, for {@link #ShownCharacter(String,
     * ImportedCharacter, List, List, List, List, Vector3d, Quaternionf, Collection)} to load.
     *
     * @param character The character.
     * @return Its images decoded, by index, null for any that can't be.
     */
    public static List<DecodedImage> decodeImages(@NonNull ImportedCharacter character) {
        List<DecodedImage> decoded = new ArrayList<>(character.images().size());
        for (ImportedCharacter.ImageData image : character.images()) {
            decoded.add(decodePixels(image));
        }
        return decoded;
    }

    /**
     * Load a character with mask regions on its parts, which {@link #setHiddenRegions} hides, and
     * place it, standing at rest until a clip is played.
     *
     * @param plugin The plugin whose graphics context owns it.
     * @param character The character.
     * @param regions Each part's mask region per vertex, or null for a part never hidden; null for
     *     no regions at all.
     * @param channels For each part, the tint slot each tint mask channel (r, g, b, a) takes, or -1
     *     for none; null for no tinting. See {@link #tintSlots}.
     * @param fallbacks For each part, the color each tint mask channel shows while its tint slot is
     *     unset, see {@link SkinnedPart#fallbacks}; null for white.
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
            @NonNull Vector3d position,
            @NonNull Quaternionf facing,
            @NonNull Collection<Integer> shown) {
        this(plugin, character, regions, channels, fallbacks, null, position, facing, shown);
    }

    /**
     * Load a character as {@link #ShownCharacter(String, ImportedCharacter, List, List, List,
     * Vector3d, Quaternionf, Collection)} does, its images decoded already (see {@link
     * #decodeImages}), so the render thread only loads them.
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
        this.plugin = plugin;
        this.character = character;
        drawnParts = new ArrayList<>(character.parts());
        partRegions = regions;
        placement = new Placement(new Vector3d(position), new Quaternionf(facing), 1);
        skeleton = character.skeleton();
        bones = new float[skeleton.size() * BONE_FLOATS];
        proportions = Proportions.neutral(skeleton);
        var graphics = GraphicsManager.forPlugin(plugin);
        Skins skins = graphics.skins();

        try {
            loadParts(character, regions, channels, fallbacks, decoded, graphics, skins);
        } catch (RuntimeException e) {
            // Nothing else holds what was made, so release it before passing the failure on
            releaseLoaded(graphics, skins);
            throw e;
        }
        instance = skins.place(skeleton.size(), position, facing, 1);
        try {
            showParts(shown);
        } catch (RuntimeException e) {
            skins.remove(instance);
            releaseLoaded(graphics, skins);
            throw e;
        }

        // Owned by the plugin, so it stops when the plugin unloads even if this is never closed
        timer = PluginThreads.scheduled(plugin, TIMER_NAME);
        timer.scheduleAtFixedRate(new Updater(skins), 0, 1000 / RATE, TimeUnit.MILLISECONDS);
    }

    /**
     * Load a character's images, materials and meshes into {@link #textures}, {@link #materials},
     * {@link #meshes} and the parts' lists, for the constructor.
     *
     * @param character The character.
     * @param regions Each part's mask region per vertex, or null; see the constructor.
     * @param channels For each part, the tint slot each tint mask channel takes, or null.
     * @param fallbacks For each part, the color each tint mask channel shows unset, or null.
     * @param decoded The character's images decoded, by index, or null to decode them here.
     * @param graphics The graphics context.
     * @param skins Its skins.
     */
    private void loadParts(
            ImportedCharacter character,
            List<int[]> regions,
            List<int[]> channels,
            List<int[]> fallbacks,
            List<DecodedImage> decoded,
            GraphicsContext graphics,
            Skins skins) {
        // Tint masks, normal maps and ORM images hold data, not colors, so they load linear
        Set<Integer> linearImages = new HashSet<>();
        for (ImportedCharacter.MaterialData data : character.materials()) {
            linearImages.addAll(data.linearImages());
        }
        List<TextureHandle> imageTextures = new ArrayList<>();
        for (int i = 0; i < character.images().size(); ++i) {
            ImportedCharacter.ImageData image = character.images().get(i);
            DecodedImage pixels =
                    decoded != null && i < decoded.size() ? decoded.get(i) : decodePixels(image);
            TextureHandle texture =
                    load(
                            graphics.textures(),
                            pixels,
                            linearImages.contains(i) ? Format.R8G8B8A8_UNORM : Format.R8G8B8A8_SRGB,
                            TextureWrap.REPEAT);
            imageTextures.add(texture);
            if (texture != null) {
                textures.add(texture);
            }
        }
        // Parts share their file's materials; colors come from the instance's tints
        List<Material> byIndex = new ArrayList<>();
        for (ImportedCharacter.MaterialData data : character.materials()) {
            Material material = material(data, imageTextures);
            GraphicsManager.getScene().getMaterialCache().addMaterial(material);
            materials.add(material);
            byIndex.add(material);
        }
        for (int p = 0; p < character.parts().size(); ++p) {
            ImportedCharacter.Part part = character.parts().get(p);
            meshes.add(
                    skins.registerMesh(
                            part.vertices(),
                            part.joints(),
                            part.weights(),
                            regions == null ? null : regions.get(p),
                            part.indices(),
                            part.min(),
                            part.max()));
            boolean known = part.material() >= 0 && part.material() < byIndex.size();
            Material material = known ? byIndex.get(part.material()) : null;
            int maskImage = known ? character.materials().get(part.material()).tintMask() : -1;
            TextureHandle mask =
                    maskImage >= 0 && maskImage < imageTextures.size()
                            ? imageTextures.get(maskImage)
                            : null;
            partMaterials.add(material);
            partMasks.add(mask);
            boolean textured = material != null && material.getTexture() != null;
            int[] mapped = channels == null ? null : channels.get(p);
            partSlots.add(tintSlots(mapped, mask != null, textured));
            partFallbacks.add(
                    fallbacks == null || fallbacks.get(p) == null
                            ? new int[] {
                                SkinnedPart.WHITE,
                                SkinnedPart.WHITE,
                                SkinnedPart.WHITE,
                                SkinnedPart.WHITE
                            }
                            : fallbacks.get(p));
        }
    }

    /**
     * Release the meshes, textures and materials loaded for the parts.
     *
     * @param graphics The graphics context.
     * @param skins Its skins.
     */
    private void releaseLoaded(GraphicsContext graphics, Skins skins) {
        meshes.forEach(skins::releaseMesh);
        textures.forEach(graphics.textures()::release);
        materials.forEach(GraphicsManager.getScene().getMaterialCache()::removeMaterial);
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

    /** Give graphics the shown parts and the held items. */
    private void sendParts() {
        List<SkinnedPart> parts = new ArrayList<>();
        for (int index : shownParts) {
            parts.add(
                    new SkinnedPart(
                            meshes.get(index),
                            partMaterials.get(index),
                            partMasks.get(index),
                            partSlots.get(index),
                            partFallbacks.get(index),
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
            meshes.set(
                    index,
                    skins.registerMesh(
                            moved.vertices(),
                            moved.joints(),
                            moved.weights(),
                            partRegions == null ? null : partRegions.get(index),
                            moved.indices(),
                            moved.min(),
                            moved.max()));
            drawnParts.set(index, moved);
            sendParts();
            skins.releaseMesh(old);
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
                            : decode(
                                    graphics.textures(),
                                    art,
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
                                decode(graphics.textures(), image, Format.R8G8B8A8_SRGB);
                        images.add(texture);
                        if (texture != null) {
                            textures.add(texture);
                        }
                    }
                    List<Material> made = new ArrayList<>();
                    for (ImportedCharacter.MaterialData data : file.materials()) {
                        Material material = material(data, images);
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
     * Which tint slot each of a part's mask channels takes. A part with a mask takes them all as
     * mapped. A part without one takes its red channel's color all over if it is untextured; a
     * textured part without a mask isn't tinted, since one color over a painted texture only
     * muddies it. Slots past the instance's tint colors are left out.
     *
     * @param channels The tint slot each mask channel (r, g, b, a) takes, or -1; null for none.
     * @param masked Whether it has a tint mask.
     * @param textured Whether its material has a texture.
     * @return The packed slots, see {@link SkinnedPart#slots}.
     */
    static int tintSlots(int[] channels, boolean masked, boolean textured) {
        if (channels == null || channels[0] < 0 && !masked) {
            return SkinnedPart.NO_TINT;
        }
        if (masked) {
            return SkinnedPart.slots(
                    slot(channels[0]), slot(channels[1]), slot(channels[2]), slot(channels[3]));
        }
        return textured ? SkinnedPart.NO_TINT : SkinnedPart.slots(slot(channels[0]), -1, -1, -1);
    }

    /**
     * A channel's tint slot, if the instance has one for it.
     *
     * @param channel The channel's position, or -1.
     * @return The slot, or -1.
     */
    private static int slot(int channel) {
        return channel < Skins.TINT_SLOTS ? channel : -1;
    }

    /**
     * Whether a part takes tint colors at all, see {@link #tintSlots}.
     *
     * @param part The part's index.
     * @return True if some channel of it is tinted.
     */
    public boolean isTinted(int part) {
        return partSlots.get(part) != SkinnedPart.NO_TINT;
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
     * Make a material from the file's.
     *
     * @param data The file's material.
     * @param imageTextures The loaded images, by index, null where one couldn't be decoded.
     * @return The material.
     */
    private static Material material(
            ImportedCharacter.MaterialData data, List<TextureHandle> imageTextures) {
        Material material = new Material();
        float[] color = data.baseColor();
        // Materials hold sRGB colors, glTF's factors are linear
        material.getBaseColor().set(encode(color[0]), encode(color[1]), encode(color[2]), color[3]);
        material.setMetallic(data.metallic());
        material.setRoughness(data.roughness());
        material.setTexture(image(imageTextures, data.image()));
        material.setNormalMap(image(imageTextures, data.normalImage()));
        material.setOcclusionRoughnessMetal(image(imageTextures, data.ormImage()));
        material.setPackedOcclusion(data.packedOcclusion());
        material.setEmissiveMap(image(imageTextures, data.emissiveImage()));
        float[] emissive = data.emissive();
        // Parts give emission at the scale the renderer was tuned at, as imported models do
        material.getEmissive()
                .set(emissive[0], emissive[1], emissive[2])
                .mul(LightUnits.physical(1));
        return material;
    }

    /**
     * A loaded image.
     *
     * @param imageTextures The loaded images, by index, null where one couldn't be decoded.
     * @param index The image's index, or -1 for none.
     * @return Its texture, or null for none.
     */
    private static TextureHandle image(List<TextureHandle> imageTextures, int index) {
        return index >= 0 && index < imageTextures.size() ? imageTextures.get(index) : null;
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
     * @return The position, which isn't changed in place: moving replaces it.
     */
    public Vector3dc position() {
        return placement.position();
    }

    /**
     * Which way it faces; characters face +Z.
     *
     * @return The turn, which isn't changed in place: moving replaces it.
     */
    public Quaternionfc facing() {
        return placement.facing();
    }

    /**
     * Move the character, as a game does each frame for the entity it draws. Its effects follow
     * from the next pose.
     *
     * @param newPosition Where its root stands now.
     * @param newFacing Which way it faces now; characters face +Z.
     */
    public void moveTo(@NonNull Vector3dc newPosition, @NonNull Quaternionfc newFacing) {
        Placement moved =
                new Placement(
                        new Vector3d(newPosition), new Quaternionf(newFacing), placement.scale());
        placement = moved;
        GraphicsManager.forPlugin(plugin)
                .skins()
                .transform(instance, moved.position(), moved.facing(), Float.NaN);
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
                    partSlots,
                    partFallbacks,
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
     * @param scale The scale, 1 for as built.
     */
    public void setScale(float scale) {
        Placement now = new Placement(placement.position(), placement.facing(), scale);
        placement = now;
        GraphicsManager.forPlugin(plugin)
                .skins()
                .transform(instance, now.position(), now.facing(), scale);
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
        Map<Integer, Matrix4fc> changed = new HashMap<>(adjustments);
        if (adjustment == null) {
            changed.remove(bone);
        } else {
            changed.put(bone, new Matrix4f(adjustment));
        }
        adjustments = Map.copyOf(changed);
    }

    /** Poses the character on the timer's thread, which alone touches the pose and solver. */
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
            try {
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
                        Animator.Playing acting = actions.action();
                        flapping.follow(
                                actions.speed(),
                                acting == null ? null : acting.action().requested());
                    }
                    flapping.update(passed, solver);
                }
                final SpringChains swinging = springs;
                if (swinging != null) {
                    swinging.update(passed, solver, actions == null ? 0 : actions.speed());
                }
                publishBones();
                solver.writePalette(current, palette, 0);
                for (Map.Entry<Integer, Matrix4fc> entry : adjustments.entrySet()) {
                    int b = entry.getKey();
                    // Bone space at rest is the inverse bind's output, so the adjustment goes
                    // between the bone's pose and its inverse bind
                    adjusted.set(solver.model(b))
                            .mul(entry.getValue())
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
                        effects.setState(FxUse.ACTING, actions.action() != null);
                    }
                    final Placement at = placement;
                    effects.update(solver, at.position(), at.facing(), at.scale());
                }
            } catch (RuntimeException e) {
                log.warn("The shown character {} stopped updating", character.name(), e);
                throw e;
            }
        }
    }

    /**
     * Decode an image and load it as a texture.
     *
     * @param textureApi The textures API.
     * @param image The image.
     * @param format The format to load it as: sRGB for colors, unsigned normalized for masks.
     * @return The texture, or null if it can't be decoded.
     */
    private static TextureHandle decode(
            Textures textureApi, ImportedCharacter.ImageData image, Format format) {
        return decode(textureApi, image, format, TextureWrap.REPEAT);
    }

    /**
     * Decode an image and load it as a texture.
     *
     * @param textureApi The textures API.
     * @param image The image.
     * @param format The format to load it as: sRGB for colors, unsigned normalized for masks.
     * @param wrap How it wraps past its edges.
     * @return The texture, or null if it can't be decoded.
     */
    private static TextureHandle decode(
            Textures textureApi,
            ImportedCharacter.ImageData image,
            Format format,
            TextureWrap wrap) {
        return load(textureApi, decodePixels(image), format, wrap);
    }

    /**
     * Load decoded pixels as a texture.
     *
     * @param textureApi The textures API.
     * @param pixels The pixels, or null for an image that couldn't be decoded.
     * @param format The format to load it as.
     * @param wrap How it wraps past its edges.
     * @return The texture, or null for no pixels.
     */
    private static TextureHandle load(
            Textures textureApi, DecodedImage pixels, Format format, TextureWrap wrap) {
        if (pixels == null) {
            return null;
        }
        return textureApi.load(
                pixels.pixels().duplicate(), format, pixels.width(), pixels.height(), wrap);
    }

    /**
     * Decode an image to RGBA pixels, from any thread.
     *
     * @param image The image.
     * @return The pixels, or null if it can't be decoded.
     */
    static DecodedImage decodePixels(ImportedCharacter.ImageData image) {
        BufferedImage decoded;
        try {
            decoded = readImage(image.bytes());
        } catch (IOException e) {
            log.warn("Couldn't decode the image {}: {}", image.name(), e.getMessage());
            return null;
        }
        if (decoded == null) {
            log.warn("Couldn't decode the image {} ({})", image.name(), image.mimeType());
            return null;
        }
        final int width = decoded.getWidth();
        final int height = decoded.getHeight();
        // Direct, as uploads read it natively; it is copied to staging memory before load returns
        ByteBuffer pixels = ByteBuffer.allocateDirect(width * height * 4);
        int[] row = new int[width];
        for (int y = 0; y < height; ++y) {
            decoded.getRGB(0, y, width, 1, row, 0, width);
            for (int argb : row) {
                pixels.put((byte) (argb >> 16));
                pixels.put((byte) (argb >> 8));
                pixels.put((byte) argb);
                pixels.put((byte) (argb >>> 24));
            }
        }
        pixels.flip();
        return new DecodedImage(pixels, width, height);
    }

    /**
     * Decode an image, reading its size from the header first so a forged one claiming huge
     * dimensions is refused before any pixels are allocated.
     *
     * @param bytes The encoded image.
     * @return The image, or null if no reader knows its format.
     * @throws IOException If it can't be decoded, or is larger than {@link #MAX_IMAGE_SIDE} on a
     *     side or {@link #MAX_IMAGE_PIXELS} in all.
     */
    static BufferedImage readImage(@NonNull byte[] bytes) throws IOException {
        try (ImageInputStream input =
                ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
                return null;
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                final int width = reader.getWidth(0);
                final int height = reader.getHeight(0);
                if (width <= 0
                        || height <= 0
                        || width > MAX_IMAGE_SIDE
                        || height > MAX_IMAGE_SIDE
                        || (long) width * height > MAX_IMAGE_PIXELS) {
                    throw new IOException(
                            "The image is " + width + " x " + height + ", past the size limit");
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    /**
     * Encode a linear value with the sRGB curve.
     *
     * @param linear The linear value, 0 to 1.
     * @return The encoded value.
     */
    private static float encode(float linear) {
        float value = Math.clamp(linear, 0, 1);
        return value <= 0.003_130_8f
                ? value * 12.92f
                : (float) (1.055 * Math.pow(value, 1 / 2.4) - 0.055);
    }

    /** Stop posing it and remove it from the world, releasing what it loaded. */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        timer.shutdownNow();
        try {
            // So an update in flight doesn't pose the instance after it is removed
            timer.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        setFx(null);
        var graphics = GraphicsManager.forPlugin(plugin);
        if (graphics.isClosed()) {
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
            releaseLoaded(graphics, skins);
        } finally {
            partsLock.unlock();
        }
    }
}
