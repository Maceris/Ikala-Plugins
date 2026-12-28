package com.ikalagaming.graphics.scene;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.scene.lights.AmbientLight;
import com.ikalagaming.graphics.scene.lights.DirectionalLight;

import lombok.Getter;
import lombok.NonNull;
import org.joml.Vector3f;

/**
 * The scene set up to show something for a while, such as a tool's preview: lit by a sun of its own
 * and drawn by a pipeline of its own, with the lights and pipeline from before put back at the end.
 *
 * <p>Making one only takes note of what is there; {@link #show} changes it. Render thread only.
 */
public final class StagedScene {
    /** The sun's color. */
    private static final Vector3f SUN_COLOR = new Vector3f(1, 0.97f, 0.9f);

    /** Where the sun's light goes. */
    private static final Vector3f SUN_DIRECTION = new Vector3f(0.4f, -0.8f, 0.45f);

    /** The sun's intensity. */
    private static final float SUN_INTENSITY = LightUnits.physical(3);

    /** The ambient light's intensity. */
    private static final float AMBIENT_INTENSITY = LightUnits.physical(0.3f);

    /** The scene. */
    private final Scene scene;

    /**
     * The pipeline from before, which is put back at the end.
     *
     * @return Its configuration.
     */
    @Getter private final RenderConfig previousPipeline;

    /** The sun from before. */
    private final DirectionalLight previousSun;

    /** The ambient light from before. */
    private final AmbientLight previousAmbient;

    /**
     * Take note of the scene's lights and the pipeline, to put them back later.
     *
     * @param scene The scene.
     */
    public StagedScene(@NonNull Scene scene) {
        this.scene = scene;
        previousPipeline = GraphicsManager.getPipelineConfig();
        previousSun = scene.getSceneLights().getDirLight();
        previousAmbient = scene.getSceneLights().getAmbientLight();
    }

    /**
     * Light the scene with a high sun and some light from all around, and draw it with a pipeline.
     *
     * @param pipeline The pipeline's configuration.
     */
    public void show(@NonNull RenderConfig pipeline) {
        show(
                pipeline,
                // Copies, since the lighting panel edits a light's color and direction in place
                new DirectionalLight(
                        new Vector3f(SUN_COLOR), new Vector3f(SUN_DIRECTION), SUN_INTENSITY),
                new AmbientLight(new Vector3f(1, 1, 1), AMBIENT_INTENSITY));
    }

    /**
     * Light the scene and draw it with a pipeline.
     *
     * @param pipeline The pipeline's configuration.
     * @param sun The sun.
     * @param ambient The light from all around.
     */
    public void show(
            @NonNull RenderConfig pipeline,
            @NonNull DirectionalLight sun,
            @NonNull AmbientLight ambient) {
        GraphicsManager.swapPipeline(pipeline);
        scene.getSceneLights().setDirLight(sun);
        scene.getSceneLights().setAmbientLight(ambient);
    }

    /**
     * Stand the camera south of a point and above it, facing north (-z) and down at its height.
     *
     * @param x The point's x, in the world.
     * @param y The point's y.
     * @param z The point's z.
     * @param back How far south of it to stand.
     * @param up How far above it to stand.
     */
    public void stand(double x, double y, double z, double back, double up) {
        scene.getCamera().setPosition(x, y + up, z + back);
        scene.getCamera().setRotation((float) Math.atan2(up, back), 0);
    }

    /** Put the lights and pipeline from before back, if there is still a scene. */
    public void restore() {
        final Scene now = GraphicsManager.getScene();
        if (now != null) {
            now.getSceneLights().setDirLight(previousSun);
            now.getSceneLights().setAmbientLight(previousAmbient);
            GraphicsManager.swapPipeline(previousPipeline);
        }
    }
}
