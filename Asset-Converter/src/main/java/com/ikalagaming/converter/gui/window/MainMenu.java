package com.ikalagaming.converter.gui.window;

import com.ikalagaming.converter.ConverterPlugin;
import com.ikalagaming.converter.ModelConverter;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.InstanceHandle;
import com.ikalagaming.graphics.Instances;
import com.ikalagaming.graphics.LightHandle;
import com.ikalagaming.graphics.Lights;
import com.ikalagaming.graphics.RenderConfig;
import com.ikalagaming.graphics.UI;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.scene.LightUnits;
import com.ikalagaming.graphics.scene.PhysicalSky;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.scene.lights.AmbientLight;
import com.ikalagaming.graphics.scene.lights.DirectionalLight;
import com.ikalagaming.graphics.ui.Tool;
import com.ikalagaming.graphics.ui.spec.SpecBindings;
import com.ikalagaming.graphics.ui.spec.SpecInstance;
import com.ikalagaming.graphics.ui.spec.UiSpec;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.Objects;
import java.util.function.ObjIntConsumer;

/**
 * The main menu we start up showing. Its layout lives in the spec {@code ui/main-menu.yml} in the
 * plugin's data folder, which the editor reloads when it changes; this class supplies what the spec
 * names: the button handlers, the tools, and the plugin's text.
 */
@Slf4j
public class MainMenu {
    /** The ID of the main menu surface, set in the spec. */
    public static final String SURFACE_ID = "converter/main-menu";

    /** Where the spec is, within the plugin's data folder. */
    public static final String SPEC = "ui/main-menu.yml";

    /** The UI the menu is shown through. */
    private final UI ui;

    /** Shows the asset workbench. */
    private final Runnable openWorkbench;

    /** The benchmark screen, which comes back to this menu. */
    private final BenchmarkMenu benchmarks;

    /**
     * Create the main menu.
     *
     * @param ui The converter plugin's UI.
     * @param openWorkbench Shows the asset workbench.
     */
    public MainMenu(@NonNull UI ui, @NonNull Runnable openWorkbench) {
        this.ui = ui;
        this.openWorkbench = openWorkbench;
        benchmarks = new BenchmarkMenu(ui, () -> ui.setVisible(SURFACE_ID, true));
    }

    /** Where the rows added behind the demo's first row start, along z. */
    private static final int BEHIND_FIRST_ROW = -1;

    /** The startup property that opens the sphere demo as soon as the menu opens. */
    private static final String SPHERE_DEMO_PROPERTY = "ikala.test.sphereDemo";

    /**
     * Load the menu spec and show it.
     *
     * @return The open menu.
     * @throws com.ikalagaming.graphics.ui.spec.SpecException If the spec is broken.
     */
    public SpecInstance open() {
        UiSpec spec = ui.loadSpec(SPEC);
        final SpecInstance menu =
                ui.open(
                        spec,
                        new SpecBindings()
                                .bundle(ConverterPlugin.getResourceBundle())
                                .handler("start-sphere-demo", this::startSphereDemo)
                                .handler("open-workbench", this::startWorkbench)
                                .handler("open-benchmarks", this::openBenchmarks)
                                .handler("open-tool", event -> openTool((Tool) event.item()))
                                .list("tools", ui.tools()));
        // Straight to the sphere demo, for captures and tests that can't click the menu
        if (Boolean.getBoolean(SPHERE_DEMO_PROPERTY)) {
            startSphereDemo();
        }
        return menu;
    }

    /**
     * Open a tool another plugin offers, like the Worldgen Lab. The menu hides, and comes back when
     * the tool goes back to it; tools that leave the menu up behind them do that straight away.
     *
     * @param tool The tool.
     */
    private void openTool(Tool tool) {
        ui.setVisible(SURFACE_ID, false);
        tool.open().accept(() -> ui.setVisible(SURFACE_ID, true));
    }

    /** Hide the menu and show the benchmarks to pick from. */
    private void openBenchmarks() {
        ui.setVisible(SURFACE_ID, false);
        benchmarks.open();
    }

    /** Hide the menu and show the asset workbench. */
    private void startWorkbench() {
        ui.setVisible(SURFACE_ID, false);
        openWorkbench.run();
    }

