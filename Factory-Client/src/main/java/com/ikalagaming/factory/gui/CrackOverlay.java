package com.ikalagaming.factory.gui;

import com.ikalagaming.factory.client.ClientSession;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Breaking;
import com.ikalagaming.graphics.Format;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.InstanceHandle;
import com.ikalagaming.graphics.TextureFilter;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.TextureWrap;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.scene.Scene;

import lombok.NonNull;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Cracks over the block the player is breaking, growing in {@value #STAGES} stages as the break
 * goes on. A box just outside each box of the block's shape, cut out by a 16 x 16 crack texture
 * laid on each face by its place in the block, so cracks line up across faces and slabs show their
 * part. Lit like any surface. Only the player's own breaking for now. Main thread only.
 */
public final class CrackOverlay {

    /** How many stages the cracks grow in. */
    public static final int STAGES = 10;

    /** The texture's size in pixels, one per grid step. */
    static final int SIZE = BlockShape.CELL;

    /** How far the cracks stand off the block's faces, in meters, so they aren't hidden by them. */
    private static final float GAP = 0.002f;

    /** One grid step of a shape's boxes, in meters. */
    private static final float GRID = 1.0f / BlockShape.CELL;

    /** Floats per vertex: position, normal, tangent, bitangent, texture coordinates. */
    private static final int STRIDE = 14;

    /** The cracks' color, sRGB: a dark brownish gray. */
    private static final int[] CRACK_RGB = {38, 34, 30};

    /** How many cracks branch out. */
    private static final int BRANCHES = 6;

    /** How many steps each crack takes. */
    private static final int STEPS = 9;

    /** The seed of the crack pattern, the same every run. */
    private static final long SEED = 0x6C6F746FL;

    /** Each face: normal, then tangent (along u), then bitangent (against v), with t x b = n. */
    private static final int[][][] FACES = {
        {{1, 0, 0}, {0, 0, -1}, {0, 1, 0}},
        {{-1, 0, 0}, {0, 0, 1}, {0, 1, 0}},
        {{0, 1, 0}, {1, 0, 0}, {0, 0, -1}},
        {{0, -1, 0}, {1, 0, 0}, {0, 0, 1}},
        {{0, 0, 1}, {1, 0, 0}, {0, 1, 0}},
        {{0, 0, -1}, {-1, 0, 0}, {0, 1, 0}}
    };

    /** The corners of a face, as signs along its tangent and bitangent, counter-clockwise. */
    private static final int[][] CORNERS = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};

    /** The session being played, or null. */
    private final Supplier<ClientSession> session;

    /** Draws. */
    private final GraphicsContext graphics;

    /** Each stage's material, once made. */
    private final List<Material> materials = new ArrayList<>();

    /** The textures behind them. */
    private final List<TextureHandle> textures = new ArrayList<>();

    /** A model for each shape cracked so far. */
    private final Map<BlockShape, Model> models = new HashMap<>();

    /** The overlay showing, or null. */
    private InstanceHandle instance;

    /** The shape it shows. */
    private BlockShape shownShape;

    /** Where it shows. */
    private int shownX;

    /** Where it shows. */
    private int shownY;

    /** Where it shows. */
    private int shownZ;

    /** The stage it shows. */
    private int shownStage = -1;

    /**
     * Start showing cracks.
     *
     * @param graphics The graphics to draw with.
     * @param session The session being played, or null between games.
     */
    public CrackOverlay(
            @NonNull GraphicsContext graphics, @NonNull Supplier<ClientSession> session) {
        this.graphics = graphics;
        this.session = session;
        graphics.addFrameTask(this::update);
    }

    /**
     * The order crack pixels appear in: cracks branching from the middle, each a step further per
     * round, so every stage adds a little to each. Stage s shows the first {@link #shownBy} of
     * them.
     *
     * @return Pixel indices, y * {@value #SIZE} + x, without repeats.
     */
    static List<Integer> crackOrder() {
        final Random random = new Random(SEED);
        final int[][] at = new int[BRANCHES][2];
        final int[][] heading = new int[BRANCHES][2];
        final int[][] directions = {
            {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}
        };
        for (int i = 0; i < BRANCHES; ++i) {
            at[i][0] = SIZE / 2 + random.nextInt(3) - 1;
            at[i][1] = SIZE / 2 + random.nextInt(3) - 1;
            final int[] direction = directions[(i * directions.length / BRANCHES) % 8];
            heading[i][0] = direction[0];
            heading[i][1] = direction[1];
        }
        final Set<Integer> order = new LinkedHashSet<>();
        order.add(at[0][1] * SIZE + at[0][0]);
        for (int step = 0; step < STEPS; ++step) {
            for (int i = 0; i < BRANCHES; ++i) {
                if (random.nextInt(3) == 0) {
                    // Wander a little: turn an eighth either way
                    int index = 0;
                    while (directions[index][0] != heading[i][0]
                            || directions[index][1] != heading[i][1]) {
                        ++index;
                    }
                    final int turned = Math.floorMod(index + (random.nextBoolean() ? 1 : -1), 8);
                    heading[i][0] = directions[turned][0];
                    heading[i][1] = directions[turned][1];
                }
                final int x = at[i][0] + heading[i][0];
                final int y = at[i][1] + heading[i][1];
                if (x < 0 || y < 0 || x >= SIZE || y >= SIZE) {
                    continue;
                }
                at[i][0] = x;
                at[i][1] = y;
                order.add(y * SIZE + x);
            }
        }
        return new ArrayList<>(order);
    }

    /**
     * How many crack pixels a stage shows.
     *
     * @param stage The stage, 0 to {@value #STAGES} - 1.
     * @param total How many pixels the cracks have.
     * @return The count.
     */
    static int shownBy(int stage, int total) {
        return (int) Math.ceil((double) total * (stage + 1) / STAGES);
    }

    /** Show the cracks for the latest predicted frame. */
    private void update() {
        if (graphics.isClosed()) {
            return;
        }
        final ClientSession playing = session.get();
        final Breaking.State state = playing == null ? Breaking.State.NONE : playing.breaking();
        final int stage = state.stage(STAGES);
        if (stage < 0) {
            hide();
            return;
        }
        final BlockShape shape = playing.outlineAt(state.x(), state.y(), state.z());
        if (shape.boxCount() == 0) {
            hide();
            return;
        }
        if (materials.isEmpty()) {
            makeMaterials();
        }
        if (instance == null
                || !shape.equals(shownShape)
                || state.x() != shownX
                || state.y() != shownY
                || state.z() != shownZ) {
            hide();
            instance =
                    graphics.instances()
                            .place(
                                    model(shape),
                                    new Vector3d(state.x(), state.y(), state.z()),
                                    new Quaternionf(),
                                    1);
            shownShape = shape;
            shownX = state.x();
            shownY = state.y();
            shownZ = state.z();
            shownStage = -1;
        }
        if (stage != shownStage) {
            graphics.instances().setMaterial(instance, 0, materials.get(stage));
            shownStage = stage;
        }
    }

    /** Take the cracks away, if showing. */
    private void hide() {
        if (instance != null) {
            graphics.instances().remove(instance);
            instance = null;
            shownStage = -1;
        }
    }

    /** Make each stage's texture and material. */
    private void makeMaterials() {
        final List<Integer> order = crackOrder();
        final Scene scene = GraphicsManager.getScene();
        final ByteBuffer pixels = MemoryUtil.memCalloc(SIZE * SIZE * 4);
        try {
            for (int stage = 0; stage < STAGES; ++stage) {
                pixels.clear();
                for (int i = 0; i < SIZE * SIZE * 4; ++i) {
                    pixels.put(i, (byte) 0);
                }
                final int shown = Math.min(order.size(), shownBy(stage, order.size()));
                for (int i = 0; i < shown; ++i) {
                    final int at = order.get(i) * 4;
                    pixels.put(at, (byte) CRACK_RGB[0]);
                    pixels.put(at + 1, (byte) CRACK_RGB[1]);
                    pixels.put(at + 2, (byte) CRACK_RGB[2]);
                    pixels.put(at + 3, (byte) 255);
                }
                final TextureHandle texture =
                        graphics.textures()
                                .load(
                                        pixels,
                                        Format.R8G8B8A8_SRGB,
                                        SIZE,
                                        SIZE,
                                        TextureWrap.CLAMP,
                                        TextureFilter.PIXELS);
                textures.add(texture);
                final Material material = new Material();
                material.setTexture(texture);
                material.getBaseColor().set(Material.DEFAULT_COLOR);
                material.setTransparency(Material.Transparency.CUTOUT);
                material.setRoughness(0.95f);
                scene.getMaterialCache().addMaterial(material);
                materials.add(material);
            }
            scene.getMaterialCache().setDirty(true);
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }

    /**
     * The model for a shape, made the first time: one mesh, a box just outside each of its boxes.
     *
     * @param shape The shape.
     * @return The model.
     */
    private Model model(@NonNull BlockShape shape) {
        final Model known = models.get(shape);
        if (known != null) {
            return known;
        }
        final MeshData mesh = mesh(shape);
        mesh.setMaterial(materials.getFirst());
        final Model model = new Model("lotomation:crack/" + models.size());
        model.getMeshDataList().add(mesh);
        graphics.meshes().register(model);
        GraphicsManager.getScene().addModel(model);
        models.put(shape, model);
        return model;
    }

    /**
     * The mesh for a shape, positioned from the block's lowest corner.
     *
     * @param shape The shape, with at least one box.
     * @return The mesh.
     */
    static MeshData mesh(@NonNull BlockShape shape) {
        final int boxes = shape.boxCount();
        final float[] vertices = new float[boxes * FACES.length * 4 * STRIDE];
        final int[] indices = new int[boxes * FACES.length * 6];
        int vertex = 0;
        int index = 0;
        for (int box = 0; box < boxes; ++box) {
            final float[] min = {
                shape.get(box, BlockShape.MIN_X) * GRID,
                shape.get(box, BlockShape.MIN_Y) * GRID,
                shape.get(box, BlockShape.MIN_Z) * GRID
            };
            final float[] max = {
                shape.get(box, BlockShape.MAX_X) * GRID,
                shape.get(box, BlockShape.MAX_Y) * GRID,
                shape.get(box, BlockShape.MAX_Z) * GRID
            };
            for (int[][] face : FACES) {
                final int first = vertex;
                for (int[] corner : CORNERS) {
                    final float[] point = new float[3];
                    for (int axis = 0; axis < 3; ++axis) {
                        final int sign =
                                face[0][axis]
                                        + corner[0] * face[1][axis]
                                        + corner[1] * face[2][axis];
                        point[axis] = sign > 0 ? max[axis] : min[axis];
                    }
                    final int at = vertex * STRIDE;
                    for (int axis = 0; axis < 3; ++axis) {
                        final int sign =
                                face[0][axis]
                                        + corner[0] * face[1][axis]
                                        + corner[1] * face[2][axis];
                        vertices[at + axis] = point[axis] + Integer.signum(sign) * GAP;
                        vertices[at + 3 + axis] = face[0][axis];
                        vertices[at + 6 + axis] = face[1][axis];
                        vertices[at + 9 + axis] = face[2][axis];
                    }
                    vertices[at + 12] = along(point, face[1]);
                    vertices[at + 13] = 1 - along(point, face[2]);
                    ++vertex;
                }
                indices[index++] = first;
                indices[index++] = first + 1;
                indices[index++] = first + 2;
                indices[index++] = first;
                indices[index++] = first + 2;
                indices[index++] = first + 3;
            }
        }
        float[] low = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
        float[] high = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (int v = 0; v < vertex; ++v) {
            for (int axis = 0; axis < 3; ++axis) {
                low[axis] = Math.min(low[axis], vertices[v * STRIDE + axis]);
                high[axis] = Math.max(high[axis], vertices[v * STRIDE + axis]);
            }
        }
        return new MeshData(
                new Vector3f(low[0], low[1], low[2]),
                new Vector3f(high[0], high[1], high[2]),
                vertex,
                vertices,
                indices,
                0,
                new byte[0]);
    }

    /**
     * How far along an axis a point in the block's cell is, from the side the axis points away
     * from.
     *
     * @param point The point, 0 to 1 on each axis.
     * @param axis A unit axis, positive or negative.
     * @return 0 to 1.
     */
    private static float along(float[] point, int[] axis) {
        float sum = 0;
        boolean negative = false;
        for (int i = 0; i < 3; ++i) {
            sum += point[i] * axis[i];
            negative |= axis[i] < 0;
        }
        return negative ? 1 + sum : sum;
    }
}
