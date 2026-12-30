package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.InstanceHandle;
import com.ikalagaming.graphics.LightHandle;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.scene.PhysicalSky;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.play.Preview;
import com.ikalagaming.rpg.client.scene.Bounds;
import com.ikalagaming.rpg.client.scene.KnownScene;
import com.ikalagaming.rpg.client.scene.MapCamera;
import com.ikalagaming.rpg.client.scene.Piece;
import com.ikalagaming.rpg.client.scene.RoomShapes;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.Size;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.look.Looks;
import com.ikalagaming.rpg.look.ThingLook;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.map.WallLayout;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/** Draws what a character knows of the map they are on. Render thread only. */
final class SceneView implements Shown {

    /** How long hiding or showing something takes, in seconds. */
    private static final float FADE_SECONDS = 0.25f;

    /** How bright the light from the camera's side is, in candela. */
    private static final float FILL = 10_000;

    /** Its color. */
    private static final Vector3f FILL_COLOR = new Vector3f(1, 0.85f, 0.7f);

    /** How far it reaches, in meters. */
    private static final float FILL_RANGE = 60;

    /** How far from what the camera looks at it stands, in meters. */
    private static final double FILL_DISTANCE = 20;

    /** How far there is anything to see, in meters. The sun's shadows are spread over it. */
    private static final double VIEW_DISTANCE = 80;

    /** How bright the moon is, in lux. */
    private static final float MOON = 0.05f;

    /** What the camera's exposure is for candlelight. */
    private static final float EXPOSURE = 2.8f;

    /** The scale that keeps such light in range. */
    private static final float PRE_EXPOSURE = 0.05f;

    /** How much of a thing is left out that isn't there but could be. */
    private static final float IMAGINED = 0.35f;

    /** How wide a flat character counts as, as a part of its height. */
    private static final double CARD_WIDTH = 0.4;

    /** Something that can be out of the way. */
    @RequiredArgsConstructor
    private static final class Part {
        private final Piece piece;
        private final Model model;
        private final InstanceHandle instance;
        private float fade;
    }

    private final GraphicsContext graphics;
    private final LoadedPacks packs;
    private final Looks looks;
    private final KnownScene known;

    /** What a thing without a look is called. */
    private final Function<ThingView, String> names;

    private final Art art;
    private final LightHandle fill;
    private final List<Part> parts = new ArrayList<>();
    private final Map<ThingId, ThingNode> things = new HashMap<>();
    private final Vector3d away = new Vector3d();

    /** A copy of a thing where it would be, or null. */
    private ThingNode imagined;

    /** What {@link #imagined} was made from. */
    private ThingView imaginedFrom;

    /** Where it is seen from. */
    private MapCamera camera;

    /** The map that is shown, or null. */
    private GameMap map;

    private WallLayout walls;

    /** The rooms that are shown. */
    private Set<String> rooms = Set.of();

    /** The {@link KnownScene#getVersion()} that is shown. */
    private int version = -1;

    SceneView(
            @NonNull GraphicsContext graphics,
            @NonNull Scene scene,
            @NonNull LoadedPacks packs,
            @NonNull Looks looks,
            @NonNull KnownScene known,
            @NonNull Function<ThingView, String> names) {
        this.graphics = graphics;
        this.packs = packs;
        this.looks = looks;
        this.known = known;
        this.names = names;
        art = new Art(graphics, scene, looks);
        fill = graphics.lights().point(new Vector3d(), FILL_COLOR, FILL, FILL_RANGE);
        scene.setPhysicalSky(new PhysicalSky());
        scene.setViewDistance(VIEW_DISTANCE);
        scene.getSceneLights().getDirLight().getDirection().set(-0.45f, -0.5f, -0.75f).normalize();
        scene.getSceneLights().getDirLight().setIntensity(MOON);
        scene.setAutoExposure(false);
        scene.setExposureValue(EXPOSURE);
        scene.setPreExposure(PRE_EXPOSURE);
    }

    /** Stop drawing it for good, and let go of everything it is made of. */
    void close() {
        imagine(null);
        things.values().forEach(ThingNode::remove);
        things.clear();
        parts.forEach(part -> graphics.instances().remove(part.instance));
        parts.clear();
        graphics.lights().remove(fill);
        art.close();
    }