    /** Hide the menu and load the sphere demo. */
    private void startSphereDemo() {
        ui.setVisible(SURFACE_ID, false);
        loadSphereDemo();
    }

    private void loadSphereDemo() {
        Scene scene = GraphicsManager.getScene();
        // What going back to the menu puts back
        final RenderConfig previousPipeline = GraphicsManager.getPipelineConfig();
        final DirectionalLight previousSun = scene.getSceneLights().getDirLight();
        final AmbientLight previousAmbient = scene.getSceneLights().getAmbientLight();
        final PhysicalSky previousSky = scene.getPhysicalSky();

        Model ballModel =
                ModelConverter.loadModel(
                        new ModelConverter.ModelLoadRequest(
                                "shader_ball",
                                ConverterPlugin.PLUGIN_NAME,
                                "models/shader_ball.obj",
                                scene.getMaterialCache(),
                                false));
        GraphicsManager.forPlugin(ConverterPlugin.PLUGIN_NAME).meshes().register(ballModel);

        Material material = ballModel.getMeshDataList().getFirst().getMaterial();

        Objects.requireNonNull(material);
        for (Material part : SphereDemoLod.parts(ballModel)) {
            part.setTexture(null);
            part.setNormalMap(null);
            part.getBaseColor().set(0.75f, 0.0f, 0.0f, 1.0f);
        }
        scene.getMaterialCache().setDirty(true);
        scene.addModel(ballModel);

        // Draws the opaque balls through level of detail on request
        final SphereDemoLod demo = new SphereDemoLod(ballModel, material);

        row(
                demo,
                ballModel,
                0,
                "Anisotropy 0 to 1",
                (look, i) -> {
                    look.getBaseColor().set(0.0f, 0.90f, 0.60f, 1.0f);
                    look.setAnisotropic(0.1f * i);
                    look.setRoughness(0.40f);
                });

        row(
                demo,
                ballModel,
                1,
                "Clearcoat 0 to 1",
                (look, i) -> {
                    look.getBaseColor().set(0.35f, 0.75f, 0.95f, 1.0f);
                    look.setClearcoat(0.1f * i);
                });

        row(
                demo,
                ballModel,
                2,
                "Clearcoat gloss 0 to 1",
                (look, i) -> {
                    look.getBaseColor().set(0.35f, 0.75f, 0.95f, 1.0f);
                    look.setClearcoatGloss(0.1f * i);
                    look.setRoughness(0.40f);
                });

        row(
                demo,
                ballModel,
                3,
                "Metallic 0 to 1",
                (look, i) -> {
                    look.getBaseColor().set(1.0f, 0.95f, 0.f, 1.0f);
                    look.setMetallic(0.1f * i);
                });

        row(
                demo,
                ballModel,
                4,
                "Roughness 0 to 1",
                (look, i) -> {
                    look.getBaseColor().set(0.10f, 0.10f, 0.95f, 1.0f);
                    look.setRoughness(0.1f * i);
                });

        row(
                demo,
                ballModel,
                5,
                "Sheen 0 to 1",
                (look, i) -> {
                    look.getBaseColor().set(0.75f, 0.65f, 0.50f, 1.0f);
                    look.setSheen(0.1f * i);
                    look.setRoughness(1.0f);
                });

        row(
                demo,
                ballModel,
                6,
                "Sheen tint 0 to 1",
                (look, i) -> {
                    look.getBaseColor().set(0.75f, 0.65f, 0.50f, 1.0f);
                    look.setSheenTint(0.1f * i);
                    look.setRoughness(1.0f);
                });

        row(
                demo,
                ballModel,
                7,
                "Specular 0 to 1",
                (look, i) -> {
                    look.getBaseColor().set(0.95f, 0.20f, 0.20f, 1.0f);
                    look.setSpecular(0.1f * i);
                    look.setRoughness(0.40f);
                });

        row(
                demo,
                ballModel,
                8,
                "Specular tint 0 to 1",
                (look, i) -> {
                    look.getBaseColor().set(0.95f, 0.20f, 0.20f, 1.0f);
                    look.setSpecularTint(0.1f * i);
                    look.setRoughness(0.40f);
                });

        row(
                demo,
                ballModel,
                9,
                "White",
                (look, i) -> {
                    look.getBaseColor().set(1.0f, 1.0f, 1.0f, 1.0f);
                    look.setRoughness(0.40f);
                });

        // Behind the first row, where the camera sees them: fully metallic, from a mirror to fully
        // rough, to check the specular lobes and Fresnel
        // Behind the first row, where the camera sees them: fully metallic, from a mirror to fully
        // rough, to check the specular lobes and Fresnel
        row(
                demo,
                ballModel,
                BEHIND_FIRST_ROW,
                "Metal, roughness 0 to 1",
                (look, i) -> {
                    look.getBaseColor().set(1.0f, 0.95f, 0.f, 1.0f);
                    look.setMetallic(1.0f);
                    look.setRoughness(0.1f * i);
                });

        // Translucent, from nearly clear to opaque
        // From nearly clear to opaque
        row(
                demo,
                ballModel,
                BEHIND_FIRST_ROW - 1,
                "Translucent, opacity 1/11 to 1",
                (look, i) -> {
                    look.getBaseColor().set(0.35f, 0.75f, 0.95f, (i + 1) / 11.0f);
                    look.setTransparency(Material.Transparency.TRANSLUCENT);
                    look.setRoughness(0.20f);
                });

        // Lit by the physical sky, which the demo's window turns the sun and sky in
        scene.getSceneLights()
                .setDirLight(
                        new DirectionalLight(
                                new Vector3f(1.0f, 1.0f, 1.0f),
                                new Vector3f(0, -1, 0),
                                LightUnits.physical(4)));
        scene.getSceneLights().setAmbientLight(new AmbientLight(new Vector3f(1), 0));
        scene.setPhysicalSky(new PhysicalSky());

        // The demo has always lit to 10 m; brighter lights would otherwise reach further
        final float lightRange = 10;
        final Lights lights = GraphicsManager.forPlugin(ConverterPlugin.PLUGIN_NAME).lights();
        final LightHandle red =
                lights.point(
                        new Vector3d(8.5, 2.0, 7.5),
                        new Vector3f(1.0f, 0.1f, 0.1f),
                        LightUnits.physical(4),
                        lightRange);
        final LightHandle blue =
                lights.point(
                        new Vector3d(1.7, 2.0, 7.5),
                        new Vector3f(0.1f, 0.1f, 1.0f),
                        LightUnits.physical(4),
                        lightRange);

        GraphicsManager.swapPipeline(RenderConfig.WORLD);
        scene.getCamera().setPosition(5.12f, 6.75f, 10.42f);
        scene.getCamera().setRotation(0.94f, 6.28f);

        demo.open(
                () -> {
                    // The demo's balls are gone; take out the rest and show the menu again
                    lights.remove(red);
                    lights.remove(blue);
                    scene.setPhysicalSky(previousSky);
                    scene.removeModel(ballModel.getId());
                    GraphicsManager.forPlugin(ConverterPlugin.PLUGIN_NAME)
                            .meshes()
                            .release(ballModel);
                    scene.getSceneLights().setDirLight(previousSun);
                    scene.getSceneLights().setAmbientLight(previousAmbient);
                    GraphicsManager.swapPipeline(previousPipeline);
                    ui.setVisible(SURFACE_ID, true);
                });
    }

    /**
     * Place a row of eleven balls.
     *
     * @param demo Keeps track of them.
     * @param ballModel The ball.
     * @param z Where the row is.
     * @param label What its balls show.
     * @param paint Sets up each ball's material, given its place from 0 to 10.
     */
    private static void row(
            SphereDemoLod demo,
            Model ballModel,
            int z,
            String label,
            ObjIntConsumer<Material> paint) {
        final Instances instances =
                GraphicsManager.forPlugin(ConverterPlugin.PLUGIN_NAME).instances();
        for (int i = 0; i <= 10; ++i) {
            final Vector3d position = new Vector3d(i, 0, z);
            final InstanceHandle ball =
                    instances.place(ballModel, position, new Quaternionf(), 0.003f);
            final Material look = new Material();
            paint.accept(look, i);
            GraphicsManager.getScene().getMaterialCache().addMaterial(look);

            SphereDemoLod.paint(instances, ball, ballModel, look);
            demo.add(new Vector3d(position), look, ball);
        }
        demo.nameRow(z, label);
    }
}
