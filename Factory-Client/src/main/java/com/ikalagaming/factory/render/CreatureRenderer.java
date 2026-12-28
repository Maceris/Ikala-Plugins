package com.ikalagaming.factory.render;

import com.ikalagaming.factory.client.ClientCreatures;
import com.ikalagaming.factory.client.Definitions;
import com.ikalagaming.factory.client.EntityList;
import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.world.CreatureKind;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.InstanceHandle;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.scene.debug.DebugLabel;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws the creatures this client knows of. Until creatures have character looks, each is a box the
 * size of its collision box in its kind's color, unturned, so what is drawn is exactly what moves.
 * With the F3 entity boxes on, each also shows its kind's name above it. See the Creatures design
 * doc, "Looks". Render thread only.
 */
public final class CreatureRenderer implements AutoCloseable {

    /** The color of a kind this client doesn't know, as 0xRRGGBB: a mid gray. */
    static final int UNKNOWN_COLOR = 0x808080;

    /** How far above a creature's head its name shows, in meters. */
    private static final double LABEL_GAP = 0.3;

    /** How rough the boxes are. */
    private static final float ROUGHNESS = 0.8f;

    /** Floats per vertex: position, normal, tangent, bitangent, texture coordinates. */
    private static final int STRIDE = 14;

    /** Each face: its normal, then the two axes across it. */
    private static final int[][][] FACES = {
        {{1, 0, 0}, {0, 0, -1}, {0, 1, 0}},
        {{-1, 0, 0}, {0, 0, 1}, {0, 1, 0}},
        {{0, 1, 0}, {1, 0, 0}, {0, 0, -1}},
        {{0, -1, 0}, {1, 0, 0}, {0, 0, 1}},
        {{0, 0, 1}, {1, 0, 0}, {0, 1, 0}},
        {{0, 0, -1}, {-1, 0, 0}, {0, 1, 0}}
    };

