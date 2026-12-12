package com.ikalagaming.converter.modelgraph;

import com.ikalagaming.converter.modelgraph.grid.Footprint;
import com.ikalagaming.converter.modelgraph.mesh.BuiltMesh;
import com.ikalagaming.converter.texgraph.TextureGraph;
import com.ikalagaming.converter.texgraph.TextureLibraries;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.bake.IconRaster;
import com.ikalagaming.graphics.graph.MeshData;

import lombok.NonNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

/**
 * Pictures of built meshes, without the game: each mesh drawn by {@link IconRaster} the way item
 * slots show blocks, seen from above with the south and east sides showing. Each slot is drawn with
 * its preview pick, a texture graph's baked base color or a PNG, tiling once per meter as the game
 * tiles generated meshes; a slot without one, or whose picture isn't baked yet, gets a flat color
 * of its own. A model of several cells is shrunk to fit one.
 */
public final class ModelPreview {
    /** The usual picture size, in pixels. */
    public static final int DEFAULT_SIZE = 128;

    /** Flat colors for slots without a picture, sRGB, in slot order. */
    private static final int[] FLAT = {
        0xFFB08850, 0xFF8090A0, 0xFF70A060, 0xFFC07060, 0xFF9070B0, 0xFFC0B060
    };

    /** What a texture graph file's name ends with, minus the graph suffix, for its base color. */
    private static final String PNG = ".png";

    /** The start of a problem about a slot; the slot's name follows it. */
    public static final String SLOT_PREFIX = "slot ";

    /** Not made. */
    private ModelPreview() {}

    /**
     * Draw a mesh.
     *
     * @param mesh The mesh.
     * @param footprint The model's footprint, to shrink a bigger one into a cell.
     * @param pictures Each slot's picture, sRGB, by slot name; slots missing get flat colors.
     * @param size The picture's width and height, in pixels.
     * @return The picture, with a clear background.
     */
    public static BufferedImage draw(
            @NonNull BuiltMesh mesh,
            @NonNull Footprint footprint,
            @NonNull Map<String, BufferedImage> pictures,
            int size) {
        final MeshData shape = fitted(mesh.mesh(), footprint);
        final List<IconRaster.Part> parts = new ArrayList<>();
        int index = 0;
        for (SlotSection.Slot slot : mesh.slots()) {
            if (slot.triangleCount() > 0) {
                parts.add(
                        new IconRaster.Part(
                                shape,
                                slot.firstTriangle(),
                                slot.triangleCount(),
                                pictures.get(slot.name()),
                                FLAT[index % FLAT.length],
                                true));
            }
            ++index;
        }
        final int[] pixels = IconRaster.draw(parts, size);
        final BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, size, size, pixels, 0, size);
        return image;
    }

    /**
     * A mesh shrunk so its footprint fits one cell, its texture coordinates unchanged.
     *
     * @param mesh The mesh.
     * @param footprint Its footprint.
     * @return The mesh itself for one cell, else a shrunk copy.
     */
    private static MeshData fitted(@NonNull MeshData mesh, @NonNull Footprint footprint) {
        final int cells = Math.max(footprint.x(), Math.max(footprint.y(), footprint.z()));
        if (cells <= 1) {
            return mesh;
        }
        final float scale = 1f / cells;
        final float[] vertices = mesh.getVertexData().clone();
        for (int at = 0; at < vertices.length; at += MeshData.VERTEX_SIZE_IN_FLOATS) {
            for (int axis = 0; axis < 3; ++axis) {
                vertices[at + axis] *= scale;
            }
        }
        return new MeshData(
                new Vector3f(mesh.getAabbMin()).mul(scale),
                new Vector3f(mesh.getAabbMax()).mul(scale),
                mesh.getVertexCount(),
                vertices,
                mesh.getIndices(),
                0,
                new byte[0]);
    }

    /**
     * Read each slot's preview pick.
     *
     * @param folder The recipe's folder, where picks are named from.
     * @param picks Each slot's pick, by slot name.
     * @param problems Gets a line for each pick that can't be read.
     * @return Each readable pick's picture, by slot name.
     */
    public static Map<String, BufferedImage> pictures(
            @NonNull Path folder,
            @NonNull Map<String, String> picks,
            @NonNull List<String> problems) {
        final Map<String, BufferedImage> out = new java.util.HashMap<>();
        picks.forEach(
                (slot, pick) -> {
                    try {
                        final Path named = folder.resolve(pick).normalize();
                        if (!Files.isRegularFile(named)) {
                            problems.add(SLOT_PREFIX + slot + ": there is no " + pick);
                            return;
                        }
                        final Path file = picture(named);
                        if (file == null || !Files.isRegularFile(file)) {
                            problems.add(
                                    SLOT_PREFIX
                                            + slot
                                            + ": "
                                            + pick
                                            + " has no baked base color yet; run buildTextures");
                            return;
                        }
                        final BufferedImage image = ImageIO.read(file.toFile());
                        if (image == null) {
                            problems.add(SLOT_PREFIX + slot + ": " + file + " isn't an image");
                        } else {
                            out.put(slot, image);
                        }
                    } catch (java.nio.file.NoSuchFileException e) {
                        problems.add(SLOT_PREFIX + slot + ": there is no " + pick);
                    } catch (IOException | RuntimeException e) {
                        problems.add(
                                SLOT_PREFIX
                                        + slot
                                        + ": can't read "
                                        + pick
                                        + ": "
                                        + e.getMessage());
                    }
                });
        return out;
    }

    /**
     * The picture a pick names: a PNG itself, or a texture graph's baked base color.
     *
     * @param pick The pick's file.
     * @return The PNG, or null if a graph names no maps.
     * @throws IOException If a graph can't be read.
     */
    static @Nullable Path picture(@NonNull Path pick) throws IOException {
        final String name = pick.getFileName().toString();
        if (!name.endsWith(TextureGraph.SUFFIX)) {
            return pick;
        }
        final TextureGraph graph = new TextureGraph(TextureLibraries.standard());
        graph.read(Files.readString(pick), pick.getParent());
        if (graph.getTexture() == null) {
            return null;
        }
        final Path graphFolder = pick.getParent();
        // Where the bake puts the maps: the maps folder, else the content folder's textures
        final Path maps;
        if (graph.getMaps() != null) {
            maps = graphFolder.resolve(graph.getMaps());
        } else if (graph.getData() != null) {
            maps = graphFolder.resolve(graph.getData()).resolve("textures");
        } else {
            return null;
        }
        return maps.resolve(graph.getTexture() + PNG).normalize();
    }
}
