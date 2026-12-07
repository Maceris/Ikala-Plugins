package com.ikalagaming.graphics.benchmark;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.InstanceHandle;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.scene.Scene;

import lombok.NonNull;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;

/**
 * Rows of tori for the gate's {@code .shadingTest=x,y,z} option, to look at how materials shade on
 * a curved surface: a row of dark blue velvet going from no sheen to full sheen, along x from the
 * point, and behind it, along z, a row of brown fibers wound around each torus going from none to
 * all of the light scattered between fibers, and 4 m behind that, smaller tori like fur boot cuffs,
 * their fur longer from one to the next. Each torus stands upright, facing along z.
 */
public final class GateShading {

    /** How many tori a row holds. */
    private static final int COUNT = 5;

    /** How far apart the tori are along x, in meters; each is 3.3 m across. */
    private static final double SPACING = 3.6;

    /** The velvet's base color, in sRGB. */
    private static final float[] VELVET = {0.12f, 0.16f, 0.45f};

    /** The velvet's roughness. */
    private static final float VELVET_ROUGHNESS = 0.6f;

    /** How far behind the velvet the fibers are, along z, in meters. */
    private static final double FIBER_ROW = 4;

    /** The fibers' base color, in sRGB. */
    private static final float[] FIBER = {0.45f, 0.28f, 0.15f};

    /** The fibers' roughness. */
    private static final float FIBER_ROUGHNESS = 0.35f;

    /** How much smaller the furred tori are, about 0.4 m tall. */
    private static final float CUFF_SCALE = 0.12f;

    /** How far apart the furred tori are along x, in meters. */
    private static final double CUFF_SPACING = 0.6;

    /** The furred tori's fur lengths, in meters. */
    private static final float[] FUR_LENGTHS = {0.004f, 0.008f, 0.015f, 0.025f, 0.04f};

    /** How many strands grow across the furred tori's texture, about 1.5 mm apart. */
    private static final float FUR_DENSITY = 600;

    /** The fur's base color, in sRGB, a fox's orange. */
    private static final float[] FUR = {0.75f, 0.38f, 0.12f};

    /** How much of the fur's light scatters between strands. */
    private static final float FUR_SCATTER = 0.6f;

    /** The context everything is made under. */
    @NonNull private final GraphicsContext graphics;

    /** The models placed, one per material. */
    private final List<Model> models = new ArrayList<>();

    /** The materials, to take out of the cache again. */
    private final List<Material> materials = new ArrayList<>();

    /** The tori. */
    private final List<InstanceHandle> instances = new ArrayList<>();

    /**
     * Set up, placing nothing yet.
     *
     * @param graphics The context everything is made under.
     */
    public GateShading(@NonNull GraphicsContext graphics) {
        this.graphics = graphics;
    }

    /**
     * Place the tori. Render thread.
     *
     * @param scene The scene, whose material cache and models take theirs.
     * @param point Where the row starts, on the ground.
     */
    public void place(@NonNull Scene scene, @NonNull Vector3dc point) {
        release(scene);
        final Vector3d at = new Vector3d();
        for (int i = 0; i < COUNT; ++i) {
            final float share = (float) i / (COUNT - 1);
            final Material velvet = TestMeshes.material();
            velvet.getBaseColor().set(VELVET[0], VELVET[1], VELVET[2], 1);
            velvet.setRoughness(VELVET_ROUGHNESS);
            velvet.setSheen(share);
            add(scene, velvet, "gate-shading-velvet-" + i, at.set(point).add(i * SPACING, 0, 0));
            final Material fiber = TestMeshes.material();
            fiber.getBaseColor().set(FIBER[0], FIBER[1], FIBER[2], 1);
            fiber.setRoughness(FIBER_ROUGHNESS);
            fiber.setFiber(true);
            fiber.setSubsurface(share);
            add(
                    scene,
                    fiber,
                    "gate-shading-fiber-" + i,
                    at.set(point).add(i * SPACING, 0, FIBER_ROW));
            final Material fur = TestMeshes.material();
            fur.getBaseColor().set(FUR[0], FUR[1], FUR[2], 1);
            fur.setRoughness(FIBER_ROUGHNESS);
            fur.setFiber(true);
            fur.setSubsurface(FUR_SCATTER);
            fur.setFurLength(FUR_LENGTHS[i]);
            fur.setFurDensity(FUR_DENSITY);
            add(
                    scene,
                    fur,
                    "gate-shading-fur-" + i,
                    at.set(point).add(i * CUFF_SPACING, 0, 2 * FIBER_ROW),
                    CUFF_SCALE);
        }
    }

    /** Place one torus of a material, full size. */
    private void add(Scene scene, Material material, String name, Vector3dc at) {
        add(scene, material, name, at, 1);
    }

    /** Place one torus of a material, scaled; scaled ones have even texels. */
    private void add(Scene scene, Material material, String name, Vector3dc at, float scale) {
        scene.getMaterialCache().addMaterial(material);
        final MeshData mesh = TestMeshes.torus(material, scale != 1);
        graphics.meshes().register(mesh);
        final Model model = new Model(name);
        model.getMeshDataList().add(mesh);
        scene.addModel(model);
        instances.add(graphics.instances().place(model, at, new Quaternionf(), scale));
        models.add(model);
        materials.add(material);
    }

    /**
     * Remove the tori and their models. Render thread.
     *
     * @param scene The scene they were placed in, or null if it is gone.
     */
    public void release(@Nullable Scene scene) {
        if (!graphics.isClosed()) {
            for (InstanceHandle handle : instances) {
                graphics.instances().remove(handle);
            }
        }
        instances.clear();
        if (scene != null) {
            for (Model model : models) {
                scene.removeModel(model.getId());
            }
            for (Material material : materials) {
                scene.getMaterialCache().removeMaterial(material);
            }
        }
        models.clear();
        materials.clear();
    }
}