    /** A face's corners, as steps along its two axes, counterclockwise from outside. */
    private static final int[][] CORNERS = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};

    /** The largest value of a color channel. */
    private static final float CHANNEL_MAX = 255f;

    /** Whether names are drawn, with the F3 entity boxes. */
    private static volatile boolean labels;

    /**
     * A kind's look: its model and body.
     *
     * @param model The box model.
     * @param body The body it is sized to.
     */
    private record Look(Model model, Body body) {}

    /** A creature's box in the scene. */
    @RequiredArgsConstructor
    private static final class Shown implements EntityList.Entry {
        /** Its entity. */
        private final long id;

        /** Its kind. */
        private final String kind;

        /** The box. */
        private final InstanceHandle instance;

        /** The last update it was drawn in. */
        private long seen;

        @Override
        public long id() {
            return id;
        }
    }

    /** Draws. */
    private final GraphicsContext graphics;

    /** Each kind's look, made the first time it is drawn. */
    private final Map<String, Look> looks = new HashMap<>();

    /** The materials made, to remove when done. */
    private final List<Material> materials = new ArrayList<>();

    /** Each creature's box in the scene, by entity. */
    private final EntityList<Shown> shown = new EntityList<>();

    /** How many updates there have been. */
    private long updates;

    /** Where the creature being drawn is, kept to be used again. */
    private final Vector3d position = new Vector3d();

    /** How every box is turned: not at all. */
    private final Quaternionf none = new Quaternionf();

    /**
     * Draw creatures.
     *
     * @param graphics The graphics to draw with.
     */
    public CreatureRenderer(@NonNull GraphicsContext graphics) {
        this.graphics = graphics;
    }

    /**
     * Show creatures' kind names above them or not.
     *
     * @param show True to show them.
     */
    public static void setLabels(boolean show) {
        labels = show;
    }

    /**
     * Move the boxes to where the creatures are drawn this frame, adding and removing boxes for
     * creatures that came and went.
     *
     * @param creatures The creatures.
     * @param clientFrame The client's frame being drawn, with how far into the next one it is.
     */
    public void update(@NonNull ClientCreatures creatures, double clientFrame) {
        if (graphics.isClosed()) {
            return;
        }
        ++updates;
        final List<ClientCreatures.Drawn> drawn = creatures.drawn(clientFrame);
        for (int i = 0; i < drawn.size(); ++i) {
            final ClientCreatures.Drawn creature = drawn.get(i);
            final Look look = look(creature.kind());
            position.set(creature.x(), creature.y(), creature.z());
            Shown box = shown.find(creature.id());
            if (box != null && box.kind.equals(creature.kind())) {
                graphics.instances().transform(box.instance, position, none, 1);
            } else {
                if (box != null) {
                    graphics.instances().remove(box.instance);
                }
                box =
                        new Shown(
                                creature.id(),
                                creature.kind(),
                                graphics.instances().place(look.model(), position, none, 1));
                shown.put(box);
            }
            box.seen = updates;
            if (labels) {
                final double height = (double) look.body().height() / Fixed.ONE;
                graphics.debug()
                        .label(
                                new DebugLabel(
                                        new Vector3d(
                                                creature.x(),
                                                creature.y() + height + LABEL_GAP,
                                                creature.z()),
                                        creature.kind()));
            }
        }
        for (int i = shown.size() - 1; i >= 0; --i) {
            if (shown.get(i).seen != updates) {
                graphics.instances().remove(shown.remove(i).instance);
            }
        }
    }

    /**
     * How many creatures have a box in the scene.
     *
     * @return The count.
     */
    public int shownCount() {
        return shown.size();
    }

    /**
     * A kind's look, made the first time: a box of its body in its color, or a player-sized gray
     * box for a kind this client doesn't have.
     *
     * @param kind The kind's full name.
     * @return The look.
     */
    private Look look(@NonNull String kind) {
        final Look known = looks.get(kind);
        if (known != null) {
            return known;
        }
        final CreatureKind definition =
                Definitions.registries().getCreatureRegistry().find(kind).orElse(null);
        final Body body = definition == null ? Body.PLAYER : definition.body();
        final int rgb = definition == null ? UNKNOWN_COLOR : definition.color();
        final Material material = new Material();
        material.getBaseColor()
                .set(
                        ((rgb >> 16) & 0xFF) / CHANNEL_MAX,
                        ((rgb >> 8) & 0xFF) / CHANNEL_MAX,
                        (rgb & 0xFF) / CHANNEL_MAX,
                        1);
        material.setRoughness(ROUGHNESS);
        material.setTransparency(Material.Transparency.OPAQUE);
        final Scene scene = GraphicsManager.getScene();
        scene.getMaterialCache().addMaterial(material);
        scene.getMaterialCache().setDirty(true);
        materials.add(material);
        final MeshData mesh = boxMesh(body);
        mesh.setMaterial(material);
        final Model model = new Model("lotomation:creature/" + kind);
        model.getMeshDataList().add(mesh);
        graphics.meshes().register(model);
        scene.addModel(model);
        final Look look = new Look(model, body);
        looks.put(kind, look);
        return look;
    }

    /**
     * A box the size of a body, with its feet at the origin.
     *
     * @param body The body.
     * @return The mesh.
     */
    static MeshData boxMesh(@NonNull Body body) {
        final float half = (float) body.halfWidth() / Fixed.ONE;
        final float height = (float) body.height() / Fixed.ONE;
        final float[] min = {-half, 0, -half};
        final float[] max = {half, height, half};
        final float[] vertices = new float[FACES.length * CORNERS.length * STRIDE];
        final int[] indices = new int[FACES.length * 6];
        int vertex = 0;
        int index = 0;
        for (int[][] face : FACES) {
            final int first = vertex;
            for (int[] corner : CORNERS) {
                final int at = vertex * STRIDE;
                for (int axis = 0; axis < 3; ++axis) {
                    final int sign =
                            face[0][axis] + corner[0] * face[1][axis] + corner[1] * face[2][axis];
                    vertices[at + axis] = sign > 0 ? max[axis] : min[axis];
                    vertices[at + 3 + axis] = face[0][axis];
                    vertices[at + 6 + axis] = face[1][axis];
                    vertices[at + 9 + axis] = face[2][axis];
                }
                vertices[at + 12] = (corner[0] + 1) / 2f;
                vertices[at + 13] = (1 - corner[1]) / 2f;
                ++vertex;
            }
            indices[index++] = first;
            indices[index++] = first + 1;
            indices[index++] = first + 2;
            indices[index++] = first;
            indices[index++] = first + 2;
            indices[index++] = first + 3;
        }
        return new MeshData(
                new Vector3f(min[0], min[1], min[2]),
                new Vector3f(max[0], max[1], max[2]),
                vertex,
                vertices,
                indices,
                0,
                new byte[0]);
    }

    @Override
    public void close() {
        if (!graphics.isClosed()) {
            for (int i = 0; i < shown.size(); ++i) {
                graphics.instances().remove(shown.get(i).instance);
            }
            final Scene scene = GraphicsManager.getScene();
            if (scene != null) {
                looks.values().forEach(look -> scene.removeModel(look.model().getId()));
                materials.forEach(scene.getMaterialCache()::removeMaterial);
                scene.getMaterialCache().setDirty(true);
            }
        }
        shown.clear();
        looks.clear();
        materials.clear();
    }
}