    /**
     * Take over what is known now.
     *
     * @return Whether it is another map than before.
     */
    boolean refresh() {
        if (version == known.getVersion() || known.map() == null) {
            return false;
        }
        version = known.getVersion();
        final GameMap here = packs.maps().get(known.map());
        final boolean isOther = here != map;
        if (isOther) {
            things.values().forEach(ThingNode::remove);
            things.clear();
            map = here;
            walls = WallLayout.of(map.rooms(), map.fences());
        }
        final Set<String> now = new HashSet<>(map.rooms().keySet());
        now.removeIf(room -> !known.knows(map.id(), room));
        if (isOther || !now.equals(rooms)) {
            rooms = now;
            build();
        }
        final Set<ThingId> gone = new HashSet<>(things.keySet());
        for (ThingView view : known.things().values()) {
            if (isShown(view)) {
                gone.remove(view.id());
                show(view);
            }
        }
        gone.forEach(id -> things.remove(id).remove());
        holders();
        return isOther;
    }

    private void build() {
        for (Part part : parts) {
            graphics.instances().remove(part.instance);
            art.release(part.model);
        }
        parts.clear();
        for (Piece piece : RoomShapes.of(packs.definitions(), looks, map, rooms::contains)) {
            final Model model = art.shapes(piece.shapes());
            parts.add(
                    new Part(
                            piece,
                            model,
                            graphics.instances()
                                    .place(model, new Vector3d(), new Quaternionf(), 1)));
        }
    }

    /** What is in something or worn can't be seen on its own. */
    private boolean isShown(@NonNull ThingView view) {
        if (!view.at().map().equals(map.id())) {
            return false;
        }
        if (view.holder() == null) {
            return true;
        }
        final ThingView holder = known.things().get(view.holder());
        return holder != null
                && (view.relation() == Relation.ON || view.relation() == Relation.HELD_BY)
                && isShown(holder);
    }

    private void show(@NonNull ThingView view) {
        ThingNode node = things.get(view.id());
        if (node != null
                && !(node.view.blueprint().equals(view.blueprint())
                        && node.view.states().equals(view.states()))) {
            final ThingNode changed = new ThingNode(graphics, appearance(view));
            changed.motion.goTo(node.motion.getAt());
            node.remove();
            node = changed;
            things.put(view.id(), node);
        } else if (node == null) {
            node = new ThingNode(graphics, appearance(view));
            things.put(view.id(), node);
        }
        node.view = view;
        final Point at = view.at().at();
        double up = RoomShapes.meters(map.floorHeight(at) + view.at().up());
        double turn = Math.toRadians(RoomShapes.meters(view.at().turn()));
        final Blueprint kind = packs.blueprint(view.blueprint());
        if (kind.size().isOpening()) {
            up += RoomShapes.meters(kind.size().up());
            for (WallLayout.Wall wall : walls.edgesAt(at)) {
                turn =
                        Math.atan2(
                                (double) wall.to().y() - wall.from().y(),
                                (double) wall.to().x() - wall.from().x());
                // Doors stay, since people go through them. The rest hides with its wall
                node.wall = wall;
                node.isWay = kind.size().up() == 0;
            }
        }
        node.turn = (float) -turn;
        up -= sunk(view);
        node.motion.goTo(new Vector3d(RoomShapes.meters(at.x()), up, RoomShapes.meters(at.y())));
    }

    /** How far a thing is drawn below where the rules have it, since what it is on isn't level. */
    private double sunk(@NonNull ThingView view) {
        double out = 0;
        ThingView next = view;
        while (next != null && next.relation() == Relation.ON) {
            next = known.things().get(next.holder());
            final ThingLook look =
                    next == null
                            ? null
                            : looks.of(packs, packs.blueprint(next.blueprint())).orElse(null);
            if (look != null && look.top() != null) {
                out +=
                        RoomShapes.meters(packs.blueprint(next.blueprint()).size().height())
                                - look.top();
            }
        }
        return out;
    }

    private void holders() {
        final Map<ThingId, Integer> hands = new HashMap<>();
        for (ThingNode node : things.values()) {
            final ThingView view = node.view;
            final boolean isHeld = view.relation() == Relation.HELD_BY;
            node.holder = isHeld ? things.get(view.holder()) : null;
            node.hand = isHeld ? hands.merge(view.holder(), 1, Integer::sum) - 1 : 0;
        }
    }

