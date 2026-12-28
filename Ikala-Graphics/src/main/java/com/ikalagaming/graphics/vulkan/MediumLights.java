package com.ikalagaming.graphics.vulkan;

import com.ikalagaming.graphics.scene.MediumRegistry;
import com.ikalagaming.graphics.scene.MediumVolume;
import com.ikalagaming.graphics.scene.lights.LightRange;
import com.ikalagaming.graphics.scene.lights.LightRegistry;
import com.ikalagaming.graphics.scene.lights.LightType;
import com.ikalagaming.graphics.vulkan.stages.FogRender;

import lombok.NonNull;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.util.ArrayList;
import java.util.List;

/**
 * Stand-in lights for glowing medium volumes, so a glowing cloud over a fire lights the ground and
 * walls around it, not only itself toward the camera. Each glowing volume becomes a point light at
 * its middle, shining from a ball as big as the volume looks on average (see {@code lightRadius} in
 * {@code light_struct.glsl}), as bright as all of its glow that gets out of it.
 *
 * <p>How bright: a ray across a uniform medium of extinction {@code s} and glow {@code e} per unit
 * of it sends back {@code e (1 - exp(-s L))} over a chord {@code L}. Over the volume's projected
 * area {@code A} with its mean chord {@code V / A}, that is an intensity of {@code e A (1 - exp(-s
 * V / A))}: {@code e s V}, all of its glow, while it is thin, and {@code e A}, its glowing face,
 * once it is thick. A convex shape's projected area averaged over every way is a quarter of its
 * surface. Its soft edge counts as half its width of medium, and its noise as half its strength
 * taken from its density, the means of each.
 *
 * <p>Ultra's diffuse rays leave the media's glow out for this, and every ray toward a light stops
 * at its ball, so the medium doesn't dim its own light twice.
 *
 * <p>Render thread only.
 */
public class MediumLights {

    /** The slot a stand-in light reports: no point shadow map is ever given to it. */
    public static final int NO_SLOT = -1;

    /** One stand-in light. */
    private static final class Proxy implements LightRegistry.View {
        private final Vector3d position = new Vector3d();
        private final Vector3f color = new Vector3f();
        private final Vector3f direction = new Vector3f(0, -1, 0);
        private float intensity;
        private float range;
        private float radius;

        @Override
        public LightType type() {
            return LightType.POINT;
        }

        @Override
        public Vector3dc position() {
            return position;
        }

        @Override
        public Vector3fc direction() {
            return direction;
        }

        @Override
        public Vector3fc color() {
            return color;
        }

        @Override
        public float intensity() {
            return intensity;
        }

        @Override
        public float range() {
            return range;
        }

        @Override
        public float cosInner() {
            return 1;
        }

        @Override
        public float cosOuter() {
            return -1;
        }

        @Override
        public int slot() {
            return NO_SLOT;
        }

        @Override
        public boolean castsShadows() {
            return false;
        }

        @Override
        public float radius() {
            return radius;
        }
    }

    /** The volumes, copied from the registry each frame. */
    private final List<MediumVolume> volumes = new ArrayList<>();

    /** The stand-in lights, kept between frames; the first {@link #count} are this frame's. */
    private final List<Proxy> proxies = new ArrayList<>();

    /** How many stand-in lights this frame has. */
    private int count;

    /**
     * How much medium a volume holds on average per meter: its density less the noise's mean share.
     *
     * @param volume The volume.
     * @return The mean extinction, per meter.
     */
    public static double meanDensity(@NonNull MediumVolume volume) {
        return volume.density() * (1 - 0.5 * volume.noiseStrength());
    }

    /**
     * One of a volume's half sizes with half its soft edge taken off, so the uniform shape they
     * make holds as much.
     *
     * @param volume The volume.
     * @param half The half size.
     * @return It, never below 0.
     */
    private static double solid(@NonNull MediumVolume volume, float half) {
        return Math.max(half - 0.5 * volume.edge(), 0);
    }

