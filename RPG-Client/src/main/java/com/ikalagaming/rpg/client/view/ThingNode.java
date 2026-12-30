package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.DebugShapeHandle;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.InstanceHandle;
import com.ikalagaming.graphics.LightHandle;
import com.ikalagaming.graphics.graph.Model;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.scene.debug.DebugLabel;
import com.ikalagaming.rpg.client.scene.Bounds;
import com.ikalagaming.rpg.client.scene.MapCamera;
import com.ikalagaming.rpg.client.scene.Motion;
import com.ikalagaming.rpg.client.scene.Piece;
import com.ikalagaming.rpg.look.Glow;
import com.ikalagaming.rpg.map.WallLayout;
import com.ikalagaming.rpg.message.ThingView;

import lombok.NonNull;
import org.joml.Quaternionf;
import org.joml.Vector3d;

/** One thing as it is drawn. Render thread only. */
final class ThingNode {

    /** How much of a thing that is only remembered is left out. */
    private static final float REMEMBERED = 0.5f;

    /** How far to the side of whoever holds something it is, and each more thing, in meters. */
    private static final double HAND = 0.32;

    /** How high up someone holds things, as a part of their height. */
    private static final double HAND_HEIGHT = 0.4;

    /** How far things in a hand are in front of whoever holds them, in meters. */
    private static final double IN_FRONT = 0.1;

    /** How far above a thing its name is, in meters. */
    private static final double LABEL = 0.15;

    /** Moving less than this leaves the name where it is, in meters. */
    private static final double SAME_PLACE = 0.02;

    /**
     * What a thing looks like.
     *
     * @param model The model.
     * @param isCard Whether it is flat and turns with the camera.
     * @param across How far right of the model's origin its middle is, in meters.
     * @param deep How far in front.
     * @param height How high it is, in meters.
     * @param top How high up things on it are, in meters.
     * @param light The light it gives, or null.
     * @param name What to write over it, or null.
     * @param bounds What is around it, which is moved along.
     */
    record Appearance(
            @NonNull Model model,
            boolean isCard,
            double across,
            double deep,
            double height,
            double top,
            Glow light,
            String name,
            @NonNull Bounds bounds) {
        /** The same without a light or a name. */
        Appearance unlit() {
            return new Appearance(model, isCard, across, deep, height, top, null, null, bounds);
        }
    }

    /** How much of it is left out at least. */
    float least;

    /** What is known of it. */
    ThingView view;

    /** How near the camera's focus is to a door that someone it follows stands in, in meters. */
    private static final double WAY = 1.5;

    /** The wall it is part of, or null. */
    WallLayout.Wall wall;

    /**
     * Whether people go through it. Such a thing doesn't hide with its wall, only while what the
     * camera looks at stands in it.
     */
    boolean isWay;

    /** How far it is turned, in radians counterclockwise from above. */
    float turn;

    /** Whoever holds it, or null. */
    ThingNode holder;

    /** Which of the things they hold it is. */
    int hand;

    /** Where it is without hops, and how it moves. */
    final Motion motion = new Motion();

    private final GraphicsContext graphics;

    /** What it looks like. */
    private final Appearance appearance;

    private final InstanceHandle instance;
    private final LightHandle light;
    private DebugShapeHandle label;
    private final Vector3d labelAt = new Vector3d(Double.NaN);

    /** Where it is drawn. */
    private final Vector3d at = new Vector3d();

    private final Vector3d corner = new Vector3d();
    private final Quaternionf rotation = new Quaternionf();
    private float fade;
    private float shownFade = -1;

    ThingNode(@NonNull GraphicsContext graphics, @NonNull Appearance appearance) {
        this.graphics = graphics;
        this.appearance = appearance;
        instance = graphics.instances().place(appearance.model(), at, rotation, 1);
        final Glow glow = appearance.light();
        if (glow == null) {
            light = null;
        } else {
            light =
                    graphics.lights()
                            .point(
                                    at,
                                    Art.color(glow.color()),
                                    (float) glow.candela(),
                                    (float) glow.reach());
            graphics.lights().setCastsShadows(light, true);
        }
    }

    /**
     * Move on and draw it.
     *
     * @param camera Where it is seen from.
     * @param seconds How long it has been.
     * @param step How much closer to hidden or whole it gets.
     */
    void update(@NonNull MapCamera camera, float seconds, float step) {
        final double yaw = Math.toRadians(camera.getYaw());
        motion.update(seconds, camera.getYaw());
        if (holder == null) {
            at.set(motion.getAt());
            if (appearance.isCard()) {
                at.y += motion.hop();
            }
        } else {
            // On the side they show, a little closer to the camera than they are
            final double side = HAND + hand * HAND / 2;
            at.set(holder.at)
                    .add(
                            Math.cos(yaw) * side - Math.sin(yaw) * IN_FRONT,
                            holder.appearance.height() * HAND_HEIGHT,
                            Math.sin(yaw) * side + Math.cos(yaw) * IN_FRONT);
        }
        if (appearance.isCard()) {
            rotation.rotationY((float) (motion.side() - yaw));
        } else {
            rotation.rotationY(holder == null ? turn : (float) -yaw);
        }
        final double cos = Math.cos(holder == null ? turn : -yaw);
        final double sin = Math.sin(holder == null ? turn : -yaw);
        corner.set(at)
                .sub(
                        cos * appearance.across() + sin * appearance.deep(),
                        0,
                        cos * appearance.deep() - sin * appearance.across());
        graphics.instances().transform(instance, corner, rotation, Float.NaN);
        if (light != null) {
            final Glow glow = appearance.light();
            // In front is north, away from the south side of the model
            graphics.lights()
                    .move(
                            light,
                            at.x + cos * glow.across() - sin * glow.deep(),
                            at.y + glow.up(),
                            at.z - cos * glow.deep() - sin * glow.across());
        }
        appearance.bounds().move(at, holder == null && !appearance.isCard() ? turn : -yaw);
        hide(camera, step);
        name();
    }

    /**
     * What is around it where it is drawn.
     *
     * @return The box, which moves with it.
     */
    Bounds bounds() {
        return appearance.bounds();
    }

    /**
     * Whether it is out of the way of something else now.
     *
     * @return True if there is nothing to click.
     */
    boolean isHidden() {
        return fade >= 1;
    }

    private void hide(@NonNull MapCamera camera, float step) {
        final boolean isHidden =
                wall != null
                        && (isWay
                                ? Piece.isIn(wall, camera.getFocus())
                                        && at.distance(camera.getFocus()) < WAY
                                : Piece.isBetween(wall, camera.getEye(), camera.getFocus()));
        fade = Math.clamp(fade + (isHidden ? step : -step), 0, 1);
        final float now = Math.max(Math.max(fade, least), view.inSight() ? 0 : REMEMBERED);
        if (now != shownFade) {
            shownFade = now;
            graphics.instances().setCameraFade(instance, now);
        }
    }

    private void name() {
        if (appearance.name() == null || !(labelAt.distance(at) > SAME_PLACE) && label != null) {
            return;
        }
        labelAt.set(at);
        if (label != null) {
            graphics.debug().remove(label);
        }
        label =
                graphics.debug()
                        .addLabel(
                                new DebugLabel(
                                        new Vector3d(at).add(0, appearance.height() + LABEL, 0),
                                        appearance.name(),
                                        Color.rgba(255, 255, 255, 255)));
    }

    /** Stop drawing it. */
    void remove() {
        graphics.instances().remove(instance);
        if (light != null) {
            graphics.lights().remove(light);
        }
        if (label != null) {
            graphics.debug().remove(label);
        }
    }
}
