package com.ikalagaming.rpg.debug;

import com.ikalagaming.graphics.DebugDraw;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.InstanceHandle;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.scene.PhysicalSky;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.scene.debug.DebugArrow;
import com.ikalagaming.graphics.scene.debug.DebugBox;
import com.ikalagaming.graphics.scene.debug.DebugLabel;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.debug.Block.Paint;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws a map as plain blocks, and marks things on it. It has nothing to do with how the game
 * looks. Render thread only.
 */
final class MapScene {

    /** What goes before the ID of this plugin's models. */
    private static final String MODEL = "rpg_debug:";

    /** How far a marked thing's outline is from it, in meters. */
    private static final double MARGIN = 0.03;

    /** How far above a thing its label is, in meters. */
    private static final double LABEL = 0.25;

    /** Labels closer together than this, in meters, are written as one. */
    private static final double SAME_PLACE = 0.35;

    /** How bright the sun is, in lux. */
    private static final float SUN = 60_000;

    /** What the camera's exposure is for that. */
    private static final float EXPOSURE = 12.2f;

    /** The scale that keeps such light in range. */
    private static final float PRE_EXPOSURE = 2.5e-4f;

    private final GraphicsContext graphics;
    private final Scene scene;
    private final Map<Paint, Material> materials = new EnumMap<>(Paint.class);
    private final List<Model> models = new ArrayList<>();
    private final List<InstanceHandle> instances = new ArrayList<>();

    /** Where everything is. */
    private Map<ThingId, Block> things = Map.of();

    /** Whoever speaks, or null. */
    private ThingId speaker;

    /** The {@link Sentences#getVersion()} that is shown. */
    private int version = -1;

    /** The map that is shown. */
    private String map = "";

    /** The middle of the map. */
    private final Vector3d middle = new Vector3d();

    /** How far the map goes from corner to corner, in meters. */
    private double across = 1;

    MapScene(@NonNull GraphicsContext graphics, @NonNull Scene scene) {
        this.graphics = graphics;
        this.scene = scene;
        for (Paint paint : Paint.values()) {
            final Material material = new Material();
            material.getBaseColor().set(paint.red, paint.green, paint.blue, 1);
            material.setRoughness(0.95f);
            material.setSpecular(0.3f);
            scene.getMaterialCache().addMaterial(material);
            materials.put(paint, material);
        }
        scene.setPhysicalSky(new PhysicalSky());
        scene.getSceneLights().getDirLight().getDirection().set(-0.45f, -0.8f, -0.5f).normalize();
        scene.getSceneLights().getDirLight().setIntensity(SUN);
        scene.setAutoExposure(false);
        scene.setExposureValue(EXPOSURE);
        scene.setPreExposure(PRE_EXPOSURE);
    }

    /**
     * Show a map the way someone knows it, if that changed.
     *
     * @param sentences Who, and on which map.
     * @return Whether it is another map than before.
     */
    boolean show(@NonNull Sentences sentences) {
        if (sentences.getVersion() == version) {
            return false;
        }
        version = sentences.getVersion();
        clear();
        final KnownWorld world = sentences.getWorld();
        if (world == null) {
            map = "";
            return false;
        }
        final LoadedPacks packs = sentences.getPacks();
        final GameMap here = packs.maps().get(sentences.getMap());
        final List<Block> fixed = Block.of(packs, here);
        things = Block.of(packs, here, world);
        speaker = world.self();
        final Map<Paint, List<Block>> all = new EnumMap<>(Paint.class);
        fixed.forEach(
                block -> all.computeIfAbsent(block.paint(), k -> new ArrayList<>()).add(block));
        things.forEach(
                (id, block) -> {
                    // What is inside something, or held, only shows once it is marked
                    final ThingView view = world.view(id);
                    if (view.holder() == null || view.relation() == Relation.ON) {
                        all.computeIfAbsent(block.paint(), k -> new ArrayList<>()).add(block);
                    }
                });
        all.forEach(this::place);
        final boolean isOther = !map.equals(sentences.getMap());
        map = sentences.getMap();
        if (isOther) {
            measure(fixed);
        }
        return isOther;
    }

