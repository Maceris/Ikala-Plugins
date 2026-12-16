package com.ikalagaming.factory.render;

import com.ikalagaming.factory.render.looks.BlockLook;
import com.ikalagaming.factory.render.looks.BlockLooks;
import com.ikalagaming.factory.render.looks.FaceAverages;
import com.ikalagaming.factory.render.looks.ItemLook;
import com.ikalagaming.factory.sim.Orientation;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.StateTable;
import com.ikalagaming.factory.world.gen.debug.Colormaps;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.MeshHandle;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.TextureWrap;
import com.ikalagaming.graphics.asset.MaterialText;
import com.ikalagaming.graphics.asset.SlotSection;
import com.ikalagaming.graphics.bake.BakeSource;
import com.ikalagaming.graphics.bake.CubeRotations;
import com.ikalagaming.graphics.bake.IconRaster;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.scene.Scene;

import lombok.NonNull;
import org.joml.Vector3f;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * How each block state is drawn, in the game and the Worldgen Lab's 3D preview: bakeable meshes,
 * one per material slot of the state's form's model, all turned by the state's orientation.
 *
 * <p>A block with a look file (see {@link BlockLooks}) is drawn as its look says: the model of its
 * state's form, each slot with its own texture and surface values. Any other is a unit cube in its
 * slice view color, so 2D and 3D agree and new blocks are never invisible; fluids among those are
 * translucent. Fluids, and blocks whose model file is missing, are drawn as a cube made in code.
 *
 * <p>Far away a block is flat colors by the way its faces point once turned, so a part's mesh and
 * material are made per form, slot and which of the model's sides ends up on top: a log lying on
 * its side shows bark on top, not its end grain. Turns about up share one.
 *
 * <p>Render thread only, except {@link #removeMaterials}.
 */
public final class BlockMeshes implements AutoCloseable {

    /** The unit box's minimum corner. */
    private static final Vector3f BOX_MIN = new Vector3f(0, 0, 0);

    /** The unit box's maximum corner. */
    private static final Vector3f BOX_MAX = new Vector3f(1, 1, 1);

    /** How much of what is behind a fluid it hides. */
    private static final float FLUID_OPACITY = 0.6f;

    /** How rough placeholder blocks are. */
    private static final float ROUGHNESS = 0.85f;

    /** The gray of faces whose texture is missing. */
    private static final float MISSING_GRAY = 0.8f;

    /** How rough fluids are: smooth, for a highlight. */
    private static final float FLUID_ROUGHNESS = 0.1f;

    /** How strongly fluids reflect head on: 2%, as water does. */
    private static final float FLUID_SPECULAR = 0.25f;

    /** Bits to shift for the red channel of a packed color. */
    private static final int RED_SHIFT = 16;

    /** Bits to shift for the green channel of a packed color. */
    private static final int GREEN_SHIFT = 8;

    /** The mask of one channel. */
    private static final int CHANNEL_MASK = 0xff;

    /** One channel's largest value, as a float. */
    private static final float CHANNEL_MAX = 255f;

    /** The baker's rotation for each orientation, by orientation index. */
    private static final int[] ROTATIONS = rotations();

    /**
     * One mesh of a block, and what the baker knows about it.
     *
     * @param mesh The registered mesh.
     * @param source Its faces, for working out which neighbors hide them.
     * @param material Its material, which is in the scene's material cache.
     * @param shape Its vertices and triangles, unturned.
     */
    public record Entry(
            @NonNull MeshHandle mesh,
            @NonNull BakeSource source,
            @NonNull Material material,
            @NonNull MeshData shape) {}

    /**
     * How one block state is drawn.
     *
     * @param parts A mesh per material slot of its model, or the one mesh of a model without.
     * @param whole The whole model's faces, which hide neighbors' faces, unturned.
     * @param rotation How every part is turned, one of the {@link CubeRotations}.
     */
    public record Drawn(Entry @NonNull [] parts, @NonNull BakeSource whole, int rotation) {

        /**
         * One mesh drawn unturned, as the Worldgen Lab draws every block.
         *
         * @param entry The mesh.
         * @return It drawn alone.
         */
        public static Drawn of(@NonNull Entry entry) {
            return new Drawn(new Entry[] {entry}, entry.source(), CubeRotations.IDENTITY);
        }
    }

    /** The plugin's graphics context. */
    private final GraphicsContext graphics;

    /** Cubes, for blocks without a model, by block name. */
    private final Map<String, Entry> cubes = new HashMap<>();

    /** What a form drawn as nothing hides of its neighbors: nothing. */
    private static final BakeSource NOTHING =
            BakeSource.derive(new float[0], new int[0], BOX_MIN, BOX_MAX, null);

    /** Parts, by block, form, slot and the model side that ends up on top. */
    private final Map<String, Entry> parts = new HashMap<>();

    /** How states are drawn, by block, form and orientation. */
    private final Map<String, Drawn> drawn = new HashMap<>();

    /** Materials added to the scene, to remove again. */
    private final List<Material> materials = new CopyOnWriteArrayList<>();

    /** Fills' materials, by the block whose look they use. */
    private final Map<String, Material> fills = new java.util.concurrent.ConcurrentHashMap<>();

    /** Blocks' looks and their textures. */
    private final BlockLooks looks;

    /** Models for items lying in the world, by item name. */
    private final Map<String, Model> itemModels = new HashMap<>();

    /**
     * Set up the lookup.
     *
     * @param graphics The plugin's graphics context.
     */
    public BlockMeshes(@NonNull GraphicsContext graphics) {
        this(graphics, BlockLooks.defaultRoots());
    }

    /**
     * Set up the lookup, with looks from chosen folders.
     *
     * @param graphics The plugin's graphics context.
     * @param lookRoots The folders to find looks in, in order; see {@link BlockLooks}.
     */
    public BlockMeshes(@NonNull GraphicsContext graphics, @NonNull List<Path> lookRoots) {
        this.graphics = graphics;
        looks = new BlockLooks(graphics, lookRoots);
    }

    /**
     * The looks the meshes are made from. Main thread only, like the meshes.
     *
     * @return The looks.
     */
    public BlockLooks looks() {
        return looks;
    }

    /**
     * The baker's rotation that turns as an orientation does.
     *
     * @param turn The orientation.
     * @return One of the {@link CubeRotations}.
     */
    public static int rotationOf(@NonNull Orientation turn) {
        return ROTATIONS[turn.index()];
    }

    /**
     * Match each orientation with the baker's rotation of the same matrix.
     *
     * @return The rotations, by orientation index.
     */
    private static int[] rotations() {
        final int[] out = new int[Orientation.ALL.size()];
        for (Orientation turn : Orientation.ALL) {
            out[turn.index()] = -1;
            for (int rotation = 0; rotation < CubeRotations.COUNT; ++rotation) {
                boolean same = true;
                for (int row = 0; row < 3 && same; ++row) {
                    for (int column = 0; column < 3 && same; ++column) {
                        same =
                                CubeRotations.element(rotation, row, column)
                                        == turn.get(row, column);
                    }
                }
                if (same) {
                    out[turn.index()] = rotation;
                    break;
                }
            }
            if (out[turn.index()] < 0) {
                throw new IllegalStateException("No cube rotation matches orientation " + turn);
            }
        }
        return out;
    }

    /**
     * Whether a block is a fluid by its look, drawn by the water system rather than as a block.
     *
     * @param block The block's name.
     * @return True if its look's model is {@value BlockLook#FLUID}.
     */
    public boolean isFluid(@NonNull String block) {
        return looks.look(block).map(BlockLook::isFluid).orElse(false);
    }

    /**
     * How a block in its state is drawn, made the first time.
     *
     * @param block The block.
     * @param states The block states, which give its form and orientation.
     * @return How it is drawn.
     */
    public Drawn drawn(@NonNull Block block, @NonNull StateTable states) {
        final int id = states.id(block);
        if (id == StateTable.UNKNOWN) {
            return drawn(block.getName(), null, Orientation.IDENTITY, false);
        }
        return drawn(block.getName(), states.form(id), states.orientation(id), false);
    }

    /**
     * Make sure every block has a mesh, drawn unturned in the look's own model, as the Worldgen Lab
     * draws them.
     *
     * @param blocks Block names.
     * @param fluids The names of blocks that are fluids.
     * @return A snapshot of the meshes for those blocks, by name: each one's first part.
     */
    public Map<String, Entry> meshesFor(
            @NonNull Collection<String> blocks, @NonNull Set<String> fluids) {
        Map<String, Entry> snapshot = new HashMap<>();
        for (String block : blocks) {
            snapshot.put(
                    block,
                    drawn(block, null, Orientation.IDENTITY, fluids.contains(block)).parts()[0]);
        }
        return snapshot;
    }

    /**
     * How a block's form is drawn turned one way, made the first time.
     *
     * @param block The block's name.
     * @param form The form's name, or null for the look's own model.
     * @param turn How it is turned.
     * @param fluid Whether it is a fluid.
     * @return How it is drawn.
     */
    private Drawn drawn(
            @NonNull String block, String form, @NonNull Orientation turn, boolean fluid) {
        final String key = block + '|' + form + '|' + turn.index();
        final Drawn known = drawn.get(key);
        if (known != null) {
            return known;
        }
        final Drawn made = makeDrawn(block, form, turn, fluid);
        drawn.put(key, made);
        GraphicsManager.getScene().getMaterialCache().setDirty(true);
        return made;
    }

    /**
     * Make how a block's form is drawn turned one way.
     *
     * @param block The block's name.
     * @param form The form's name, or null for the look's own model.
     * @param turn How it is turned.
     * @param fluid Whether it is a fluid.
     * @return How it is drawn.
     */
    private Drawn makeDrawn(
            @NonNull String block, String form, @NonNull Orientation turn, boolean fluid) {
        final BlockLook look = looks.look(block).orElse(null);
        final String modelName = look == null || look.isFluid() ? null : look.modelOf(form);
        if (BlockLook.NO_MODEL.equals(modelName)) {
            // Drawn by another cell's model, like a door's upper half by its lower half
            return new Drawn(new Entry[0], NOTHING, rotationOf(turn));
        }
        final MeshData shape = modelName == null ? null : looks.model(modelName);
        if (shape == null) {
            return Drawn.of(cube(block, look, fluid));
        }
        final List<SlotSection.Slot> slots = looks.slots(modelName);
        final Entry[] made;
        if (slots.isEmpty()) {
            made =
                    new Entry[] {
                        part(block, form, look, shape, null, 0, shape.getIndices().length / 3, turn)
                    };
        } else {
            made = new Entry[slots.size()];
            for (int i = 0; i < made.length; ++i) {
                final SlotSection.Slot slot = slots.get(i);
                made[i] =
                        part(
                                block,
                                form,
                                look,
                                shape,
                                slot.name(),
                                slot.firstTriangle(),
                                slot.triangleCount(),
                                turn);
            }
        }
        final BakeSource whole =
                made.length == 1 ? made[0].source() : BakeSource.derive(shape, BOX_MIN, BOX_MAX);
        return new Drawn(made, whole, rotationOf(turn));
    }

    /**
     * Which side of a model ends up on top once turned, as a number for keys.
     *
     * @param turn The turn.
     * @return The axis times two, plus one if it is the positive side.
     */
    private static int topSide(@NonNull Orientation turn) {
        for (int axis = 0; axis < 3; ++axis) {
            final int along = turn.get(1, axis);
            if (along != 0) {
                return axis * 2 + (along > 0 ? 1 : 0);
            }
        }
        throw new IllegalStateException("A turn always takes some side to the top");
    }

    /**
     * One slot of a form's model, made the first time for the side that ends up on top.
     *
     * @param block The block's name.
     * @param form The form's name, or null.
     * @param look The block's look.
     * @param shape The form's model.
     * @param slot The slot's name, or null for a model without slots.
     * @param firstTriangle The slot's first triangle.
     * @param triangleCount How many triangles it has.
     * @param turn How the block is turned.
     * @return The part.
     */
    private Entry part(
            @NonNull String block,
            String form,
            @NonNull BlockLook look,
            @NonNull MeshData shape,
            String slot,
            int firstTriangle,
            int triangleCount,
            @NonNull Orientation turn) {
        final String key = block + '|' + form + '|' + slot + '|' + topSide(turn);
        final Entry known = parts.get(key);
        if (known != null) {
            return known;
        }
        // Generated models have slots, and texture coordinates in meters that tile
        final boolean repeat = slot != null;
        final BlockLook.Slot fill = look.slot(slot);
        final Material material =
                surface(
                        fill.texture(),
                        fill.material(),
                        false,
                        repeat ? TextureWrap.REPEAT : TextureWrap.CLAMP);
        if (fill.texture() != null) {
            faceVariants(
                    material, shape, fill.texture(), firstTriangle, triangleCount, turn, repeat);
        }
        final int[] indices =
                firstTriangle == 0 && triangleCount * 3 == shape.getIndices().length
                        ? shape.getIndices()
                        : Arrays.copyOfRange(
                                shape.getIndices(),
                                firstTriangle * 3,
                                (firstTriangle + triangleCount) * 3);
        // Blocks share a model's vertices, each part with its own triangles and material
        final MeshData mesh =
                new MeshData(
                        shape.getAabbMin(),
                        shape.getAabbMax(),
                        shape.getVertexCount(),
                        shape.getVertexData(),
                        indices,
                        0,
                        new byte[0]);
        mesh.setMaterial(material);
        final Entry made = register(mesh, material);
        parts.put(key, made);
        return made;
    }

    /**
     * A block drawn as a cube made in code: a placeholder, a fluid, or a look whose model is
     * missing.
     *
     * @param block The block's name.
     * @param look Its look, or null.
     * @param fluid Whether it is a fluid.
     * @return Its cube.
     */
    private Entry cube(@NonNull String block, BlockLook look, boolean fluid) {
        final Entry known = cubes.get(block);
        if (known != null) {
            return known;
        }
        final Material material =
                look == null
                        ? placeholderMaterial(block, fluid)
                        : surface(
                                look.texture(), look.material(), look.isFluid(), TextureWrap.CLAMP);
        final MeshData mesh =
                com.ikalagaming.graphics.benchmark.BlockMeshes.box(
                        new float[] {BOX_MIN.x, BOX_MIN.y, BOX_MIN.z},
                        new float[] {BOX_MAX.x, BOX_MAX.y, BOX_MAX.z},
                        material);
        final Entry made = register(mesh, material);
        cubes.put(block, made);
        return made;
    }

    /**
     * The material of a fill drawn as a soft surface, like lying snow: a block's look, its texture
     * tiled, added to the scene's material cache the first time. Any thread.
     *
     * @param block The block whose look it takes, like the snow block for snow.
     * @return The material.
     */
    public Material fillMaterial(@NonNull String block) {
        return fills.computeIfAbsent(
                block,
                name -> {
                    final BlockLook look = looks.look(name).orElse(null);
                    final Material material =
                            look == null
                                    ? placeholderMaterial(name, false)
                                    : surface(
                                            look.texture(),
                                            look.material(),
                                            false,
                                            TextureWrap.REPEAT);
                    final Scene scene = GraphicsManager.getScene();
                    scene.getMaterialCache().addMaterial(material);
                    scene.getMaterialCache().setDirty(true);
                    materials.add(material);
                    return material;
                });
    }

    /**
     * Register a mesh for baking, and its material and variants with the scene.
     *
     * @param mesh The mesh, with its material set.
     * @param material Its material.
     * @return Its entry.
     */
    private Entry register(@NonNull MeshData mesh, @NonNull Material material) {
        final Scene scene = GraphicsManager.getScene();
        for (Material each : faceMaterials(material)) {
            scene.getMaterialCache().addMaterial(each);
            materials.add(each);
        }
        final MeshHandle handle = graphics.meshes().registerBakeable(mesh, BOX_MIN, BOX_MAX);
        return new Entry(handle, graphics.meshes().faceInfo(handle), material, mesh);
    }

    /**
     * The model an item lying in the world is drawn with, made the first time: for an item with an
     * item look, its picture a pixel thick ({@link SpriteMesh}); else its block's look (its own
     * model, unturned) from the lowest corner of a 1 m cell; or a cube colored from its name, as
     * blocks without a look are, for items with neither.
     *
     * @param item The item's full name.
     * @return The model, in the scene.
     */
    public Model itemModel(@NonNull String item) {
        final Model known = itemModels.get(item);
        if (known != null) {
            return known;
        }
        final Model model = new Model("lotomation:item/" + item);
        final MeshData sprite = spriteMesh(item);
        if (sprite != null) {
            materials.add(sprite.getMaterial());
            GraphicsManager.getScene().getMaterialCache().addMaterial(sprite.getMaterial());
            model.getMeshDataList().add(sprite);
        }
        for (Entry part :
                sprite != null
                        ? new Entry[0]
                        : drawn(item, null, Orientation.IDENTITY, false).parts()) {
            // Its own copy, not triplanar: that is for the world's sections and their levels of
            // detail
            final Material material = new Material().setValues(part.material());
            material.setTexture(part.material().getTexture());
            material.setNormalMap(part.material().getNormalMap());
            material.setEmissiveMap(part.material().getEmissiveMap());
            material.setTriplanar(false);
            GraphicsManager.getScene().getMaterialCache().addMaterial(material);
            materials.add(material);
            final MeshData shape = part.shape();
            final MeshData mesh =
                    new MeshData(
                            shape.getAabbMin(),
                            shape.getAabbMax(),
                            shape.getVertexCount(),
                            shape.getVertexData(),
                            shape.getIndices(),
                            0,
                            new byte[0]);
            mesh.setMaterial(material);
            model.getMeshDataList().add(mesh);
        }
        GraphicsManager.getScene().getMaterialCache().setDirty(true);
        graphics.meshes().register(model);
        GraphicsManager.getScene().addModel(model);
        itemModels.put(item, model);
        return model;
    }

    /**
     * An item's own look, which wins over its block's look for a block's item, as a torch's item is
     * a picture of a torch rather than its small block.
     *
     * @param item The item's full name.
     * @return The look, or empty for items without one or whose look names no picture.
     */
    private Optional<ItemLook> itemLook(@NonNull String item) {
        return looks.itemLook(item).filter(look -> look.texture() != null);
    }

    /**
     * An item's picture, for items with an item look: what its icon shows.
     *
     * @param item The item's full name.
     * @return The picture, or null for items without an item look, or whose picture is missing.
     */
    public BufferedImage itemPicture(@NonNull String item) {
        return itemLook(item).map(look -> looks.image(look.texture())).orElse(null);
    }

    /**
     * An item's picture made into a model a pixel thick, with its own material, for items with an
     * item look.
     *
     * @param item The item's full name.
     * @return The mesh, or null for items without an item look, or whose picture is missing or
     *     clear.
     */
    private MeshData spriteMesh(@NonNull String item) {
        final ItemLook look = itemLook(item).orElse(null);
        final BufferedImage image = look == null ? null : looks.image(look.texture());
        final MeshData mesh = image == null ? null : SpriteMesh.extrude(image);
        if (mesh == null) {
            return null;
        }
        final Material material =
                surface(look.texture(), look.material(), false, TextureWrap.CLAMP);
        material.setTriplanar(false);
        mesh.setMaterial(material);
        return mesh;
    }

    /**
     * What an item's icon is drawn from: its block's look, its own model unturned, as an item lying
     * in the world is drawn. Nothing is uploaded or added to the scene.
     *
     * @param item The item's full name.
     * @return The model's parts, or none for items that aren't blocks, blocks without a look, and
     *     fluids, which keep the icon made from their name.
     */
    public List<IconRaster.Part> iconParts(@NonNull String item) {
        final BlockLook look = looks.look(item).orElse(null);
        if (look == null || look.isFluid()) {
            return List.of();
        }
        final String modelName = look.modelOf(null);
        final MeshData shape = modelName == null ? null : looks.model(modelName);
        if (shape == null) {
            final MeshData box =
                    com.ikalagaming.graphics.benchmark.BlockMeshes.box(
                            new float[] {BOX_MIN.x, BOX_MIN.y, BOX_MIN.z},
                            new float[] {BOX_MAX.x, BOX_MAX.y, BOX_MAX.z},
                            null);
            return List.of(
                    iconPart(
                            box,
                            0,
                            box.getIndices().length / 3,
                            new BlockLook.Slot(look.texture(), look.material()),
                            false));
        }
        final List<SlotSection.Slot> slots = looks.slots(modelName);
        if (slots.isEmpty()) {
            return List.of(
                    iconPart(shape, 0, shape.getIndices().length / 3, look.slot(null), false));
        }
        final List<IconRaster.Part> made = new ArrayList<>(slots.size());
        for (SlotSection.Slot slot : slots) {
            made.add(
                    iconPart(
                            shape,
                            slot.firstTriangle(),
                            slot.triangleCount(),
                            look.slot(slot.name()),
                            true));
        }
        return made;
    }

    /**
     * One part of an icon, colored as its material would be.
     *
     * @param shape The model.
     * @param firstTriangle The part's first triangle.
     * @param triangleCount How many it has.
     * @param fill Its texture and material.
     * @param repeat Whether its texture coordinates wrap around.
     * @return The part: its texture, a light gray if the texture is missing, or else the material's
     *     base color.
     */
    private IconRaster.Part iconPart(
            @NonNull MeshData shape,
            int firstTriangle,
            int triangleCount,
            BlockLook.@NonNull Slot fill,
            boolean repeat) {
        final BufferedImage image = fill.texture() == null ? null : looks.image(fill.texture());
        final int color;
        if (fill.texture() != null) {
            color = srgb(MISSING_GRAY, MISSING_GRAY, MISSING_GRAY);
        } else {
            final Material values =
                    fill.material() == null ? null : looks.material(fill.material());
            final org.joml.Vector4f base =
                    (values != null ? values : MaterialText.defaults()).getBaseColor();
            color = srgb(base.x, base.y, base.z);
        }
        return new IconRaster.Part(shape, firstTriangle, triangleCount, image, color, repeat);
    }

    /**
     * An opaque sRGB color from a linear one.
     *
     * @param red Red, linear, 0 to 1.
     * @param green Green.
     * @param blue Blue.
     * @return The color, 0xAARRGGBB.
     */
    static int srgb(float red, float green, float blue) {
        return 0xFF00_0000
                | srgbChannel(red) << RED_SHIFT
                | srgbChannel(green) << GREEN_SHIFT
                | srgbChannel(blue);
    }

    /**
     * One channel encoded as sRGB.
     *
     * @param linear The linear value, 0 to 1.
     * @return The byte value, 0 to 255.
     */
    private static int srgbChannel(float linear) {
        final double clamped = Math.clamp(linear, 0.0, 1.0);
        final double encoded =
                clamped <= 0.003_130_8
                        ? clamped * 12.92
                        : 1.055 * Math.pow(clamped, 1 / 2.4) - 0.055;
        return (int) Math.round(encoded * CHANNEL_MAX);
    }

    /**
     * Give a material top and bottom variants where its faces show a different part of its texture
     * on faces pointing up or down once turned, as grass shows its top and its dirt bottom. They
     * draw the same up close, since the model's texture coordinates choose the part; far away,
     * where a block is flat colors by direction, each is the color of its own part.
     *
     * @param material The material, its sides'.
     * @param shape The model.
     * @param texture The texture's name.
     * @param firstTriangle The first of the material's triangles.
     * @param triangleCount How many it has.
     * @param turn How the model is turned.
     * @param repeat Whether its texture coordinates wrap around.
     */
    private void faceVariants(
            @NonNull Material material,
            @NonNull MeshData shape,
            @NonNull String texture,
            int firstTriangle,
            int triangleCount,
            @NonNull Orientation turn,
            boolean repeat) {
        final BufferedImage image = looks.image(texture);
        if (image == null) {
            return;
        }
        final FaceAverages averages =
                FaceAverages.of(shape, image, firstTriangle, triangleCount, turn, repeat);
        final Vector3f side = averages.side();
        final boolean upDiffers = averages.up() != null && !FaceAverages.same(averages.up(), side);
        final boolean downDiffers =
                averages.down() != null && !FaceAverages.same(averages.down(), side);
        if (!upDiffers && !downDiffers) {
            return;
        }
        if (side != null) {
            material.setAverageColor(side);
        }
        if (upDiffers) {
            material.setTop(variant(material, averages.up()));
        }
        if (downDiffers) {
            material.setBottom(variant(material, averages.down()));
        }
    }

    /**
     * A copy of a material, its textures too, that averages to another color far away.
     *
     * @param material The material.
     * @param average The color, linear.
     * @return The copy.
     */
    private static Material variant(@NonNull Material material, @NonNull Vector3f average) {
        final Material out = new Material().setValues(material);
        out.setTexture(material.getTexture());
        out.setEmissiveMap(material.getEmissiveMap());
        out.setNormalMap(material.getNormalMap());
        out.setOcclusionRoughnessMetal(material.getOcclusionRoughnessMetal());
        out.setAverageColor(new Vector3f(average));
        return out;
    }

    /**
     * A material and its top and bottom variants, if it has them.
     *
     * @param material The material.
     * @return Each, once.
     */
    private static List<Material> faceMaterials(@NonNull Material material) {
        final List<Material> out = new ArrayList<>();
        out.add(material);
        if (material.getTop() != null) {
            out.add(material.getTop());
        }
        if (material.getBottom() != null) {
            out.add(material.getBottom());
        }
        return out;
    }

    /**
     * One surface's material: the named material's values under its texture.
     *
     * @param texture The texture name, or null for none.
     * @param named The material name, or null for the default.
     * @param fluid Whether the block is a fluid, which is see-through without a material.
     * @param wrap How the texture is sampled past its edges.
     * @return The material: the material file's base color without a texture, or a plain light gray
     *     if the texture is missing.
     */
    private Material surface(
            String texture, String named, boolean fluid, @NonNull TextureWrap wrap) {
        final Material values = named == null ? null : looks.material(named);
        final Material material = new Material();
        if (values != null) {
            material.setValues(values);
        } else {
            material.setValues(MaterialText.defaults());
            if (fluid) {
                material.setTransparency(Material.Transparency.TRANSLUCENT);
            }
        }
        if (texture != null) {
            final TextureHandle handle = looks.texture(texture, wrap);
            if (handle != null) {
                material.setTexture(handle);
                material.setNormalMap(looks.normalMap(texture, wrap));
                material.getBaseColor().set(Material.DEFAULT_COLOR);
            } else {
                material.getBaseColor().set(MISSING_GRAY, MISSING_GRAY, MISSING_GRAY, 1);
            }
        }
        final Vector3f glow = material.getEmissive();
        if (glow.x > 0 || glow.y > 0 || glow.z > 0) {
            // Glows in its own color: the texture's, if it has one
            material.setEmissiveMap(material.getTexture());
        }
        return material;
    }

    /**
     * A placeholder block's material, in its slice view color.
     *
     * @param block The block name.
     * @param fluid Whether it is a fluid, drawn see-through.
     * @return The material.
     */
    private static Material placeholderMaterial(@NonNull String block, boolean fluid) {
        final int rgb = Colormaps.categorical(block);
        Material material = new Material();
        material.getBaseColor()
                .set(
                        ((rgb >> RED_SHIFT) & CHANNEL_MASK) / CHANNEL_MAX,
                        ((rgb >> GREEN_SHIFT) & CHANNEL_MASK) / CHANNEL_MAX,
                        (rgb & CHANNEL_MASK) / CHANNEL_MAX,
                        fluid ? FLUID_OPACITY : 1);
        material.setRoughness(fluid ? FLUID_ROUGHNESS : ROUGHNESS);
        material.setSpecular(fluid ? FLUID_SPECULAR : MaterialText.DEFAULT_SPECULAR);
        material.setTransparency(
                fluid ? Material.Transparency.TRANSLUCENT : Material.Transparency.OPAQUE);
        return material;
    }

    /**
     * Remove every material from the scene. Safe from any thread, since the material cache locks.
     */
    public void removeMaterials() {
        final Scene scene = GraphicsManager.getScene();
        if (scene != null) {
            materials.forEach(scene.getMaterialCache()::removeMaterial);
            scene.getMaterialCache().setDirty(true);
        }
        materials.clear();
        fills.clear();
    }

    /** Release every mesh and remove every material. Render thread. */
    @Override
    public void close() {
        if (!graphics.isClosed()) {
            cubes.values().forEach(entry -> graphics.meshes().release(entry.mesh()));
            parts.values().forEach(entry -> graphics.meshes().release(entry.mesh()));
            final Scene scene = GraphicsManager.getScene();
            if (scene != null) {
                itemModels.values().forEach(model -> scene.removeModel(model.getId()));
            }
        }
        itemModels.clear();
        looks.close();
        cubes.clear();
        parts.clear();
        drawn.clear();
        removeMaterials();
    }
}
