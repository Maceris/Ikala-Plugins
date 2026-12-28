package com.ikalagaming.converter.workbench;

import com.ikalagaming.converter.ConverterPlugin;
import com.ikalagaming.converter.content.BlockContent;
import com.ikalagaming.converter.content.ContextScene;
import com.ikalagaming.converter.content.GameContent;
import com.ikalagaming.converter.scene.BlockScenes;
import com.ikalagaming.converter.scene.ImportedScene;
import com.ikalagaming.converter.scene.PreviewShapes;
import com.ikalagaming.converter.scene.SceneImporter;
import com.ikalagaming.converter.scene.ScenePlacement;
import com.ikalagaming.graphics.TextureHandle;
import com.ikalagaming.graphics.TextureWrap;
import com.ikalagaming.graphics.asset.AssetFile;
import com.ikalagaming.graphics.asset.MaterialSection;
import com.ikalagaming.graphics.asset.MeshSection;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.MeshData;
import com.ikalagaming.launcher.PluginFolder;

import lombok.AccessLevel;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.annotation.Nullable;

/**
 * The scenes the workbench's 3D view shows: models, preview shapes, the particle stage and context
 * scenes, made or read in the background and shown when nothing newer was asked for, and the sky
 * they are lit by.
 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class WorkbenchScenes {
    /** The workbench. */
    private final Workbench workbench;

    /** What the status says while a scene is made, before its name. */
    private static final String MAKING = "Making ";

    /** What the status says when a scene can't be made, before its name. */
    private static final String CANT_MAKE = "Can't make ";

    /** The shader ball model, in the plugin's data folder. */
    private static final String SHADER_BALL = "models/shader_ball.obj";

    /** The model a texture graph's maps were last put on, or null. */
    private @Nullable Path graphModel;

    /** The scene showing that model, to tell whether it still shows. */
    private @Nullable ScenePlacement graphModelPlacement;

    /** The model opened last, which a context scene holding a model shows, or null. */
    private @Nullable Path subjectModel;

    /** The load request that showed the model graph's model, or -1. */
    private int modelScene = -1;

    /** Counts scenes, so textures still loading for a closed scene stop. */
    private final AtomicInteger scenes = new AtomicInteger();

    /** The environment map lighting the scene, owned here, or null for the plain sky. */
    private TextureHandle skyTexture;

    /**
     * Show a model graph's model in the 3D view: make and prepare its scene on the loader thread,
     * then show it, keeping the camera if asked, and run what follows.
     *
     * @param make Makes the scene.
     * @param keepView Whether to keep the camera and lighting.
     * @param then Run once it shows.
     */
    void showModelScene(Supplier<ImportedScene> make, boolean keepView, Runnable then) {
        final int request = workbench.requests.incrementAndGet();
        modelScene = request;
        workbench.loader.execute(
                () -> {
                    try {
                        final ScenePlacement placement =
                                ScenePlacement.prepare(workbench.graphics, make.get());
                        workbench.post(
                                () -> {
                                    if (request != workbench.requests.get()) {
                                        return;
                                    }
                                    if (keepView) {
                                        workbench.getSceneView().keepViewOnNextShow();
                                    }
                                    // The graph panel stays in front while it is edited
                                    sceneLoaded(request, placement, false, shown -> then.run());
                                });
                    } catch (com.ikalagaming.converter.modelgraph.grid.GridException e) {
                        // The model's own problem, like having no faces yet: said in the status
                        log.debug("Could not show the model: {}", e.getMessage());
                        final String message = "Can't show the model: " + e.getMessage();
                        workbench.post(() -> workbench.failed(request, message));
                    } catch (RuntimeException e) {
                        log.warn("Could not show the model", e);
                        final String message = "Can't show the model: " + e.getMessage();
                        workbench.post(() -> workbench.failed(request, message));
                    }
                });
    }

    /** The scenes made in code, first in the 3D view's list, before the context scenes. */
    private static final List<String> BUILT_IN_SCENES =
            List.of(
                    PreviewShapes.Shape.SPHERE.label,
                    PreviewShapes.Shape.CUBE.label,
                    PreviewShapes.Shape.PLANE.label,
                    "Shader ball",
                    "Particle stage");

    /** The index in the scene list of the particle stage. */
    private static final int PARTICLE_STAGE_INDEX = 4;

    /** The index in the scene list of the shader ball. */
    private static final int SHADER_BALL_INDEX = 3;

    /** The context scenes, read the first time the list is shown. */
    private List<ContextScene> contexts;

    /** The scene list's entry shown, or -1 for a file. */
    private int sceneShown = -1;

    /** The look of the block context scenes show, or null for gray stand-ins. */
    private @Nullable Path subjectLook;

    /**
     * The context scenes in the converter's data folder, read once; none without game content to
     * draw their blocks with.
     *
     * @return The scenes.
     */
    private List<ContextScene> contexts() {
        if (contexts == null) {
            contexts =
                    GameContent.available()
                            ? ContextScene.loadAll(
                                    PluginFolder.getResource(
                                                    ConverterPlugin.PLUGIN_NAME,
                                                    PluginFolder.ResourceType.DATA,
                                                    ContextScene.FOLDER)
                                            .toPath())
                            : List.of();
        }
        return contexts;
    }

    /**
     * Show a scene from the 3D view's list, by name, as picking it does.
     *
     * @param name The scene's name, ignoring case.
     * @return True if there is one by that name.
     */
    public boolean pickScene(@NonNull String name) {
        final Scenes scenes = new Scenes();
        final String[] names = scenes.names();
        for (int i = 0; i < names.length; ++i) {
            if (names[i].equalsIgnoreCase(name)) {
                scenes.pick(i);
                return true;
            }
        }
        return false;
    }

    /** The 3D view's scene list: the built-in scenes, then the context scenes. */
    final class Scenes implements SceneView.SceneChoices {
        @Override
        public String[] names() {
            final List<String> names = new ArrayList<>(BUILT_IN_SCENES);
            for (ContextScene context : contexts()) {
                names.add(context.name());
            }
            return names.toArray(new String[0]);
        }

        @Override
        public int current() {
            return sceneShown;
        }

        @Override
        public void pick(int index) {
            if (index < 0) {
                return;
            }
            if (index < SHADER_BALL_INDEX) {
                sceneShown = index;
                openPreview(PreviewShapes.Shape.values()[index]);
            } else if (index == SHADER_BALL_INDEX) {
                openShaderBall();
                sceneShown = index;
            } else if (index == PARTICLE_STAGE_INDEX) {
                sceneShown = index;
                openParticleStage(null);
            } else if (index - BUILT_IN_SCENES.size() < contexts().size()) {
                sceneShown = index;
                final ContextScene context = contexts().get(index - BUILT_IN_SCENES.size());
                if (context.holdsModel()) {
                    openPlacedModel(context);
                } else {
                    openContext(context);
                }
            }
        }
    }

    /**
     * Show a context scene around the block whose look was opened last, building it in the
     * background from the game's content.
     *
     * @param context The scene.
     */
    private void openContext(ContextScene context) {
        final int request = workbench.requests.incrementAndGet();
        final Path look = subjectLook;
        // The look as edited, if the look editor has it, so changes show before they are saved
        final var subject = workbench.getLookEditor().editedFor(look);
        workbench.showStatus(MAKING + context.name() + "...");
        makeScene(
                request,
                CANT_MAKE + context.name(),
                () -> {
                    final BlockScenes.Built built =
                            subject != null
                                    ? BlockScenes.build(context.name(), context, subject)
                                    : BlockScenes.build(context, look);
                    return new Made(
                            built.scene(),
                            placement -> {
                                placed(placement, built, context.name());
                                if (subject != null) {
                                    workbench.getLookEditor().shown(placement, built);
                                }
                            });
                });
    }

    /**
     * Finish a context scene that now shows: give it the render materials' own values, over the
     * plain ones it was placed with, as only the textures come from the scene, and say what shows.
     *
     * @param placement The scene.
     * @param built What it was built as.
     * @param name What to call it.
     */
    private void placed(ScenePlacement placement, BlockScenes.Built built, String name) {
        final List<Material> materials = placement.getMaterials();
        for (int i = 0; i < built.values().size(); ++i) {
            final Material values = built.values().get(i);
            if (values != null && i < materials.size()) {
                materials.get(i).setValues(values);
            }
        }
        final String missing =
                built.missing().isEmpty()
                        ? ""
                        : "; not found, drawn gray: " + String.join(", ", built.missing());
        workbench.showStatus(Workbench.SHOWING + name + missing);
    }

    /**
     * Show a context scene that holds a model: the model opened last standing on its blocks.
     *
     * @param context The scene.
     */
    private void openPlacedModel(ContextScene context) {
        final Path model = subjectModel;
        if (model == null) {
            workbench.showStatus("Open a model first, to place it in " + context.name());
            return;
        }
        if (!GameContent.available()) {
            workbench.showStatus(
                    context.name() + " needs " + GameContent.CORE_PLUGIN + ", which isn't loaded");
            return;
        }
        final int request = workbench.requests.incrementAndGet();
        workbench.showStatus(MAKING + context.name() + "...");
        makeScene(
                request,
                CANT_MAKE + context.name(),
                () -> {
                    final BlockScenes.Built built =
                            BlockScenes.withModel(
                                    BlockScenes.build(context, null), readModel(model));
                    final String name = model.getFileName() + " in " + context.name();
                    return new Made(built.scene(), placement -> placed(placement, built, name));
                });
    }

    /**
     * Read a model on its own: a shipped .ika's mesh, or a model source through the importer. On
     * the loader thread.
     *
     * @param file The model.
     * @return Its scene.
     * @throws IOException If it can't be read.
     */
    private static ImportedScene readModel(Path file) throws IOException {
        if (file.getFileName().toString().endsWith(".ika")) {
            return PreviewShapes.modelScene(
                    PreviewHost.stem(file.getFileName().toString()), readMesh(file));
        }
        return SceneImporter.read(file, message -> {});
    }

    /** The mesh in a container. */
    private static MeshData readMesh(Path file) throws IOException {
        return MeshSection.decode(
                AssetFile.open(file)
                        .section(MeshSection.TAG)
                        .orElseThrow(() -> new IOException("it has no mesh")));
    }

    /**
     * Build the context scene shown again from the look as edited, keeping the camera and lighting.
     */
    void rebuildLook() {
        final int context = sceneShown - BUILT_IN_SCENES.size();
        final List<ContextScene> all = contexts();
        if (context < 0 || context >= all.size()) {
            return;
        }
        workbench.getSceneView().keepViewOnNextShow();
        openContext(all.get(context));
    }

    /**
     * Open a block's look: show it in the first context scene that has a place for it.
     *
     * @param file The look file.
     */
    void openLook(Path file) {
        if (!GameContent.available()) {
            workbench.showStatus("Looks need " + GameContent.CORE_PLUGIN + ", which isn't loaded");
            return;
        }
        if (BlockScenes.blockId(file).isEmpty()) {
            workbench.showStatus(
                    file.getFileName()
                            + " isn't a block's look: those are in a content folder's"
                            + " looks/block folder");
            return;
        }
        // The index's content roots, so a look's IDs resolve in any of them
        for (var root : workbench.getAssets().getSnapshot().roots()) {
            if (root.content()) {
                BlockContent.learn(root.folder());
            }
        }
        if (!workbench.getLookEditor().open(file)) {
            workbench.showStatus("Can't read the look " + file.getFileName());
            return;
        }
        subjectLook = file;
        final List<ContextScene> all = contexts();
        for (int i = 0; i < all.size(); ++i) {
            if (all.get(i).hasSubject()) {
                sceneShown = BUILT_IN_SCENES.size() + i;
                openContext(all.get(i));
                return;
            }
        }
        workbench.showStatus(
                "No context scene has a place for the block; add one to the data folder");
    }

    /**
     * What a name starts with to open a preview shape instead of a file, as in "preview:sphere".
     */
    static final String PREVIEW_PREFIX = "preview:";

    /** The name after {@link #PREVIEW_PREFIX} that opens the particle stage. */
    static final String PARTICLE_PREVIEW = "particles";

    /**
     * Open what a script names: a file, a preview shape as "preview:sphere", "preview:cube" or
     * "preview:plane", or the particle stage as "preview:particles".
     *
     * @param what The file or preview.
     */
    public void openNamed(@NonNull String what) {
        if (what.equals(PREVIEW_PREFIX + PARTICLE_PREVIEW)) {
            sceneShown = PARTICLE_STAGE_INDEX;
            openParticleStage(null);
            return;
        }
        if (what.startsWith(PREVIEW_PREFIX)) {
            final String name = what.substring(PREVIEW_PREFIX.length()).toUpperCase(Locale.ROOT);
            try {
                final PreviewShapes.Shape shape = PreviewShapes.Shape.valueOf(name);
                sceneShown = shape.ordinal();
                openPreview(shape);
            } catch (IllegalArgumentException e) {
                workbench.showStatus("No preview shape called " + name.toLowerCase(Locale.ROOT));
            }
            return;
        }
        workbench.open(Path.of(what));
    }

    /**
     * Show a preview shape on a floor, to try materials on.
     *
     * @param shape The shape.
     */
    private void openPreview(PreviewShapes.Shape shape) {
        openPreview(shape, null);
    }

    /**
     * Show a preview shape on a floor, then do something with it, like put a material on it.
     *
     * @param shape The shape.
     * @param then Run on the render thread once the shape shows, or null for nothing.
     */
    private void openPreview(PreviewShapes.Shape shape, @Nullable Runnable then) {
        final int request = workbench.requests.incrementAndGet();
        final String name = "a " + shape.label.toLowerCase(Locale.ROOT);
        workbench.showStatus(MAKING + name + "...");
        makeScene(request, CANT_MAKE + name, () -> new Made(PreviewShapes.scene(shape), then));
    }

    /**
     * Show a container's mesh in the 3D viewer, standing on a floor, or its material on a sphere.
     *
     * @param file The container.
     * @param tag {@code MeshSection.TAG} or {@code MaterialSection.TAG}.
     */
    void containerInThreeD(Path file, int tag) {
        if (tag == MaterialSection.TAG) {
            openPreview(PreviewShapes.Shape.SPHERE, () -> wearMaterial(file));
            return;
        }
        final int request = workbench.requests.incrementAndGet();
        subjectModel = file.toAbsolutePath().normalize();
        workbench.showStatus("Reading the mesh in " + file.getFileName() + "...");
        loadMesh(file, request, null);
    }

    /**
     * Read the mesh in a container and show it in the 3D view.
     *
     * @param file The container.
     * @param request Which request this is, to drop it if a newer one was made.
     * @param then Run on the render thread once the mesh shows, or null for nothing.
     */
    private void loadMesh(Path file, int request, @Nullable Runnable then) {
        makeScene(
                request,
                "Can't show the mesh in " + file.getFileName(),
                () -> {
                    final String name = PreviewHost.stem(file.getFileName().toString());
                    return new Made(PreviewShapes.meshScene(name, readMesh(file)), then);
                });
    }

    /**
     * Put a material file on the shape shown, saying how it went.
     *
     * @param file The material.
     */
    private void wearMaterial(Path file) {
        if (workbench.getSceneView().wearMaterial(file)) {
            workbench.showStatus(Workbench.SHOWING + file.getFileName() + " on a sphere");
        } else {
            workbench.showStatus("Can't show " + file.getFileName());
        }
    }

    /**
     * Show the stage particles are watched on, with the particle viewer.
     *
     * @param effectFile An effect file to show on it, or null for the first sample.
     */
    void openParticleStage(@Nullable Path effectFile) {
        final int request = workbench.requests.incrementAndGet();
        workbench.showStatus("Making the particle stage...");
        makeScene(
                request,
                "Can't make the particle stage",
                () ->
                        new Made(
                                PreviewShapes.particleStage(),
                                () -> {
                                    if (effectFile != null
                                            && workbench.getSceneView().getParticles().isActive()) {
                                        workbench
                                                .getSceneView()
                                                .getParticles()
                                                .openFile(effectFile);
                                    }
                                }));
    }

    /** Show the shader ball model the plugin ships, to try materials on. */
    private void openShaderBall() {
        workbench.open(
                PluginFolder.getResource(
                                ConverterPlugin.PLUGIN_NAME,
                                PluginFolder.ResourceType.DATA,
                                SHADER_BALL)
                        .toPath());
    }

    /**
     * Read a model and show it.
     *
     * @param file The model.
     * @param request Which request this is, to drop it if a newer one was made.
     */
    void loadScene(Path file, int request) {
        sceneShown = -1;
        subjectModel = file;
        makeScene(
                request,
                Workbench.CANT_OPEN + file.getFileName(),
                () ->
                        new Made(
                                SceneImporter.read(
                                        file,
                                        message ->
                                                workbench.post(
                                                        () -> {
                                                            if (request
                                                                    == workbench.requests.get()) {
                                                                workbench.showStatus(message);
                                                            }
                                                        })),
                                (Runnable) null));
    }

    /**
     * A scene to show.
     *
     * @param scene The scene.
     * @param then Given its placement on the render thread once it shows, or null for nothing.
     */
    private record Made(ImportedScene scene, @Nullable Consumer<ScenePlacement> then) {
        /** A scene with something to do once it shows that doesn't need its placement. */
        Made(ImportedScene scene, @Nullable Runnable then) {
            this(scene, then == null ? null : placement -> then.run());
        }
    }

    /** Makes or reads a scene on the loader thread. */
    private interface SceneSource {
        /** The scene. */
        Made get() throws IOException;
    }

    /**
     * Make a scene on the loader thread, then show it, unless something newer was asked for.
     *
     * @param request Which request this is.
     * @param problem What to say couldn't be done if it fails, before the reason.
     * @param source Makes the scene.
     */
    private void makeScene(int request, String problem, SceneSource source) {
        workbench.loader.execute(
                () -> {
                    if (request != workbench.requests.get()) {
                        return;
                    }
                    try {
                        final Made made = source.get();
                        final ScenePlacement placement =
                                ScenePlacement.prepare(workbench.graphics, made.scene());
                        workbench.post(() -> sceneLoaded(request, placement, true, made.then()));
                    } catch (IOException | RuntimeException e) {
                        log.warn("{}", problem, e);
                        workbench.post(
                                () -> workbench.failed(request, problem + ": " + e.getMessage()));
                    }
                });
    }

    /**
     * Show a read scene in the scene panel, unless a newer file was asked for, then start loading
     * its textures. Render thread.
     *
     * @param request Which request this was.
     * @param placement The scene, ready to place.
     * @param front Whether to bring the scene panel to the front and say what opened; false for a
     *     model graph's model, which changes with each edit while its panel is in front.
     * @param then Given the scene once it shows, like putting a graph's maps on it, or null for
     *     nothing. Not run when it doesn't show, so it never reaches another scene.
     */
    private void sceneLoaded(
            int request,
            ScenePlacement placement,
            boolean front,
            @Nullable Consumer<ScenePlacement> then) {
        if (request != workbench.requests.get() || !workbench.showing) {
            return;
        }
        final int scene = scenes.incrementAndGet();
        // Told again if this is the look, once its material is known
        workbench.getLookEditor().hidden();
        workbench.getSceneView().show(placement);
        workbench.getSceneHost().show(workbench.getSceneView());
        if (front) {
            workbench.showScene();
            final ImportedScene imported = placement.getImported();
            workbench.showStatus(
                    String.format(
                            "Opened %s in %,d ms: %,d triangles",
                            imported.file().getFileName(),
                            imported.readMillis(),
                            imported.drawnTriangles()));
        }
        workbench.loader.execute(
                () ->
                        placement.loadTextures(
                                workbench::post,
                                () -> scene != scenes.get(),
                                progress ->
                                        workbench.post(
                                                () -> {
                                                    if (scene == scenes.get()) {
                                                        workbench
                                                                .getSceneView()
                                                                .setTextureProgress(progress);
                                                    }
                                                })));
        if (then != null) {
            then.accept(placement);
        }
    }

    /**
     * Put a texture graph's maps on its model in the 3D view, loading the model first if another
     * scene is shown, so each face shows its own tile.
     *
     * @param model The model file.
     * @param color Base color, sRGB, or null.
     * @param normal The normal map, or null.
     * @param orm Occlusion, roughness and metallic, or null.
     */
    void wearGraphModel(
            Path model,
            @Nullable TextureHandle color,
            @Nullable TextureHandle normal,
            @Nullable TextureHandle orm) {
        final ScenePlacement shown = workbench.getSceneView().getPlacement();
        if (shown != null && shown == graphModelPlacement && model.equals(graphModel)) {
            workbench.getSceneView().wearTextures(color, normal, orm);
            return;
        }
        final Runnable wear =
                () -> {
                    graphModel = model;
                    graphModelPlacement = workbench.getSceneView().getPlacement();
                    workbench.getSceneView().wearTextures(color, normal, orm);
                };
        final int request = workbench.requests.incrementAndGet();
        sceneShown = -1;
        loadMesh(model, request, wear);
    }

    /**
     * Put a texture graph's maps on the 3D view's preview shape, showing a cube first if no scene
     * is shown.
     *
     * @param color Base color, sRGB, or null.
     * @param normal The normal map, or null.
     * @param orm Occlusion, roughness and metallic, or null.
     */
    void wearGraphMaps(
            @Nullable TextureHandle color,
            @Nullable TextureHandle normal,
            @Nullable TextureHandle orm) {
        if (workbench.getSceneView().getPlacement() != null) {
            workbench.getSceneView().wearTextures(color, normal, orm);
            return;
        }
        openPreview(
                PreviewShapes.Shape.CUBE,
                () -> workbench.getSceneView().wearTextures(color, normal, orm));
    }

    /**
     * Light the scene by an environment map: load its pixels again as the sky's own texture, which
     * outlives the image shown, and show the scene with it. Render thread.
     *
     * @param image The equirectangular image, decoded to half floats.
     */
    void useAsSky(ImageFile image) {
        final ByteBuffer pixels = image.pixels();
        if (pixels == null) {
            return;
        }
        final TextureHandle texture =
                workbench
                        .graphics
                        .textures()
                        .load(
                                pixels.duplicate().rewind(),
                                image.format(),
                                image.width(),
                                image.height(),
                                TextureWrap.REPEAT);
        final TextureHandle old = skyTexture;
        skyTexture = texture;
        workbench
                .getSceneView()
                .setSky(texture, image.path().getFileName().toString(), this::clearSky);
        if (old != null) {
            workbench.graphics.textures().release(old);
        }
        workbench.showStatus("Lighting by " + image.path().getFileName());
        if (workbench.getSceneView().getPlacement() != null) {
            workbench.showScene();
        }
    }

    /** Go back to the plain sky, releasing the environment map's texture. Render thread. */
    private void clearSky() {
        final TextureHandle old = skyTexture;
        skyTexture = null;
        workbench.getSceneView().setSky(null, "", this::clearSky);
        if (old != null) {
            workbench.graphics.textures().release(old);
        }
    }

    /** Show a material on a sphere. */
    void openMaterial(Path file) {
        sceneShown = -1;
        openPreview(PreviewShapes.Shape.SPHERE, () -> wearMaterial(file));
    }

    /** Whether the model graph's model is what was asked for last. */
    boolean showsGraphModel() {
        return modelScene == workbench.requests.get();
    }

    /** Stop loading the textures of the scene shown, as it closes. */
    void stopTextures() {
        scenes.incrementAndGet();
    }
}
