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
 * all of the light scattered between fibers. In front of the velvet, polished steel, and behind the
 * fibers, glossy red paint, each going from a mirror to as rough as Ultra quality traces
 * reflections for, to look at reflections. Each torus stands upright, facing along z.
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

    /** The steel's base color, in sRGB. */
    private static final float[] STEEL = {0.85f, 0.85f, 0.88f};

    /** The paint's base color, in sRGB. */
    private static final float[] PAINT = {0.6f, 0.06f, 0.05f};

    /** The roughest of the steel and paint, the first being a mirror. */
    private static final float GLOSS_ROUGHNESS = 0.5f;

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
            final Material steel = TestMeshes.material();
            steel.getBaseColor().set(STEEL[0], STEEL[1], STEEL[2], 1);
            steel.setRoughness(share * GLOSS_ROUGHNESS);
            steel.setMetallic(1);
            add(
                    scene,
                    steel,
                    "gate-shading-steel-" + i,
                    at.set(point).add(i * SPACING, 0, -FIBER_ROW));
            final Material paint = TestMeshes.material();
            paint.getBaseColor().set(PAINT[0], PAINT[1], PAINT[2], 1);
            paint.setRoughness(share * GLOSS_ROUGHNESS);
            add(
                    scene,
                    paint,
                    "gate-shading-paint-" + i,
                    at.set(point).add(i * SPACING, 0, 2 * FIBER_ROW));
        }
    }

    /** Place one torus of a material. */
    private void add(Scene scene, Material material, String name, Vector3dc at) {
        scene.getMaterialCache().addMaterial(material);
        final MeshData mesh = TestMeshes.torus(material);
        graphics.meshes().register(mesh);
        final Model model = new Model(name);
        model.getMeshDataList().add(mesh);
        scene.addModel(model);
        instances.add(graphics.instances().place(model, at, new Quaternionf(), 1));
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
