package com.ikalagaming.characters.view;

import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.graphics.Format;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.SkinnedMeshHandle;
import com.ikalagaming.graphics.SkinnedPart;
import com.ikalagaming.graphics.Skins;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.TextureWrap;
import com.ikalagaming.graphics.graph.Material;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A character's parts loaded into graphics: its images as textures, its materials in the scene's
 * cache, and a mesh for each part, with what each part is drawn with. Every {@link ShownCharacter}
 * shown from one build uses the same ones (see {@link SharedParts}), so fifty characters in one
 * outfit load it once; instances, poses, tints, held items and decals stay each character's own.
 *
 * @author Ches Burks
 */
final class LoadedParts {
    /** The plugin whose graphics context holds them. */
    final String plugin;

    /** Each part's mesh, by the part's index. */
    final List<SkinnedMeshHandle> meshes;

    /**
     * Each reduced level's meshes, finest first, by the part's index; a part not reduced shares its
     * full mesh.
     */
    final List<List<SkinnedMeshHandle>> levelMeshes;

    /**
     * The far level's one part, or null for none; see {@link CharacterLevels.Far}. Set while
     * loading, before anything else sees it.
     */
    SkinnedPart far;

    /** The reduced levels' own meshes, released with the rest. */
    private final List<SkinnedMeshHandle> reducedMeshes;

    /** Each part's material, by the part's index, or null. */
    final List<Material> partMaterials;

    /** Each part's tint mask, by the part's index, or null. */
    final List<TextureHandle> partMasks;

    /** Which tint slot each part's mask channels take, packed, by the part's index. */
    final List<Integer> partSlots;

    /**
     * Each part's colors for its tint mask channels while their palette channels are uncolored, see
     * {@link SkinnedPart#fallbacks()}.
     */
    final List<int[]> partFallbacks;

    /** The loaded textures. */
    private final List<TextureHandle> textures;

    /** The materials added to the scene's cache. */
    private final List<Material> materials;

    private LoadedParts(
            String plugin,
            List<SkinnedMeshHandle> meshes,
            List<List<SkinnedMeshHandle>> levelMeshes,
            List<SkinnedMeshHandle> reducedMeshes,
            List<Material> partMaterials,
            List<TextureHandle> partMasks,
            List<Integer> partSlots,
            List<int[]> partFallbacks,
            List<TextureHandle> textures,
            List<Material> materials) {
        this.plugin = plugin;
        this.meshes = Collections.unmodifiableList(meshes);
        this.levelMeshes = Collections.unmodifiableList(levelMeshes);
        this.reducedMeshes = reducedMeshes;
        this.partMaterials = Collections.unmodifiableList(partMaterials);
        this.partMasks = Collections.unmodifiableList(partMasks);
        this.partSlots = Collections.unmodifiableList(partSlots);
        this.partFallbacks = Collections.unmodifiableList(partFallbacks);
        this.textures = textures;
        this.materials = materials;
    }