    private ThingNode.Appearance appearance(@NonNull ThingView view) {
        final Blueprint kind = packs.blueprint(view.blueprint());
        final List<State> states = view.states();
        final ThingLook look = looks.of(packs, kind).map(found -> found.in(states)).orElse(null);
        final double height = RoomShapes.meters(kind.size().height());
        if (look != null && look.drawing() != null) {
            return new ThingNode.Appearance(
                    art.card(look.drawing(), look.height()),
                    true,
                    0,
                    0,
                    look.height(),
                    look.height(),
                    look.light(),
                    null,
                    new Bounds(look.height() * CARD_WIDTH, 0, look.height()));
        }
        final Bounds bounds = bounds(kind.size());
        final Optional<Model> model =
                look == null || look.model() == null ? Optional.empty() : art.model(look);
        if (model.isPresent()) {
            return new ThingNode.Appearance(
                    model.get(),
                    false,
                    look.middleAcross(),
                    look.middleDeep(),
                    height,
                    look.top() == null ? height : look.top(),
                    look.light(),
                    null,
                    bounds);
        }
        final boolean isCreature = kind.has(Relation.HELD_BY.getHolderTag());
        final String paint =
                kind.material() == null ? "" : looks.materials().getOrDefault(kind.material(), "");
        return new ThingNode.Appearance(
                isCreature ? art.card(null, height) : art.box(kind.size(), paint),
                isCreature,
                0,
                0,
                height,
                height,
                look == null ? null : look.light(),
                names.apply(view),
                isCreature ? new Bounds(height * CARD_WIDTH, 0, height) : bounds);
    }

    private static Bounds bounds(@NonNull Size size) {
        return new Bounds(
                RoomShapes.meters(size.isRound() ? 2 * size.radius() : size.width()),
                RoomShapes.meters(size.isRound() ? 2 * size.radius() : size.depth()),
                RoomShapes.meters(size.height()));
    }

    @Override
    public ThingId pick(@NonNull Vector3dc eye, @NonNull Vector3dc way) {
        ThingId out = null;
        double closest = Double.POSITIVE_INFINITY;
        for (Map.Entry<ThingId, ThingNode> entry : things.entrySet()) {
            final ThingNode node = entry.getValue();
            final double far =
                    node.isHidden() ? Double.POSITIVE_INFINITY : node.bounds().hit(eye, way);
            if (far < closest) {
                closest = far;
                out = entry.getKey();
            }
        }
        return out;
    }

    @Override
    public Bounds bounds(@NonNull ThingId thing) {
        final ThingNode node = things.get(thing);
        return node == null ? null : node.bounds();
    }

    @Override
    public Bounds imagine(Preview.Landing landing) {
        final ThingView view = landing == null ? null : known.things().get(landing.thing());
        if (imagined != null && (view == null || view != imaginedFrom)) {
            imagined.remove();
            imagined = null;
        }
        if (view == null || map == null || camera == null) {
            return null;
        }
        if (imagined == null) {
            imaginedFrom = view;
            imagined = new ThingNode(graphics, appearance(view).unlit());
            imagined.view = view;
            imagined.least = IMAGINED;
        }
        imagined.motion.put(
                new Vector3d(
                        RoomShapes.meters(landing.at().x()),
                        RoomShapes.meters(map.floorHeight(landing.at()) + landing.up()),
                        RoomShapes.meters(landing.at().y())));
        imagined.turn = (float) -Math.toRadians(RoomShapes.meters(landing.turn()));
        imagined.update(camera, 0, 0);
        return imagined.bounds();
    }

    @Override
    public Set<ThingId> shown() {
        return things.keySet();
    }

    /**
     * Where a thing is right now, on its way or there.
     *
     * @param thing The thing, or null.
     * @return The place, or null if it isn't shown.
     */
    Vector3dc where(ThingId thing) {
        final ThingNode node = thing == null ? null : things.get(thing);
        return node == null ? null : node.motion.getAt();
    }

    /**
     * Draw it as it is seen from somewhere.
     *
     * @param camera Where from.
     * @param seconds How long it has been.
     */
    void update(@NonNull MapCamera camera, float seconds) {
        this.camera = camera;
        final float step = seconds / FADE_SECONDS;
        for (Part part : parts) {
            final boolean isHidden = part.piece.isInTheWay(camera.getEye(), camera.getFocus());
            final float now = Math.clamp(part.fade + (isHidden ? step : -step), 0, 1);
            if (now != part.fade) {
                part.fade = now;
                graphics.instances().setCameraFade(part.instance, now);
            }
        }
        for (ThingNode node : things.values()) {
            node.update(camera, seconds, step);
        }
        away.set(camera.getEye())
                .sub(camera.getFocus())
                .normalize(FILL_DISTANCE)
                .add(camera.getFocus());
        graphics.lights().move(fill, away);
    }
}
