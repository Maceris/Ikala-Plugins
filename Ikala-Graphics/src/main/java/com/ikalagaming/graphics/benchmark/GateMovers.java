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
 * Boxes moving the way mobs and dropped items do, for the gate's {@code .movers=x,y,z} option, to
 * look for ghosting behind moving things: a ring of crates going round the point at a run, turning
 * to face their way, and a row of smaller boxes spinning in place in front of it. Each moves every
 * frame; with {@code .taaView=true} the history view shows where anti-aliasing had to start over.
 */
public final class GateMovers {

    /** How many crates go round. */
    private static final int RING_COUNT = 8;

    /** How far from the point the ring goes round, in meters. */
    private static final double RING_RADIUS = 5;

    /** How fast the ring's crates go, in meters a second: a run. */
    private static final double RING_SPEED = 5;

    /** How many boxes spin in place. */
    private static final int SPIN_COUNT = 5;

    /** How far apart the spinning boxes are, in meters. */
    private static final double SPIN_SPACING = 1.5;

    /** How many turns a second the spinning boxes make. */
    private static final double SPIN_TURNS_PER_SECOND = 0.5;

    /** How high above the point the boxes float, in meters, clear of the ground. */
    private static final double HEIGHT = 1;

    /** The crates' size, in meters. */
    private static final float CRATE_SIZE = 0.8f;

    /** The spinning boxes' size, relative to the crates. */
    private static final float SPIN_SCALE = 0.5f;

    /** Nanoseconds in a second. */
    private static final double NANOS_PER_SECOND = 1e9;

    /** The context everything is made under. */
    @NonNull private final GraphicsContext graphics;

    /** The point everything goes round, raised to the boxes' height. */
    private final Vector3d middle = new Vector3d();

    /** The crates' model, or null before placing. */
    @Nullable private Model model;

    /** The crates' material. */
    @Nullable private Material material;

    /** The ring's crates. */
    private final List<InstanceHandle> ring = new ArrayList<>();

    /** The boxes spinning in place. */
    private final List<InstanceHandle> spinners = new ArrayList<>();

    /** When the boxes were placed, from {@link System#nanoTime()}. */
    private long startNanos;

    /** Where a box goes this frame, kept. Render thread. */
    private final Vector3d at = new Vector3d();

    /** How a box is turned this frame, kept. Render thread. */
    private final Quaternionf turn = new Quaternionf();

    /**
     * Set up, placing nothing yet.
     *
     * @param graphics The context everything is made under.
     */
    public GateMovers(@NonNull GraphicsContext graphics) {
        this.graphics = graphics;
    }

    /**
     * Place the boxes. Render thread.
     *
     * @param scene The scene, whose material cache and models take the crates'.
     * @param point The point they go round, on the ground.
     */
    public void place(@NonNull Scene scene, @NonNull Vector3dc point) {
        release(scene);
        middle.set(point).add(0, HEIGHT, 0);
        material = new Material();
        // A warm, mid gray crate color, light enough to show trails against dark ground
        material.getBaseColor().set(0.55f, 0.35f, 0.2f, 1);
        scene.getMaterialCache().addMaterial(material);
        final float half = CRATE_SIZE / 2;
        final MeshData mesh =
                BlockMeshes.box(
                        new float[] {-half, -half, -half},
                        new float[] {half, half, half},
                        material);
        graphics.meshes().register(mesh);
        model = new Model("gate-movers");
        model.getMeshDataList().add(mesh);
        scene.addModel(model);
        for (int i = 0; i < RING_COUNT; ++i) {
            ring.add(graphics.instances().place(model, middle, new Quaternionf(), 1));
        }
        for (int i = 0; i < SPIN_COUNT; ++i) {
            at.set(middle).add((i - (SPIN_COUNT - 1) / 2.0) * SPIN_SPACING, 0, 0);
            spinners.add(graphics.instances().place(model, at, new Quaternionf(), SPIN_SCALE));
        }
        startNanos = System.nanoTime();
        step();
    }

    /** Move the boxes for this frame. Render thread. */
    public void step() {
        if (model == null || graphics.isClosed()) {
            return;
        }
        final double seconds = (System.nanoTime() - startNanos) / NANOS_PER_SECOND;
        final double travelled = RING_SPEED * seconds / RING_RADIUS;
        for (int i = 0; i < ring.size(); ++i) {
            final double angle = travelled + 2 * Math.PI * i / ring.size();
            at.set(middle).add(Math.cos(angle) * RING_RADIUS, 0, Math.sin(angle) * RING_RADIUS);
            // Facing along the way round
            turn.rotationY((float) (-angle));
            graphics.instances().transform(ring.get(i), at, turn, Float.NaN);
        }
        final double spin = 2 * Math.PI * SPIN_TURNS_PER_SECOND * seconds;
        for (int i = 0; i < spinners.size(); ++i) {
            turn.rotationYXZ((float) (spin + i), (float) (spin * 0.5), 0);
            graphics.instances().rotate(spinners.get(i), turn);
        }
    }

    /**
     * Remove the boxes and their model. Render thread.
     *
     * @param scene The scene they were placed in, or null if it is gone.
     */
    public void release(@Nullable Scene scene) {
        if (model == null) {
            return;
        }
        if (!graphics.isClosed()) {
            for (InstanceHandle handle : ring) {
                graphics.instances().remove(handle);
            }
            for (InstanceHandle handle : spinners) {
                graphics.instances().remove(handle);
            }
        }
        ring.clear();
        spinners.clear();
        if (scene != null) {
            scene.removeModel(model.getId());
            if (material != null) {
                scene.getMaterialCache().removeMaterial(material);
            }
        }
        model = null;
        material = null;
    }
}