    /**
     * Load a character's images, materials and meshes. If loading throws, what was loaded is
     * released first.
     *
     * @param plugin The plugin whose graphics context holds them.
     * @param character The character.
     * @param regions Each part's mask region per vertex, or null for a part never hidden; null for
     *     no regions at all.
     * @param channels For each part, the tint slot each tint mask channel takes, or null.
     * @param fallbacks For each part, the color each tint mask channel shows unset, or null.
     * @param decoded The character's images decoded, by index, or null to decode them here.
     * @param levels Its levels of detail.
     * @return The loaded parts.
     */
    static LoadedParts load(
            @NonNull String plugin,
            @NonNull ImportedCharacter character,
            List<int[]> regions,
            List<int[]> channels,
            List<int[]> fallbacks,
            List<ShownCharacter.DecodedImage> decoded,
            CharacterLevels.@NonNull Levels levels) {
        GraphicsContext graphics = GraphicsManager.forPlugin(plugin);
        Skins skins = graphics.skins();
        List<SkinnedMeshHandle> meshes = new ArrayList<>();
        List<List<SkinnedMeshHandle>> levelMeshes = new ArrayList<>();
        List<SkinnedMeshHandle> reducedMeshes = new ArrayList<>();
        List<Material> partMaterials = new ArrayList<>();
        List<TextureHandle> partMasks = new ArrayList<>();
        List<Integer> partSlots = new ArrayList<>();
        List<int[]> partFallbacks = new ArrayList<>();
        List<TextureHandle> textures = new ArrayList<>();
        List<Material> materials = new ArrayList<>();
        LoadedParts loaded =
                new LoadedParts(
                        plugin,
                        meshes,
                        levelMeshes,
                        reducedMeshes,
                        partMaterials,
                        partMasks,
                        partSlots,
                        partFallbacks,
                        textures,
                        materials);
        try {
            // Tint masks, normal maps and ORM images hold data, not colors, so they load linear
            Set<Integer> linearImages = new HashSet<>();
            for (ImportedCharacter.MaterialData data : character.materials()) {
                linearImages.addAll(data.linearImages());
            }
            List<TextureHandle> imageTextures = new ArrayList<>();
            for (int i = 0; i < character.images().size(); ++i) {
                ImportedCharacter.ImageData image = character.images().get(i);
                ShownCharacter.DecodedImage pixels =
                        decoded != null && i < decoded.size()
                                ? decoded.get(i)
                                : ShownCharacter.decodePixels(image);
                TextureHandle texture =
                        ShownCharacter.load(
                                graphics.textures(),
                                pixels,
                                linearImages.contains(i)
                                        ? Format.R8G8B8A8_UNORM
                                        : Format.R8G8B8A8_SRGB,
                                TextureWrap.REPEAT);
                imageTextures.add(texture);
                if (texture != null) {
                    textures.add(texture);
                }
            }
            // Parts share their file's materials; colors come from each instance's tints
            List<Material> byIndex = new ArrayList<>();
            for (ImportedCharacter.MaterialData data : character.materials()) {
                Material material = ShownCharacter.material(data, imageTextures);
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
                partSlots.add(ShownCharacter.tintSlots(mapped, mask != null, textured));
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
            for (CharacterLevels.Level level : levels.reduced()) {
                List<SkinnedMeshHandle> handles = new ArrayList<>();
                for (int p = 0; p < level.parts().size(); ++p) {
                    ImportedCharacter.Part part = level.parts().get(p);
                    if (part == character.parts().get(p)) {
                        handles.add(meshes.get(p));
                        continue;
                    }
                    SkinnedMeshHandle handle =
                            skins.registerMesh(
                                    part.vertices(),
                                    part.joints(),
                                    part.weights(),
                                    level.regions() == null ? null : level.regions().get(p),
                                    part.indices(),
                                    part.min(),
                                    part.max());
                    reducedMeshes.add(handle);
                    handles.add(handle);
                }
                levelMeshes.add(Collections.unmodifiableList(handles));
            }
            if (levels.far() != null) {
                loaded.far = loadFar(graphics, levels.far(), reducedMeshes, textures, materials);
            }
        } catch (RuntimeException e) {
            // Nothing else holds what was made, so release it before passing the failure on
            loaded.release();
            throw e;
        }
        return loaded;
    }

    /**
     * Load the far level: its mesh, its palettes and a material drawing with them.
     *
     * @param graphics The graphics context.
     * @param far The far level.
     * @param meshes Where its mesh goes, to be released.
     * @param textures Where its textures go, to be released.
     * @param materials Where its material goes, to be removed.
     * @return Its part.
     */
    private static SkinnedPart loadFar(
            GraphicsContext graphics,
            CharacterLevels.Far far,
            List<SkinnedMeshHandle> meshes,
            List<TextureHandle> textures,
            List<Material> materials) {
        ImportedCharacter.Part mesh = far.mesh();
        SkinnedMeshHandle handle =
                graphics.skins()
                        .registerMesh(
                                mesh.vertices(),
                                mesh.joints(),
                                mesh.weights(),
                                null,
                                mesh.indices(),
                                mesh.min(),
                                mesh.max());
        meshes.add(handle);
        // Clamped, so the texels at the ends aren't blended with the other end's
        TextureHandle colors =
                ShownCharacter.load(
                        graphics.textures(), far.colors(), Format.R8G8B8A8_SRGB, TextureWrap.CLAMP);
        textures.add(colors);
        TextureHandle looks =
                ShownCharacter.load(
                        graphics.textures(), far.looks(), Format.R8G8B8A8_UNORM, TextureWrap.CLAMP);
        textures.add(looks);
        Material material = new Material();
        material.setTexture(colors);
        material.setOcclusionRoughnessMetal(looks);
        GraphicsManager.getScene().getMaterialCache().addMaterial(material);
        materials.add(material);
        return new SkinnedPart(
                handle,
                material,
                null,
                SkinnedPart.NO_TINT,
                new int[] {
                    SkinnedPart.WHITE, SkinnedPart.WHITE, SkinnedPart.WHITE, SkinnedPart.WHITE
                },
                false,
                false);
    }

    /**
     * How many levels past full detail it has, the far level included.
     *
     * @return The count.
     */
    int levelCount() {
        return levelMeshes.size() + (far == null ? 0 : 1);
    }

    /** Release the meshes, textures and materials, unless graphics has closed already. */
    void release() {
        GraphicsContext graphics = GraphicsManager.forPlugin(plugin);
        if (graphics.isClosed()) {
            return;
        }
        meshes.forEach(graphics.skins()::releaseMesh);
        reducedMeshes.forEach(graphics.skins()::releaseMesh);
        textures.forEach(graphics.textures()::release);
        materials.forEach(GraphicsManager.getScene().getMaterialCache()::removeMaterial);
    }
}
