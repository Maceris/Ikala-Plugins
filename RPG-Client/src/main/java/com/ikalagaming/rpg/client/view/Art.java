package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.ColorSpace;
import com.ikalagaming.graphics.Format;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.TextureFilter;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.TextureWrap;
import com.ikalagaming.graphics.asset.AssetFile;
import com.ikalagaming.graphics.asset.MeshSection;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.asset.TextureSection;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.rpg.client.scene.Shapes;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.look.Looks;
import com.ikalagaming.rpg.look.Paint;
import com.ikalagaming.rpg.look.ThingLook;
import com.ikalagaming.rpg.pack.PackFile;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import javax.imageio.ImageIO;

/**
 * Loads what looks name, each once. Whatever is missing or broken is logged and drawn plainly.
 * Render thread only.
 */
@Slf4j
final class Art {

    /** What goes before the ID of this plugin's models. */
    private static final String MODEL = "rpg:";

    /** The color of whatever has no paint. */
    private static final String PLAIN = "#B0A48E";

    /** The color of cards that nobody has drawn. */
    private static final String PAPER = "#F7F2E5";

    /** How rough things without a paint are. */
    private static final double ROUGH = 0.95;

    /** How much light surfaces reflect like a mirror does. */
    private static final float SPECULAR = 0.3f;

    /** How wide a card without a drawing is, as a part of its height. */
    private static final float BLANK = 0.4f;

    /** How far apart the front and the back of a card are, in meters. */
    private static final float THIN = 0.002f;

    private final GraphicsContext graphics;
    private final Scene scene;
    private final Looks looks;
    private final Map<String, Material> paints = new HashMap<>();
    private final Map<String, Model> models = new HashMap<>();

    /** Every model there is, with those for {@link #shapes}. */
    private final Set<Model> all = new HashSet<>();

    private final List<TextureHandle> textures = new ArrayList<>();
    private int made;

    Art(@NonNull GraphicsContext graphics, @NonNull Scene scene, @NonNull Looks looks) {
        this.graphics = graphics;
        this.scene = scene;
        this.looks = looks;
    }

    /**
     * What something is painted with.
     *
     * @param id The ID of the paint, which there may not be.
     * @return The material.
     */
    Material paint(@NonNull String id) {
        return paints.computeIfAbsent(
                id,
                key -> {
                    final Paint paint = looks.paints().get(key);
                    if (paint == null) {
                        return material(PLAIN, ROUGH);
                    }
                    final Material material = material(paint.color(), paint.roughness());
                    if (paint.glow() > 0) {
                        final Vector3f color = color(paint.color());
                        material.getEmissive().set(color).mul((float) paint.glow());
                    }
                    if (paint.texture() != null) {
                        material.setTexture(texture(paint.texture()));
                    }
                    return material;
                });
    }

    private Material material(@NonNull String color, double roughness) {
        final int rgb = Integer.parseInt(color.substring(1), 16);
        final Material material = new Material();
        // Unlike light, this is a color as it is written
        material.getBaseColor()
                .set((rgb >> 16 & 0xFF) / 255f, (rgb >> 8 & 0xFF) / 255f, (rgb & 0xFF) / 255f, 1);
        material.setRoughness((float) roughness);
        material.setSpecular(SPECULAR);
        scene.getMaterialCache().addMaterial(material);
        return material;
    }

    /**
     * The light of a color.
     *
     * @param text The color, {@code #RRGGBB}.
     * @return How much red, green and blue there is in it.
     */
    static Vector3f color(@NonNull String text) {
        final int rgb = Integer.parseInt(text.substring(1), 16);
        return new Vector3f(linear(rgb >> 16), linear(rgb >> 8), linear(rgb));
    }

    private static float linear(int value) {
        final double part = (value & 0xFF) / 255.0;
        return (float) (part <= 0.040_45 ? part / 12.92 : Math.pow((part + 0.055) / 1.055, 2.4));
    }