    private void clear() {
        instances.forEach(graphics.instances()::remove);
        instances.clear();
        for (Model model : models) {
            graphics.meshes().release(model);
            scene.removeModel(model.getId());
        }
        models.clear();
        things = Map.of();
        speaker = null;
    }

    private void place(@NonNull Paint paint, @NonNull List<Block> blocks) {
        final Model model = new Model(MODEL + paint + "/" + version);
        model.getMeshDataList().add(BlockMesh.of(blocks, materials.get(paint)));
        graphics.meshes().register(model);
        scene.addModel(model);
        models.add(model);
        instances.add(graphics.instances().place(model, new Vector3d(), new Quaternionf(), 1));
    }

    private void measure(@NonNull List<Block> blocks) {
        final Vector3d low = new Vector3d(Double.POSITIVE_INFINITY);
        final Vector3d high = new Vector3d(Double.NEGATIVE_INFINITY);
        for (Block block : blocks) {
            low.min(new Vector3d(block.middle()).sub(block.half()));
            high.max(new Vector3d(block.middle()).add(block.half()));
        }
        if (blocks.isEmpty()) {
            low.zero();
            high.zero();
        }
        middle.set(low).add(high).mul(0.5);
        middle.y = 0;
        across = Math.max(1, Math.hypot(high.x - low.x, high.z - low.z));
    }

    /**
     * The middle of the map.
     *
     * @return The place, at the height of the floor.
     */
    Vector3d middle() {
        return new Vector3d(middle);
    }

    /**
     * How big the map is.
     *
     * @return The distance from corner to corner, in meters.
     */
    double across() {
        return across;
    }

    /**
     * Mark some things for one frame: a box around each, seen through everything, with its name and
     * why it is marked. An arrow goes there from whoever speaks if something is done to it or with
     * it.
     *
     * @param highlights The things.
     */
    void mark(@NonNull List<Highlight> highlights) {
        final DebugDraw debug = graphics.debug();
        final Block from = speaker == null ? null : things.get(speaker);
        final Map<Vector3d, List<Highlight>> labels = new LinkedHashMap<>();
        for (Highlight highlight : highlights) {
            final Block block = things.get(highlight.thing());
            if (block == null) {
                continue;
            }
            final int color = highlight.look().color;
            debug.draw(
                    new DebugBox(
                            block.middle(),
                            new Vector3d(block.half()).add(MARGIN, MARGIN, MARGIN),
                            new Quaterniond().rotationY(-Math.toRadians(block.turn())),
                            color,
                            true));
            final boolean isMeant =
                    highlight.look() == Highlight.Look.PATIENT
                            || highlight.look() == Highlight.Look.INSTRUMENT;
            if (isMeant && from != null && !highlight.thing().equals(speaker)) {
                debug.draw(new DebugArrow(from.middle(), block.middle(), color, true));
            }
            final Vector3d top = new Vector3d(block.middle()).add(0, block.half().y + LABEL, 0);
            labels.keySet().stream()
                    .filter(other -> other.distance(top) < SAME_PLACE)
                    .findFirst()
                    .map(labels::get)
                    .orElseGet(() -> labels.computeIfAbsent(top, k -> new ArrayList<>()))
                    .add(highlight);
        }
        labels.forEach(
                (at, all) -> {
                    final StringBuilder text = new StringBuilder();
                    for (Highlight highlight : all) {
                        text.append(text.isEmpty() ? "" : "\n")
                                .append(highlight.thing().id())
                                .append(": ")
                                .append(highlight.text());
                    }
                    debug.label(new DebugLabel(at, text.toString(), all.getFirst().look().color));
                });
    }
}