    /**
     * How much space a volume's medium fills, without half its soft edge.
     *
     * @param volume The volume.
     * @return Its volume, in cubic meters.
     */
    public static double solidVolume(@NonNull MediumVolume volume) {
        final Vector3fc half = volume.halfSize();
        final double x = solid(volume, half.x());
        final double y = solid(volume, half.y());
        final double z = solid(volume, half.z());
        return switch (volume.shape()) {
            case BOX -> 8 * x * y * z;
            case SPHERE -> 4.0 / 3.0 * Math.PI * x * x * x;
            case CYLINDER -> 2 * Math.PI * x * x * y;
        };
    }

    /**
     * How big a volume looks on average from every way: a quarter of its shape's surface.
     *
     * @param volume The volume.
     * @return Its mean projected area, in square meters.
     */
    public static double meanProjectedArea(@NonNull MediumVolume volume) {
        final Vector3fc half = volume.halfSize();
        final double x = solid(volume, half.x());
        final double y = solid(volume, half.y());
        final double z = solid(volume, half.z());
        return switch (volume.shape()) {
            case BOX -> 2 * (x * y + y * z + x * z);
            case SPHERE -> Math.PI * x * x;
            case CYLINDER -> 0.5 * Math.PI * x * x + Math.PI * x * y;
        };
    }

    /**
     * The intensity a volume glowing this much per unit of its density sends out, see the class
     * notes.
     *
     * @param volume The volume.
     * @param emission Its glow, in cd/m^2 per meter at density 1, one channel.
     * @return The intensity, in candela.
     */
    public static double intensity(@NonNull MediumVolume volume, double emission) {
        final double area = meanProjectedArea(volume);
        if (area <= 0 || emission <= 0) {
            return 0;
        }
        return emission * area * -Math.expm1(-meanDensity(volume) * solidVolume(volume) / area);
    }

    /**
     * The radius of the ball a volume's stand-in light shines from: a ball that looks as big.
     *
     * @param volume The volume.
     * @return The radius, in meters.
     */
    public static double radius(@NonNull MediumVolume volume) {
        return Math.sqrt(meanProjectedArea(volume) / Math.PI);
    }

    /**
     * Make this frame's stand-in lights, for the glowing volumes that reach the view.
     *
     * @param registry The scene's medium volumes.
     * @param camera Where the camera is, in the world.
     * @param viewDistance How far the view reaches, in meters.
     */
    public void gather(
            @NonNull MediumRegistry registry, @NonNull Vector3d camera, double viewDistance) {
        count = 0;
        if (registry.getCount() == 0) {
            return;
        }
        registry.snapshot(volumes);
        for (int i = 0; i < volumes.size(); ++i) {
            final MediumVolume volume = volumes.get(i);
            final Vector3fc emission = volume.emission();
            final float brightest = Math.max(emission.x(), Math.max(emission.y(), emission.z()));
            if (brightest <= 0 || !FogRender.reaches(volume, camera, viewDistance)) {
                continue;
            }
            final float shining = (float) intensity(volume, brightest);
            if (shining <= 0) {
                continue;
            }
            if (count == proxies.size()) {
                proxies.add(new Proxy());
            }
            final Proxy proxy = proxies.get(count);
            proxy.position.set(volume.center());
            proxy.color.set(emission).div(brightest);
            proxy.intensity = shining;
            proxy.radius = (float) radius(volume);
            proxy.range =
                    LightRange.clamp(
                            Math.max(
                                    LightRange.defaultRange(shining),
                                    proxy.radius + LightRange.MIN_RANGE));
            count += 1;
        }
        volumes.clear();
    }

    /**
     * How many stand-in lights this frame has.
     *
     * @return The count.
     */
    public int getCount() {
        return count;
    }

    /**
     * One of this frame's stand-in lights.
     *
     * @param index Which, below {@link #getCount()}.
     * @return The light, valid until the next {@link #gather}.
     */
    public LightRegistry.View get(int index) {
        return proxies.get(index);
    }
}