    private TextureHandle texture(@NonNull PackFile file) {
        ByteBuffer buffer = null;
        try {
            final TextureSection.Stored stored = TextureSection.read(AssetFile.open(file.path()));
            final byte[] pixels = stored.map(TextureSection.Kind.COLOR).orElseThrow().pixels();
            buffer = MemoryUtil.memAlloc(pixels.length);
            buffer.put(pixels).flip();
            return keep(
                    graphics.textures()
                            .load(
                                    buffer,
                                    Format.R8G8B8A8_SRGB,
                                    stored.width(),
                                    stored.height(),
                                    stored.levelOffsets(),
                                    TextureWrap.REPEAT,
                                    TextureFilter.SMOOTH));
        } catch (RuntimeException e) {
            log.warn("Can't load the texture {}", file.name(), e);
            return null;
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    /**
     * A model with its paints.
     *
     * @param look The look of the thing, with nothing left to change.
     * @return The model, or empty if it can't be read.
     */
    Optional<Model> model(@NonNull ThingLook look) {
        final String key = look.model().path() + " " + look.pack() + " " + look.paints();
        return Optional.ofNullable(
                models.computeIfAbsent(
                        key,
                        id -> {
                            try {
                                return read(look);
                            } catch (RuntimeException e) {
                                log.warn("Can't load the model {}", look.model().name(), e);
                                return null;
                            }
                        }));
    }

    private Model read(@NonNull ThingLook look) {
        final AssetFile file = AssetFile.open(look.model().path());
        final MeshData mesh = MeshSection.decode(file.section(MeshSection.TAG).orElseThrow());
        final List<SlotSection.Slot> slots =
                SlotSection.decode(file.section(SlotSection.TAG).orElseThrow());
        final List<MeshData> parts = new ArrayList<>();
        for (SlotSection.Slot slot : slots) {
            final String paint = Looks.paintOf(look, slot.name());
            if (!ThingLook.NOTHING.equals(paint) && slot.triangleCount() > 0) {
                parts.add(part(mesh, slot, paint));
            }
        }
        return add(parts);
    }

    /** The part of a mesh in one slot, with the corners only it uses. */
    private MeshData part(
            @NonNull MeshData whole, @NonNull SlotSection.Slot slot, @NonNull String paint) {
        final int[] indices = new int[slot.triangleCount() * 3];
        final Map<Integer, Integer> numbers = new HashMap<>();
        for (int i = 0; i < indices.length; ++i) {
            final int old = whole.getIndices()[slot.firstTriangle() * 3 + i];
            final Integer number = numbers.putIfAbsent(old, numbers.size());
            indices[i] = number == null ? numbers.size() - 1 : number;
        }
        final float[] corners = new float[numbers.size() * Shapes.CORNER];
        numbers.forEach(
                (old, number) ->
                        System.arraycopy(
                                whole.getVertexData(),
                                old * Shapes.CORNER,
                                corners,
                                number * Shapes.CORNER,
                                Shapes.CORNER));
        return mesh(corners, indices, paint);
    }

    /**
     * Something that was worked out here.
     *
     * @param shapes The shapes, by the ID of their paint.
     * @return The model, which the caller has to {@link #release}.
     */
    Model shapes(@NonNull SortedMap<String, Shapes> shapes) {
        final List<MeshData> parts = new ArrayList<>();
        shapes.forEach(
                (paint, part) -> {
                    if (!part.isEmpty()) {
                        parts.add(mesh(part.corners(), part.indices(), paint));
                    }
                });
        return add(parts);
    }

    private MeshData mesh(float @NonNull [] corners, int @NonNull [] indices, @NonNull String id) {
        final Paint paint = looks.paints().get(id);
        final float size = paint == null ? 1 : (float) paint.size();
        for (int i = 0; i < corners.length; i += Shapes.CORNER) {
            corners[i + Shapes.CORNER - 2] /= size;
            corners[i + Shapes.CORNER - 1] /= size;
        }
        return mesh(corners, indices, paint(id));
    }

    private static MeshData mesh(
            float @NonNull [] corners, int @NonNull [] indices, @NonNull Material material) {
        final Vector3f low = new Vector3f(Float.POSITIVE_INFINITY);
        final Vector3f high = new Vector3f(Float.NEGATIVE_INFINITY);
        for (int i = 0; i < corners.length; i += Shapes.CORNER) {
            final Vector3f at = new Vector3f(corners[i], corners[i + 1], corners[i + 2]);
            low.min(at);
            high.max(at);
        }
        final MeshData mesh =
                new MeshData(
                        low,
                        high,
                        corners.length / Shapes.CORNER,
                        corners,
                        indices,
                        0,
                        new byte[0]);
        mesh.setMaterial(material);
        return mesh;
    }

    private Model add(@NonNull List<MeshData> parts) {
        final Model model = new Model(MODEL + made++);
        model.getMeshDataList().addAll(parts);
        graphics.meshes().register(model);
        scene.addModel(model);
        all.add(model);
        return model;
    }

    /**
     * Drop a model.
     *
     * @param model One from {@link #shapes}.
     */
    void release(@NonNull Model model) {
        for (MeshData mesh : model.getMeshDataList()) {
            graphics.meshes().release(mesh.getMesh());
        }
        scene.removeModel(model.getId());
        all.remove(model);
    }

    /** Let go of everything. Nothing may show any of it anymore. */
    void close() {
        List.copyOf(all).forEach(this::release);
        textures.forEach(graphics.textures()::release);
        textures.clear();
        models.clear();
        paints.clear();
    }

    private TextureHandle keep(@NonNull TextureHandle texture) {
        textures.add(texture);
        return texture;
    }

    /**
     * A flat card that stands on its lower edge.
     *
     * @param drawing What is on it, or null for a blank one.
     * @param height How high it is, in meters.
     * @return The model, whose front faces south.
     */
    Model card(PackFile drawing, double height) {
        return models.computeIfAbsent(
                "card " + (drawing == null ? "" : drawing.path()) + " " + height,
                key -> {
                    float width = (float) height * BLANK;
                    final Material material = material(PAPER, ROUGH);
                    if (drawing != null) {
                        try {
                            final BufferedImage image = ImageIO.read(drawing.path().toFile());
                            if (image == null) {
                                throw new IOException("Not an image");
                            }
                            width = (float) height * image.getWidth() / image.getHeight();
                            material.getBaseColor().set(1, 1, 1, 1);
                            material.setTexture(
                                    keep(
                                            graphics.textures()
                                                    .load(
                                                            drawing.path().toString(),
                                                            ColorSpace.SRGB,
                                                            TextureWrap.CLAMP)));
                            material.setTransparency(Material.Transparency.CUTOUT);
                        } catch (IOException | RuntimeException e) {
                            log.warn("Can't load the drawing {}", drawing.name(), e);
                        }
                    }
                    return add(List.of(card(width, (float) height, material)));
                });
    }

    /** Both sides of a card, the back mirrored. */
    private static MeshData card(float width, float height, @NonNull Material material) {
        final Shapes shapes = new Shapes();
        final float half = width / 2;
        final Vector3f[] front = {
            new Vector3f(-half, 0, THIN),
            new Vector3f(half, 0, THIN),
            new Vector3f(half, height, THIN),
            new Vector3f(-half, height, THIN)
        };
        shapes.quad(front[0], front[1], front[2], front[3], 0, height);
        final Vector3f back = new Vector3f(0, 0, -2 * THIN);
        for (Vector3f corner : front) {
            corner.add(back);
        }
        shapes.quad(front[1], front[0], front[3], front[2], -width, height);
        final float[] corners = shapes.corners();
        for (int i = 0; i < corners.length; i += Shapes.CORNER) {
            // The drawing covers the whole card, and is seen from behind on the back
            final int at = i + Shapes.CORNER - 2;
            corners[at] = Math.abs(corners[at]) / width;
            corners[at + 1] /= height;
        }
        return mesh(corners, shapes.indices(), material);
    }

    /**
     * A box in the place of something nobody has made yet.
     *
     * @param size How big it is.
     * @param paint The ID of its paint.
     * @return The model, with the middle of its underside at the origin.
     */
    Model box(@NonNull Size size, @NonNull String paint) {
        return models.computeIfAbsent(
                "box " + size + " " + paint,
                key -> {
                    final float width = size.isRound() ? 2 * size.radius() : size.width();
                    final float depth =
                            size.isRound() ? 2 * size.radius() : Math.max(size.depth(), 100);
                    final SortedMap<String, Shapes> shapes = new TreeMap<>();
                    final Shapes box = shapes.computeIfAbsent(paint, id -> new Shapes());
                    box.box(
                            new Vector3f(),
                            new Vector3f(1, 0, 0),
                            -width / 2000,
                            width / 2000,
                            0,
                            Math.max(size.height(), 10) / 1000f,
                            depth / 2000,
                            box);
                    return shapes(shapes);
                });
    }
}
